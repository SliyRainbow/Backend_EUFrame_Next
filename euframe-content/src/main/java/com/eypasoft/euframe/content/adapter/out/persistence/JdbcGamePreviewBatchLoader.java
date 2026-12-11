package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.domain.model.GamePlatform;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 游戏卡片扩展预览批量加载器：为当前页中的 {@code GAME} 作品一次性补齐支持平台与实机截图资产 ID。
 *
 * <p>仅当当前页存在游戏作品时执行两条带索引的 {@code IN} 批量查询，对非游戏频道零开销；
 * 实机截图自动跳过各自的有效封面资产 ID，最多保留 {@value #MAX_SCREENSHOTS} 张供桌面端悬停按需轮播预览。</p>
 */
final class JdbcGamePreviewBatchLoader {

    static final int MAX_SCREENSHOTS = 4;

    private JdbcGamePreviewBatchLoader() {
    }

    record GameExtras(List<String> platforms, List<Long> screenshotAssetIds) {
        static final GameExtras EMPTY = new GameExtras(List.of(), List.of());
    }

    static Map<Long, GameExtras> load(NamedParameterJdbcTemplate jdbc, Map<Long, Long> coverByGameId) {
        if (coverByGameId == null || coverByGameId.isEmpty()) return Map.of();
        List<Long> gameIds = List.copyOf(coverByGameId.keySet());
        Map<String, Object> params = Map.of("articleIds", gameIds);

        Map<Long, EnumSet<GamePlatform>> platformsByGame = new LinkedHashMap<>();
        jdbc.query("""
                SELECT article_id, platform FROM content.game_package WHERE article_id IN (:articleIds)
                UNION
                SELECT article_id, platform FROM content.game_download_link WHERE article_id IN (:articleIds)
                """, params, rs -> {
            while (rs.next()) {
                long articleId = rs.getLong("article_id");
                GamePlatform parsed = parsePlatform(rs.getString("platform"));
                if (parsed != null) {
                    platformsByGame.computeIfAbsent(articleId, ignored -> EnumSet.noneOf(GamePlatform.class))
                            .add(parsed);
                }
            }
            return null;
        });

        Map<Long, Set<Long>> screenshotsByGame = new LinkedHashMap<>();
        jdbc.query("""
                SELECT aa.article_id, aa.asset_id
                FROM content.article_asset aa
                JOIN content.media_asset ma ON ma.id = aa.asset_id
                WHERE aa.article_id IN (:articleIds)
                  AND aa.asset_role = 'PROMOTION'
                  AND ma.media_kind = 'IMAGE'
                  AND ma.status = 'READY'
                ORDER BY aa.article_id, aa.position, aa.id
                """, params, rs -> {
            while (rs.next()) {
                long articleId = rs.getLong("article_id");
                long assetId = rs.getLong("asset_id");
                if (Objects.equals(coverByGameId.get(articleId), assetId)) continue;
                Set<Long> shots = screenshotsByGame.computeIfAbsent(articleId, ignored -> new LinkedHashSet<>());
                if (shots.size() < MAX_SCREENSHOTS) {
                    shots.add(assetId);
                }
            }
            return null;
        });

        Map<Long, GameExtras> result = new LinkedHashMap<>(gameIds.size());
        for (Long gameId : gameIds) {
            EnumSet<GamePlatform> set = platformsByGame.get(gameId);
            List<String> platforms = set == null || set.isEmpty()
                    ? List.of()
                    : set.stream().sorted(Comparator.comparingInt(Enum::ordinal)).map(Enum::name).toList();
            Set<Long> shotSet = screenshotsByGame.get(gameId);
            List<Long> screenshots = shotSet == null || shotSet.isEmpty() ? List.of() : new ArrayList<>(shotSet);
            result.put(gameId, new GameExtras(platforms, screenshots));
        }
        return result;
    }

    private static GamePlatform parsePlatform(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return GamePlatform.valueOf(raw.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
