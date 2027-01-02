package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 游戏作品的组成：game_article 基本信息、宣传视频与截图（article_asset PROMOTION），以及版本（game_release）下的资源文件与网盘链接。
 *
 * <p>三类版本子项都按稳定 id 原位更新，文件与链接可以在版本之间挪动。编辑时的顺序：
 * 先删掉不再出现的文件与链接 → 所有版本挪到临时序号与临时版本号（避开「版本内排序唯一」「版本号唯一」两个约束，
 * 比如删掉 1.0 的同时把 0.9 改名为 1.0）→ 写版本 → 写文件与链接 → 最后删掉不再出现的版本。
 * 宣传素材在 {@code game.media() != null} 时按最新顺序整组替换，未携带该字段（旧版修订稿等）时原样保留。</p>
 */
final class JdbcGameContentWriter {

    private static final String PROMOTION_ROLE = "PROMOTION";

    private final NamedParameterJdbcTemplate jdbc;

    JdbcGameContentWriter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(long articleId, ContentArticleWriteModel.GameWriteModel game) {
        jdbc.update("""
                INSERT INTO content.game_article (article_id, developer, engine, release_date)
                VALUES (:articleId, :developer, :engine, :releaseDate)
                """, headerParameters(articleId, game));
        if (game.media() != null && !game.media().isEmpty()) {
            insertMedia(articleId, game.media());
        }
        for (ContentArticleWriteModel.GameReleaseWriteModel release : game.releases()) {
            if (release.releaseId() != null) throw new BusinessException("创建游戏时不能指定版本 ID");
            for (ContentArticleWriteModel.GamePackageWriteModel item : release.packages()) {
                if (item.packageId() != null) throw new BusinessException("创建游戏时不能指定资源文件 ID");
            }
            for (ContentArticleWriteModel.GameDownloadLinkWriteModel link : release.links()) {
                if (link.linkId() != null) throw new BusinessException("创建游戏时不能指定网盘链接 ID");
            }
        }
        List<MapSqlParameterSource> packageInserts = new ArrayList<>();
        List<MapSqlParameterSource> linkInserts = new ArrayList<>();
        for (ContentArticleWriteModel.GameReleaseWriteModel release : game.releases()) {
            long releaseId = insertRelease(articleId, release);
            for (ContentArticleWriteModel.GamePackageWriteModel item : release.packages()) {
                packageInserts.add(packageParameters(articleId, releaseId, item));
            }
            for (ContentArticleWriteModel.GameDownloadLinkWriteModel link : release.links()) {
                linkInserts.add(linkParameters(articleId, releaseId, link));
            }
        }
        insertPackages(packageInserts);
        insertLinks(linkInserts);
    }

    void replace(long articleId, ContentArticleWriteModel.GameWriteModel game) {
        int updated = jdbc.update("""
                UPDATE content.game_article
                SET developer = :developer, engine = :engine, release_date = :releaseDate
                WHERE article_id = :articleId
                """, headerParameters(articleId, game));
        if (updated != 1) throw new IllegalStateException("Article " + articleId + " is missing its GAME extension row");

        if (game.media() != null) {
            replaceMedia(articleId, game.media());
        }
        replaceReleases(articleId, game.releases());
    }

    void replaceMedia(long articleId, List<ContentArticleWriteModel.GameMediaWriteModel> media) {
        jdbc.update("DELETE FROM content.article_asset WHERE article_id = :articleId AND asset_role = :role",
                Map.of("articleId", articleId, "role", PROMOTION_ROLE));
        insertMedia(articleId, media);
    }

