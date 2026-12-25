package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.MediaAssetCatalogView;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.api.ForumImageCatalog;
import com.eypasoft.euframe.content.application.port.in.GetOwnedMediaAssetsUseCase;
import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class OwnedMediaAssetQueryService implements GetOwnedMediaAssetsUseCase, ForumImageCatalog {
    private static final String CURSOR_VERSION = "1";
    private static final int MAX_CURSOR_LENGTH = 256;
    private static final int MAX_CURSOR_PAYLOAD_LENGTH = 192;
    private static final int MAX_KEYWORD_LENGTH = 100;
    private static final int MAX_LOOKUP_IDS = 100;
    private static final Pattern BASE64_URL = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern DECIMAL_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private final OwnedMediaAssetReader reader;

    public OwnedMediaAssetQueryService(OwnedMediaAssetReader reader) {
        this.reader = reader;
    }

    @Override
    @Transactional(readOnly = true)
    public MediaAssetCatalogView.Page list(
            long ownerId,
            MediaKind kind,
            MediaAssetStatus status,
            String keyword,
            String cursor,
            int size
    ) {
        requireOwner(ownerId);
        if (size < 1 || size > 100) throw new BusinessException("size must be between 1 and 100");
        MediaAssetStatus effectiveStatus = status == null ? MediaAssetStatus.READY : status;
        List<MediaKind> kinds = kind == null ? List.of() : List.of(kind);
        String normalizedKeyword = normalizeKeyword(keyword);
        String scopeKey = Long.toString(ownerId);
        OwnedMediaAssetReader.Cursor anchor = decodeCatalogCursor(
                cursor, scopeKey, kinds, effectiveStatus, normalizedKeyword);
        List<OwnedMediaAssetReader.SummaryRow> fetched = reader.findOwned(
                new OwnedMediaAssetReader.Query(
                        ownerId, kinds, effectiveStatus, normalizedKeyword, null, false, anchor, size + 1));
        return page(fetched, scopeKey, kinds, effectiveStatus, normalizedKeyword, size);
    }

    @Override
    @Transactional(readOnly = true)
    public MediaAssetCatalogView.Page listTopicImages(
            long topicId, long operatorId, Scope scope, String keyword, String cursor, int size) {
        requireOwner(operatorId);
        if (topicId <= 0 || scope == null) throw new BusinessException("invalid topic image scope");
        if (size < 1 || size > 100) throw new BusinessException("size must be between 1 and 100");
        List<MediaKind> kinds = List.of(MediaKind.IMAGE);
        String normalizedKeyword = normalizeKeyword(keyword);
        String scopeKey = "forum:" + topicId + ":" + operatorId + ":" + scope.name();
        OwnedMediaAssetReader.Cursor anchor = decodeCatalogCursor(
                cursor, scopeKey, kinds, MediaAssetStatus.READY, normalizedKeyword);
        List<OwnedMediaAssetReader.SummaryRow> fetched = reader.findTopicImages(
                topicId, operatorId, scope, normalizedKeyword, anchor, size + 1);
        return page(fetched, scopeKey, kinds, MediaAssetStatus.READY, normalizedKeyword, size);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireNewImages(long operatorId, Set<Long> assetIds) {
        requireOwner(operatorId);
        if (reader.lockPublicImages(operatorId, assetIds) != assetIds.size()) {
            throw new BusinessException(400, "图片已失效或不可用于帖子，请重新选择");
        }
    }

    private MediaAssetCatalogView.Page page(List<OwnedMediaAssetReader.SummaryRow> fetched, String scopeKey,
                                             List<MediaKind> kinds, MediaAssetStatus effectiveStatus,
                                             String normalizedKeyword, int size) {
        boolean hasMore = fetched.size() > size;
        List<OwnedMediaAssetReader.SummaryRow> rows = fetched.subList(0, Math.min(size, fetched.size()));
        List<MediaAssetCatalogView.Summary> items = rows.stream().map(this::summary).toList();
        String nextCursor = hasMore && !rows.isEmpty()
                ? encodeCatalogCursor(scopeKey, kinds, effectiveStatus, normalizedKeyword, rows.getLast())
                : null;
        return new MediaAssetCatalogView.Page(items, nextCursor);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MediaAssetCatalogView.Summary> lookup(long ownerId, List<String> assetIds) {
        requireOwner(ownerId);
        if (assetIds == null || assetIds.isEmpty()) throw new BusinessException("ids must not be empty");
        if (assetIds.size() > MAX_LOOKUP_IDS) throw new BusinessException("ids must contain at most 100 values");

        LinkedHashMap<Long, String> requested = new LinkedHashMap<>();
        for (String assetId : assetIds) {
            if (assetId == null || !DECIMAL_ID.matcher(assetId).matches()) {
                throw new BusinessException("ids must contain positive decimal IDs");
            }
            try {
                requested.putIfAbsent(Long.parseLong(assetId), assetId);
            } catch (NumberFormatException exception) {
                throw new BusinessException("ids contains an out-of-range ID");
            }
        }

        Map<Long, OwnedMediaAssetReader.SummaryRow> found = reader.findOwnedByIds(ownerId, requested.keySet());
        List<MediaAssetCatalogView.Summary> result = new ArrayList<>(found.size());
        for (Long id : requested.keySet()) {
            OwnedMediaAssetReader.SummaryRow row = found.get(id);
            if (row != null) result.add(summary(row));
        }
        return List.copyOf(result);
    }

    static String normalizeKeyword(String keyword) {
        if (keyword == null) return "";
        String trimmed = keyword.trim();
        if (trimmed.length() > MAX_KEYWORD_LENGTH) {
            throw new BusinessException("keyword must contain at most 100 characters");
        }
        return trimmed;
    }

    static List<MediaKind> normalizeKinds(List<MediaKind> kinds) {
        if (kinds == null || kinds.isEmpty()) return List.of();
        return kinds.stream().filter(Objects::nonNull).distinct().toList();
    }

    static boolean isPreviewable(OwnedMediaAssetReader.SummaryRow row) {
        if (row.status() != MediaAssetStatus.READY || row.mimeType() == null) return false;
        String mimeType = row.mimeType().toLowerCase(Locale.ROOT);
        return switch (row.kind()) {
            case IMAGE -> mimeType.startsWith("image/") && !"image/svg+xml".equals(mimeType);
            case VIDEO -> mimeType.startsWith("video/");
            case AUDIO -> mimeType.startsWith("audio/");
            case SUBTITLE -> "text/vtt".equals(mimeType)
                    || "application/x-subrip".equals(mimeType)
                    || "text/plain".equals(mimeType)
                    || "text/x-ssa".equals(mimeType);
            default -> false;
        };
    }

    static String encodeCatalogCursor(
            String scopeKey,
            List<MediaKind> kinds,
            MediaAssetStatus status,
            String normalizedKeyword,
            OwnedMediaAssetReader.SummaryRow row
    ) {
        String payload = String.join("|",
                CURSOR_VERSION,
                scopeKey,
                kindsKey(kinds),
                status.name(),
                keywordFingerprint(normalizedKeyword),
                Long.toString(row.createdAt().getEpochSecond()),
                Integer.toString(row.createdAt().getNano()),
                Long.toString(row.id()));
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.US_ASCII));
    }

    static OwnedMediaAssetReader.Cursor decodeCatalogCursor(
            String cursor,
            String scopeKey,
            List<MediaKind> kinds,
            MediaAssetStatus status,
            String normalizedKeyword
    ) {
        if (cursor == null || cursor.isBlank()) return null;
        if (cursor.length() > MAX_CURSOR_LENGTH || !BASE64_URL.matcher(cursor).matches()) {
            throw invalidCursor();
        }
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(cursor);
            if (decoded.length == 0 || decoded.length > MAX_CURSOR_PAYLOAD_LENGTH) throw invalidCursor();
            for (byte value : decoded) {
                if (value < 0 || value > 0x7f) throw invalidCursor();
            }
            if (!cursor.equals(Base64.getUrlEncoder().withoutPadding().encodeToString(decoded))) {
                throw invalidCursor();
            }

            String[] parts = new String(decoded, StandardCharsets.US_ASCII).split("\\|", -1);
            if (parts.length != 8
                    || !CURSOR_VERSION.equals(parts[0])
                    || !scopeKey.equals(parts[1])
                    || !kindsKey(kinds).equals(parts[2])
                    || !status.name().equals(parts[3])
                    || !keywordFingerprint(normalizedKeyword).equals(parts[4])) {
                throw invalidCursor();
            }
            long epochSecond = Long.parseLong(parts[5]);
            int nano = Integer.parseInt(parts[6]);
            long id = Long.parseLong(parts[7]);
            if (nano < 0 || nano > 999_999_999 || id <= 0) throw invalidCursor();
            return new OwnedMediaAssetReader.Cursor(Instant.ofEpochSecond(epochSecond, nano), id);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw invalidCursor();
        }
    }

    private MediaAssetCatalogView.Summary summary(OwnedMediaAssetReader.SummaryRow row) {
        return new MediaAssetCatalogView.Summary(
                Long.toString(row.id()), row.originalFilename(), row.kind(), row.mimeType(), row.byteSize(),
                row.width(), row.height(), row.durationMs(), row.status(), row.createdAt(),
                isPreviewable(row), row.inUse());
    }

    private static String kindsKey(List<MediaKind> kinds) {
        if (kinds == null || kinds.isEmpty()) return "*";
        return kinds.stream().map(Enum::name).sorted().distinct().collect(Collectors.joining(","));
    }

    private static String keywordFingerprint(String normalizedKeyword) {
        if (normalizedKeyword == null || normalizedKeyword.isEmpty()) return "-";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalizedKeyword.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static void requireOwner(long ownerId) {
        if (ownerId <= 0) throw new BusinessException(401, "authentication required");
    }

    private static BusinessException invalidCursor() {
        return new BusinessException("invalid media asset cursor");
    }
}
