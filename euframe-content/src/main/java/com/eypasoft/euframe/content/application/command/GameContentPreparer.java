package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.domain.model.GameArchitecture;
import com.eypasoft.euframe.content.domain.model.GamePlatform;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaKind;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUnique;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.ensureUniqueIds;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.optionalText;
import static com.eypasoft.euframe.content.application.command.ContentInputRules.requiredText;


/**
 * 游戏内容：开发者、引擎、首发日期、宣传展示素材，以及按版本组织的资源文件与网盘链接。
 *
 * <p>网盘链接只收 https，且域名必须在管理员配置的白名单里（download_policy.linkHosts）——
 * 地址会被发放给读者，不能成为任意外链的跳板。提交审核时整部游戏至少要有一个资源（文件或链接）。</p>
 */
final class GameContentPreparer {

    static final int MAX_RELEASES = 20;
    /** 老站单个游戏最多 12 个包；按版本、按作品分别设上限，约束一次保存的体量与审核工作量。 */
    static final int MAX_PACKAGES_PER_RELEASE = 20;
    static final int MAX_PACKAGES = 100;
    static final int MAX_LINKS_PER_RELEASE = 10;
    static final int MAX_MEDIA = 20;
    static final int MAX_VIDEOS = 6;
    /** 新上传的资源文件是 ARCHIVE；老站迁入的包记作 OTHER，作者编辑老游戏时要能原样保存。 */
    private static final Set<MediaKind> PACKAGE_KINDS = EnumSet.of(MediaKind.ARCHIVE, MediaKind.OTHER);
    private static final Set<MediaKind> MEDIA_KINDS = EnumSet.of(MediaKind.IMAGE, MediaKind.VIDEO);
    private static final Pattern EXTRACTION_CODE = Pattern.compile("\\S{1,32}");
    private static final int MAX_POSITION = 1_000_000;

    private final RuntimeSettingsProvider settings;

    GameContentPreparer(RuntimeSettingsProvider settings) {
        this.settings = settings;
    }

    void collectAssetIds(CreateContentArticleCommand.GameCommand game, Set<Long> ids) {
        game.releases().forEach(release -> release.packages().forEach(item -> ReferencedAssets.collect(ids, item.assetId())));
        if (game.media() != null) {
            game.media().forEach(item -> {
                if (item != null) ReferencedAssets.collect(ids, item.assetId());
            });
        }
    }

    ContentArticleWriteModel.GameWriteModel prepare(
            CreateContentArticleCommand.GameCommand game, ContentPreparation preparation
    ) {
        List<CreateContentArticleCommand.GameReleaseCommand> releases = game.releases();
        if (releases.size() > MAX_RELEASES) throw new BusinessException("一个游戏最多 " + MAX_RELEASES + " 个版本");
        ensureUnique(releases.stream().map(CreateContentArticleCommand.GameReleaseCommand::position).toList(), "版本排序");
        ensureUniqueIds(releases.stream().map(CreateContentArticleCommand.GameReleaseCommand::releaseId).toList(), "游戏版本 ID");
        ensureDistinctVersionNames(releases);

        List<CreateContentArticleCommand.GamePackageCommand> packages = releases.stream()
                .flatMap(release -> release.packages().stream()).toList();
        List<CreateContentArticleCommand.GameDownloadLinkCommand> links = releases.stream()
                .flatMap(release -> release.links().stream()).toList();
        if (packages.size() > MAX_PACKAGES) throw new BusinessException("一个游戏最多 " + MAX_PACKAGES + " 个资源文件");
        if (preparation.submission() && packages.isEmpty() && links.isEmpty()) {
            throw new BusinessException("提交游戏至少需要一个下载资源（资源文件或网盘链接）");
        }
        ensureUniqueIds(packages.stream().map(CreateContentArticleCommand.GamePackageCommand::packageId).toList(), "游戏资源文件 ID");
        ensureUniqueIds(links.stream().map(CreateContentArticleCommand.GameDownloadLinkCommand::linkId).toList(), "网盘链接 ID");
        ensureUnique(packages.stream().map(CreateContentArticleCommand.GamePackageCommand::assetId).toList(), "游戏里的同一个资源文件");

        List<ContentArticleWriteModel.GameMediaWriteModel> media = prepareMedia(game.media(), preparation);
        RuntimeSettingsProvider.DownloadPolicy policy = links.isEmpty() ? null : settings.downloadPolicy();
        return new ContentArticleWriteModel.GameWriteModel(
                optionalText(game.developer(), 200), optionalText(game.engine(), 100), game.releaseDate(),
                releases.stream().map(release -> prepareRelease(release, preparation, policy)).toList(),
                media
        );
    }

    private List<ContentArticleWriteModel.GameMediaWriteModel> prepareMedia(
            List<CreateContentArticleCommand.GameMediaCommand> items, ContentPreparation preparation
    ) {
        if (items == null) return null;
        if (items.size() > MAX_MEDIA) throw new BusinessException("一个游戏最多配置 " + MAX_MEDIA + " 个宣传素材");
        ensureUnique(items.stream().map(CreateContentArticleCommand.GameMediaCommand::position).toList(), "宣传素材排序");
        ensureUnique(items.stream().map(CreateContentArticleCommand.GameMediaCommand::assetId).toList(), "同一个宣传素材");
        List<ContentArticleWriteModel.GameMediaWriteModel> prepared = new ArrayList<>(items.size());
        int videoCount = 0;
        for (CreateContentArticleCommand.GameMediaCommand item : items) {
            position(item.position(), "宣传素材排序");
            MediaAsset asset = preparation.assets().require(item.assetId(), MEDIA_KINDS, "游戏宣传素材");
            if (asset.kind() == MediaKind.VIDEO && ++videoCount > MAX_VIDEOS) {
                throw new BusinessException("一个游戏最多配置 " + MAX_VIDEOS + " 个宣传视频");
            }
            prepared.add(new ContentArticleWriteModel.GameMediaWriteModel(
                    item.assetId(), item.position(), optionalText(item.label(), 100)
            ));
        }
        return prepared;
    }

