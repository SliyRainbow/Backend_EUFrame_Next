package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

/**
 * 媒体资产的公开可读性判定。
 *
 * <p>这条查询在最热的路径上：{@code system.storage_location} 当前唯一一条是
 * {@code delivery_mode='application-stream'}，也就是**每个媒体字节**都要先过它。
 * 图集平均 30 张图、最多 101 张，所以它的单次成本会被成倍放大。</p>
 *
 * <p>此前的实现要 UNION 8 处引用来源（其中字幕、歌词还要 2 跳回到 article），
 * 实测规划 28–34ms、执行 0.6ms——规划成本是执行的 50 倍，且随 schema 复杂度而非
 * 数据量变化，数据再少也省不掉。更要紧的是它是同一套引用枚举在代码里的 4 份拷贝之一，
 * 加一个内容类型漏改这里就会让媒体 403 或泄露。</p>
 *
 * <p>现在只查 {@code content.article_media} 注册表（V34 引入，由各来源表的触发器维护）：
 * 按 {@code asset_id} 走 {@code idx_article_media_asset}，再按主键 join 回 article 取状态。
 * 实测规划 31ms → <b>11ms</b>、执行 0.63ms → <b>0.055ms</b>。</p>
 *
 * <p>公开素材（V95 的 {@code publicly_readable}：头像、横幅、论坛与商城图）按主键先判，命中就不再查文章。</p>
 *
 * <p><b>分级门禁必须在这里判</b>（V35）：feed / 搜索 / 详情的过滤只挡住了列表入口，
 * 媒体字节的 URL 是可猜测的（自增 id），不在这里把 {@code content_rating} 一并判掉，
 * 成人内容的正片与封面就能被直连拉走。同一条查询顺带取分级，零额外往返。</p>
 */
@Repository
public class JdbcMediaAssetAccessReader implements MediaAssetAccessReader {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcMediaAssetAccessReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isReadableAt(long assetId, ContentRating viewerRating) {
        if (assetId <= 0) return false;
        // 上限缺失按最严（GENERAL）处理：门禁的失败方向必须是收紧
        ContentRating effective = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        Boolean readable = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM content.media_asset asset WHERE asset.id = :assetId AND asset.publicly_readable
                ) OR EXISTS (
                    SELECT 1
                    FROM content.article_media media
                    JOIN content.article a ON a.id = media.article_id
                    WHERE media.asset_id = :assetId
                      AND %s
                )
                """.formatted(ContentVisibilitySql.READABLE_TO_VIEWER), Map.of("assetId", assetId, "viewerRatings", effective.atMostNames()), Boolean.class);
        return Boolean.TRUE.equals(readable);
    }
}