    void replaceReleases(long articleId, List<ContentArticleWriteModel.GameReleaseWriteModel> releases) {
        Set<Long> retainedPackages = releases.stream().flatMap(release -> release.packages().stream())
                .map(ContentArticleWriteModel.GamePackageWriteModel::packageId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Long> retainedLinks = releases.stream().flatMap(release -> release.links().stream())
                .map(ContentArticleWriteModel.GameDownloadLinkWriteModel::linkId).filter(Objects::nonNull).collect(Collectors.toSet());
        JdbcChildRows.deleteRemoved(jdbc, JdbcChildRows.Table.GAME_DOWNLOAD_LINK, articleId, retainedLinks,
                "提交了不属于当前游戏的网盘链接 ID");
        JdbcChildRows.deleteRemoved(jdbc, JdbcChildRows.Table.GAME_PACKAGE, articleId, retainedPackages,
                "提交了不属于当前游戏的资源文件 ID");

        MapSqlParameterSource offset = new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("offset", JdbcChildRows.TEMPORARY_POSITION_OFFSET);
        jdbc.update("""
                UPDATE content.game_release
                SET position = position + :offset, version_name = 'tmp:' || id
                WHERE article_id = :articleId
                """, offset);
        shiftRetained("content.game_package", retainedPackages, offset);
        shiftRetained("content.game_download_link", retainedLinks, offset);

        Set<Long> releaseIds = new HashSet<>();
        List<Long> writtenReleases = new ArrayList<>();
        for (ContentArticleWriteModel.GameReleaseWriteModel release : releases) {
            long releaseId = release.releaseId() == null ? insertRelease(articleId, release) : updateRelease(articleId, release);
            releaseIds.add(releaseId);
            writtenReleases.add(releaseId);
        }
        List<MapSqlParameterSource> packageInserts = new ArrayList<>();
        List<MapSqlParameterSource> packageUpdates = new ArrayList<>();
        List<MapSqlParameterSource> linkInserts = new ArrayList<>();
        List<MapSqlParameterSource> linkUpdates = new ArrayList<>();
        for (int index = 0; index < releases.size(); index++) {
            ContentArticleWriteModel.GameReleaseWriteModel release = releases.get(index);
            long releaseId = writtenReleases.get(index);
            for (ContentArticleWriteModel.GamePackageWriteModel item : release.packages()) {
                if (item.packageId() == null) {
                    packageInserts.add(packageParameters(articleId, releaseId, item));
                } else {
                    packageUpdates.add(packageParameters(articleId, releaseId, item).addValue("packageId", item.packageId()));
                }
            }
            for (ContentArticleWriteModel.GameDownloadLinkWriteModel link : release.links()) {
                if (link.linkId() == null) {
                    linkInserts.add(linkParameters(articleId, releaseId, link));
                } else {
                    linkUpdates.add(linkParameters(articleId, releaseId, link).addValue("linkId", link.linkId()));
                }
            }
        }
        updatePackages(packageUpdates);
        insertPackages(packageInserts);
        updateLinks(linkUpdates);
        insertLinks(linkInserts);
        JdbcChildRows.deleteRemoved(jdbc, JdbcChildRows.Table.GAME_RELEASE, articleId, releaseIds,
                "提交了不属于当前游戏的版本 ID");
    }

    private void shiftRetained(String table, Set<Long> ids, MapSqlParameterSource offset) {
        if (ids.isEmpty()) return;
        // 表名只来自本类的两个常量
        jdbc.update("UPDATE " + table + " SET position = position + :offset WHERE article_id = :articleId AND id IN (:ids)",
                new MapSqlParameterSource(offset.getValues()).addValue("ids", ids));
    }

    private long insertRelease(long articleId, ContentArticleWriteModel.GameReleaseWriteModel release) {
        Long id = jdbc.queryForObject("""
                INSERT INTO content.game_release (article_id, version_name, release_date, notes, position)
                VALUES (:articleId, :versionName, :releaseDate, :notes, :position)
                RETURNING id
                """, releaseParameters(articleId, release), Long.class);
        return Objects.requireNonNull(id, "game release id");
    }

    private long updateRelease(long articleId, ContentArticleWriteModel.GameReleaseWriteModel release) {
        int updated = jdbc.update("""
                UPDATE content.game_release
                SET version_name = :versionName, release_date = :releaseDate, notes = :notes, position = :position
                WHERE id = :releaseId AND article_id = :articleId
                """, releaseParameters(articleId, release).addValue("releaseId", release.releaseId()));
        if (updated != 1) throw new BusinessException(409, "游戏版本在编辑期间已发生变化");
        return release.releaseId();
    }

    private void insertPackages(List<MapSqlParameterSource> rows) {
        if (rows.isEmpty()) return;
        jdbc.batchUpdate("""
                INSERT INTO content.game_package (article_id, release_id, asset_id, label, platform, architecture, position)
                VALUES (:articleId, :releaseId, :assetId, :label, :platform, :architecture, :position)
                """, rows.toArray(MapSqlParameterSource[]::new));
    }

    private void updatePackages(List<MapSqlParameterSource> rows) {
        if (rows.isEmpty()) return;
        int[] updated = jdbc.batchUpdate("""
                UPDATE content.game_package
                SET release_id = :releaseId, asset_id = :assetId, label = :label,
                    platform = :platform, architecture = :architecture, position = :position
                WHERE id = :packageId AND article_id = :articleId
                """, rows.toArray(MapSqlParameterSource[]::new));
        verifyAllUpdated(updated, rows.size(), "游戏资源文件在编辑期间已发生变化");
    }

    private void insertLinks(List<MapSqlParameterSource> rows) {
        if (rows.isEmpty()) return;
        jdbc.batchUpdate("""
                INSERT INTO content.game_download_link (article_id, release_id, label, url, extraction_code, platform, position, download_policy)
                VALUES (:articleId, :releaseId, :label, :url, :extractionCode, :platform, :position, :downloadPolicy)
                """, rows.toArray(MapSqlParameterSource[]::new));
    }

    private void updateLinks(List<MapSqlParameterSource> rows) {
        if (rows.isEmpty()) return;
        int[] updated = jdbc.batchUpdate("""
                UPDATE content.game_download_link
                SET release_id = :releaseId, label = :label, url = :url, extraction_code = :extractionCode,
                    platform = :platform, position = :position, download_policy = :downloadPolicy
                WHERE id = :linkId AND article_id = :articleId
                """, rows.toArray(MapSqlParameterSource[]::new));
        verifyAllUpdated(updated, rows.size(), "网盘链接在编辑期间已发生变化");
    }

    private static void verifyAllUpdated(int[] updated, int expectedSize, String conflictMessage) {
        if (updated.length != expectedSize) throw new BusinessException(409, conflictMessage);
        for (int count : updated) {
            if (count != 1) throw new BusinessException(409, conflictMessage);
        }
    }

    private void insertMedia(long articleId, List<ContentArticleWriteModel.GameMediaWriteModel> media) {
        if (media.isEmpty()) return;
        MapSqlParameterSource[] rows = new MapSqlParameterSource[media.size()];
        for (int index = 0; index < media.size(); index++) {
            ContentArticleWriteModel.GameMediaWriteModel item = media.get(index);
            rows[index] = new MapSqlParameterSource()
                    .addValue("articleId", articleId)
                    .addValue("assetId", item.assetId())
                    .addValue("role", PROMOTION_ROLE)
                    .addValue("position", item.position())
                    .addValue("caption", item.label());
        }
        jdbc.batchUpdate("""
                INSERT INTO content.article_asset (article_id, asset_id, asset_role, position, caption)
                VALUES (:articleId, :assetId, :role, :position, :caption)
                """, rows);
    }

    private MapSqlParameterSource headerParameters(long articleId, ContentArticleWriteModel.GameWriteModel game) {
        return new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("developer", game.developer())
                .addValue("engine", game.engine()).addValue("releaseDate", game.releaseDate());
    }

    private MapSqlParameterSource releaseParameters(long articleId, ContentArticleWriteModel.GameReleaseWriteModel release) {
        return new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("versionName", release.versionName())
                .addValue("releaseDate", release.releaseDate()).addValue("notes", release.notes())
                .addValue("position", release.position());
    }

    private MapSqlParameterSource packageParameters(
            long articleId, long releaseId, ContentArticleWriteModel.GamePackageWriteModel item
    ) {
        return new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("releaseId", releaseId).addValue("assetId", item.assetId())
                .addValue("label", item.label()).addValue("platform", item.platform().name())
                .addValue("architecture", item.architecture().name()).addValue("position", item.position());
    }

    private MapSqlParameterSource linkParameters(
            long articleId, long releaseId, ContentArticleWriteModel.GameDownloadLinkWriteModel link
    ) {
        return new MapSqlParameterSource()
                .addValue("articleId", articleId).addValue("releaseId", releaseId).addValue("label", link.label())
                .addValue("url", link.url()).addValue("extractionCode", link.extractionCode())
                .addValue("platform", link.platform().name()).addValue("position", link.position())
                .addValue("downloadPolicy", link.downloadPolicy().name());
    }
}