    private ContentArticleWriteModel.GameReleaseWriteModel prepareRelease(
            CreateContentArticleCommand.GameReleaseCommand release, ContentPreparation preparation,
            RuntimeSettingsProvider.DownloadPolicy policy
    ) {
        childId(release.releaseId(), preparation, "游戏版本");
        position(release.position(), "版本排序");
        if (release.packages().size() > MAX_PACKAGES_PER_RELEASE) {
            throw new BusinessException("一个版本最多 " + MAX_PACKAGES_PER_RELEASE + " 个资源文件");
        }
        if (release.links().size() > MAX_LINKS_PER_RELEASE) {
            throw new BusinessException("一个版本最多 " + MAX_LINKS_PER_RELEASE + " 个网盘链接");
        }
        ensureUnique(release.packages().stream().map(CreateContentArticleCommand.GamePackageCommand::position).toList(), "资源文件排序");
        ensureUnique(release.links().stream().map(CreateContentArticleCommand.GameDownloadLinkCommand::position).toList(), "网盘链接排序");
        return new ContentArticleWriteModel.GameReleaseWriteModel(
                release.releaseId(), optionalText(release.versionName(), 64), release.releaseDate(),
                optionalText(release.notes(), 2000), release.position(),
                release.packages().stream().map(item -> preparePackage(item, preparation)).toList(),
                release.links().stream().map(link -> prepareLink(link, preparation, policy)).toList()
        );
    }

    private ContentArticleWriteModel.GamePackageWriteModel preparePackage(
            CreateContentArticleCommand.GamePackageCommand item, ContentPreparation preparation
    ) {
        childId(item.packageId(), preparation, "游戏资源文件");
        position(item.position(), "资源文件排序");
        preparation.assets().require(item.assetId(), PACKAGE_KINDS, "游戏资源文件");
        return new ContentArticleWriteModel.GamePackageWriteModel(
                item.packageId(), item.assetId(), optionalText(item.label(), 100),
                Objects.requireNonNullElse(item.platform(), GamePlatform.OTHER),
                Objects.requireNonNullElse(item.architecture(), GameArchitecture.ANY),
                item.position()
        );
    }

    private ContentArticleWriteModel.GameDownloadLinkWriteModel prepareLink(
            CreateContentArticleCommand.GameDownloadLinkCommand link, ContentPreparation preparation,
            RuntimeSettingsProvider.DownloadPolicy policy
    ) {
        childId(link.linkId(), preparation, "网盘链接");
        position(link.position(), "网盘链接排序");
        String code = optionalText(link.extractionCode(), 32);
        if (code != null && !EXTRACTION_CODE.matcher(code).matches()) throw new BusinessException("提取码不能包含空白字符");
        return new ContentArticleWriteModel.GameDownloadLinkWriteModel(
                link.linkId(), requiredText(link.label(), "网盘链接名称", 100), linkUrl(link.url(), policy), code,
                Objects.requireNonNullElse(link.platform(), GamePlatform.OTHER), link.position(), link.downloadPolicy()
        );
    }

    /** 只收 https；带用户信息的地址（https://白名单域名@别的站）一律拒绝；域名须在白名单里。 */
    private static String linkUrl(String value, RuntimeSettingsProvider.DownloadPolicy policy) {
        String url = requiredText(value, "网盘链接地址", 2048);
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException invalid) {
            throw new BusinessException("网盘链接地址格式不正确");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) throw new BusinessException("网盘链接只支持 https 地址");
        if (uri.getRawUserInfo() != null || uri.getHost() == null) throw new BusinessException("网盘链接地址格式不正确");
        if (!policy.allowsLinkHost(uri.getHost())) {
            throw new BusinessException("暂不支持这个网站的链接：" + uri.getHost().toLowerCase(Locale.ROOT));
        }
        // 统一成小写协议头，与表上的 https:// 约束一致
        return "https" + url.substring(uri.getScheme().length());
    }

    /** 版本号不区分大小写不重复；未标注版本（空版本号）至多一个——与表上的两个唯一索引一致。 */
    private static void ensureDistinctVersionNames(List<CreateContentArticleCommand.GameReleaseCommand> releases) {
        Set<String> names = new HashSet<>();
        boolean unnamed = false;
        for (CreateContentArticleCommand.GameReleaseCommand release : releases) {
            String name = optionalText(release.versionName(), 64);
            if (name == null) {
                if (unnamed) throw new BusinessException("只能有一个未填写版本号的版本");
                unnamed = true;
            } else if (!names.add(name.toLowerCase(Locale.ROOT))) {
                throw new BusinessException("版本号「" + name + "」重复");
            }
        }
    }

    private static void childId(Long id, ContentPreparation preparation, String subject) {
        if (id == null) return;
        if (!preparation.allowExistingChildIds()) throw new BusinessException("创建游戏时不能提交已有的" + subject + " ID");
        if (id <= 0) throw new BusinessException(subject + " ID 无效");
    }

    private static void position(int position, String field) {
        if (position < 0 || position > MAX_POSITION) throw new BusinessException(field + "超出允许范围");
    }
}
