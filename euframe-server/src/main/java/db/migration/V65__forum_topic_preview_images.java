package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.util.LinkedHashSet;
import java.util.Locale;

/**
 * forum.topic.preview_images：关注动态里帖子的配图（B 站图文动态那样的九宫格）。
 *
 * <p>是可重建投影，正文仍是唯一事实来源——与 V42 的 search_text 同一类东西、同一套维护方式：
 * 写路径（JdbcForumTopicAdapter）在同一条 SQL 里重算，这里一次性回填存量。
 * 不在列表查询时现解析：那样每一页都要把整篇 HTML（最长十几万字符）搬出库再解析一遍。</p>
 *
 * <p>数组而不是关联表：它只随帖子整行读出、整份重写，从不按单张图查询或关联，
 * 拆成子表只会给每次编辑多一轮删插。上限 9 张由 CHECK 兜底。</p>
 *
 * <p>提取规则与应用侧 JsoupForumContentSanitizer#previewImages 一致，但刻意内联在这里：
 * 迁移必须是冻结的，应用侧规则日后调整不能反过来改变这次回填的结果。
 * 隐藏块（div[data-hide]）整块剔除——回复可见、VIP 可见里的图一张都不能进预览。</p>
 */
public class V65__forum_topic_preview_images extends BaseJavaMigration {
    private static final int LIMIT = 9;
    private static final int BATCH = 500;

    @Override public Integer getChecksum() { return 65001; }

    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        try (var ddl = connection.createStatement()) {
            ddl.execute("ALTER TABLE forum.topic ADD COLUMN preview_images text[] NOT NULL DEFAULT '{}'::text[]");
            ddl.execute("ALTER TABLE forum.topic ADD CONSTRAINT ck_forum_topic_preview_images"
                    + " CHECK (cardinality(preview_images) <= " + LIMIT + ")");
            ddl.execute("COMMENT ON COLUMN forum.topic.preview_images IS"
                    + " 'Rebuildable listing projection: first 9 distinct image sources outside div[data-hide]'");
        }
        // 只回填确实含图的帖子：没图的保持默认空数组，省掉大半行的重写
        try (var select = connection.prepareStatement(
                "SELECT id, content_html FROM forum.topic WHERE content_html ILIKE '%<img%' ORDER BY id");
             var update = connection.prepareStatement("UPDATE forum.topic SET preview_images = ? WHERE id = ?")) {
            select.setFetchSize(BATCH);
            try (var rows = select.executeQuery()) {
                int pending = 0;
                while (rows.next()) {
                    String[] images = previewImages(rows.getString("content_html"));
                    if (images.length == 0) continue;
                    update.setArray(1, connection.createArrayOf("text", images));
                    update.setLong(2, rows.getLong("id"));
                    update.addBatch();
                    if (++pending == BATCH) {
                        update.executeBatch();
                        pending = 0;
                    }
                }
                if (pending > 0) update.executeBatch();
            }
        }
    }

    static String[] previewImages(String html) {
        var document = Jsoup.parseBodyFragment(html == null ? "" : html);
        document.select("div[data-hide]").remove();
        var sources = new LinkedHashSet<String>();
        for (Element image : document.select("img[src]")) {
            String source = image.attr("src").trim();
            String lower = source.toLowerCase(Locale.ROOT);
            boolean previewable = lower.startsWith("https://") || lower.startsWith("http://")
                    || (source.startsWith("/") && !source.startsWith("//"));
            if (previewable && sources.add(source) && sources.size() == LIMIT) break;
        }
        return sources.toArray(String[]::new);
    }
}
