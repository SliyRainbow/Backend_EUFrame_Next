package com.eypasoft.euframe.content.danmaku.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.HtmlEscapeUtil;
import com.eypasoft.euframe.common.utils.SensitiveWordMatcher;
import com.eypasoft.euframe.content.api.danmaku.CreateVideoEpisodeDanmakuCommand;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuEventPort;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuPage;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuUseCase;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.content.danmaku.application.port.out.VideoEpisodeDanmakuPersistencePort;
import com.eypasoft.euframe.content.danmaku.application.port.out.VideoEpisodeDanmakuPersistencePort.HistoryCursor;
import com.eypasoft.euframe.content.danmaku.application.port.out.VideoEpisodeDanmakuPersistencePort.HistoryRequest;
import com.eypasoft.euframe.content.danmaku.application.port.out.VideoEpisodeDanmakuPersistencePort.HistoryRow;
import com.eypasoft.euframe.content.danmaku.application.port.out.VideoEpisodeDanmakuPersistencePort.NewDanmaku;
import com.eypasoft.euframe.moderation.application.port.in.SpeechGuard;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 视频分集弹幕应用服务：收敛时间轴窗口分页、禁言校验、敏感词拦截、HTML 转义与实时发件箱事务一致性。
 */
@Service
public class VideoEpisodeDanmakuService implements VideoEpisodeDanmakuUseCase {

    private static final Pattern FORBIDDEN = Pattern.compile(
            "[\\x00-\\x1F\\x7F-\\x9F\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]"
    );
    private final VideoEpisodeDanmakuPersistencePort persistence;
    private final VideoEpisodeDanmakuEventPort events;
    private final RuntimeSettingsProvider runtimeSettings;
    private final UserSanctionQuery sanctions;

    public VideoEpisodeDanmakuService(VideoEpisodeDanmakuPersistencePort persistence, VideoEpisodeDanmakuEventPort events) {
        this(persistence, events, RuntimeSettingsProvider.DEFAULTS, null);
    }

    public VideoEpisodeDanmakuService(
            VideoEpisodeDanmakuPersistencePort persistence,
            VideoEpisodeDanmakuEventPort events,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this(persistence, events, runtimeSettings, null);
    }

    @Autowired
    public VideoEpisodeDanmakuService(
            VideoEpisodeDanmakuPersistencePort persistence,
            VideoEpisodeDanmakuEventPort events,
            RuntimeSettingsProvider runtimeSettings,
            UserSanctionQuery sanctions
    ) {
        this.persistence = persistence;
        this.events = events;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.sanctions = sanctions;
    }

    @Override
    @Transactional(readOnly = true)
    public VideoEpisodeDanmakuPage historyPage(long episodeId, String cursor, int requestedLimit) {
        return historyWindow(episodeId, cursor, requestedLimit, 0, Integer.MAX_VALUE);
    }

    @Override
    @Transactional(readOnly = true)
    public VideoEpisodeDanmakuPage historyWindow(long episodeId, String cursor, int requestedLimit, long fromMs, long toMs) {
        if (fromMs < 0 || toMs <= fromMs || toMs > Integer.MAX_VALUE) throw new BusinessException(400, "弹幕时间范围无效");
        int limit = Math.max(1, Math.min(requestedLimit, MAX_HISTORY_PAGE_SIZE));
        HistoryCursor decodedCursor = decodeCursor(cursor);
        List<HistoryRow> rows = persistence.history(new HistoryRequest(episodeId, fromMs, toMs, decodedCursor, limit + 1));

        boolean hasMore = rows.size() > limit;
        List<HistoryRow> page = hasMore ? rows.subList(0, limit) : rows;
        String nextCursor = hasMore ? encodeCursor(page.getLast()) : null;
        return new VideoEpisodeDanmakuPage(page.stream().map(HistoryRow::view).toList(), nextCursor, hasMore);
    }

    @Override
    @Transactional
    public VideoEpisodeDanmakuView save(long episodeId, long userId, CreateVideoEpisodeDanmakuCommand command) {
        if (userId <= 0) throw new BusinessException(401, "api.authentication_required", "请先登录");
        if (!runtimeSettings.allowDanmaku()) {
            throw new BusinessException(403, "danmaku.disabled", "弹幕功能已关闭");
        }
        SpeechGuard.requireCanSpeak(sanctions, userId);
        if (episodeId <= 0 || command == null || command.time() == null || !Double.isFinite(command.time())
                || command.time() < 0 || command.time() > 86400) {
            throw new BusinessException(400, "api.invalid_request", "弹幕时间或分集无效");
        }
        if (command.mode() != null && (command.mode() < 0 || command.mode() > 2)) {
            throw new BusinessException(400, "api.invalid_request", "弹幕模式无效");
        }
        String rawNormalized = normalizePlainText(command.text());
        SensitiveWordMatcher.of(runtimeSettings).requireClean(rawNormalized, "弹幕内容");
        String text = HtmlEscapeUtil.escape(rawNormalized);
        if (text.length() > 200) throw new BusinessException("弹幕包含过多需要转义的字符");
        int videoTimeMs = (int) Math.round(command.time() * 1000.0d);
        String color = normalizeColor(command.color());
        int mode = command.mode() == null ? 0 : command.mode();
        UUID messageId = UUID.randomUUID();
        persistence.insert(new NewDanmaku(messageId, episodeId, userId, videoTimeMs, text, color, mode));
        VideoEpisodeDanmakuView saved = new VideoEpisodeDanmakuView(
                messageId.toString(), Long.toString(episodeId), Long.toString(userId),
                text, videoTimeMs / 1000.0d, color, mode
        );
        events.created(episodeId, saved);
        return saved;
    }

    private static String normalizePlainText(String value) {
        if (value == null) throw new BusinessException("弹幕内容不能为空");
        if (value.length() > 100) throw new BusinessException(400, "api.invalid_request", "弹幕内容长度超出限制");
        String normalized = FORBIDDEN.matcher(value.replaceAll("\\s+", " ").trim()).replaceAll("");
        if (normalized.isBlank()) throw new BusinessException("弹幕内容不能为空");
        return normalized;
    }

    private static String normalizeColor(String value) {
        String color = value == null || value.isBlank() ? "#FFFFFF" : value.toUpperCase(Locale.ROOT);
        if (color.matches("^#[0-9A-F]{3}$")) {
            color = "#" + color.charAt(1) + color.charAt(1)
                    + color.charAt(2) + color.charAt(2) + color.charAt(3) + color.charAt(3);
        }
        if (!color.matches("^#[0-9A-F]{6}$")) throw new BusinessException("弹幕颜色格式无效");
        return color;
    }

    private static String encodeCursor(HistoryRow row) {
        String raw = row.videoTimeMs() + ":" + row.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static HistoryCursor decodeCursor(String encoded) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            String raw = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
            String[] parts = raw.split(":", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            long videoTimeMs = Long.parseLong(parts[0]);
            long id = Long.parseLong(parts[1]);
            if (videoTimeMs < 0 || id <= 0) throw new IllegalArgumentException();
            return new HistoryCursor(videoTimeMs, id);
        } catch (RuntimeException exception) {
            throw new BusinessException(400, "弹幕游标无效");
        }
    }
}
