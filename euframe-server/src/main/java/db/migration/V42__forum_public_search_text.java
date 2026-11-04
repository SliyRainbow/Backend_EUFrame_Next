package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.jsoup.Jsoup;

/** HTML requires a parser: regex removal would leak nested hidden blocks. */
public class V42__forum_public_search_text extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 42001; }

    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        try (var ddl = connection.createStatement()) {
            ddl.execute("ALTER TABLE forum.topic ADD COLUMN search_text text NOT NULL DEFAULT ''");
            ddl.execute("COMMENT ON COLUMN forum.topic.search_text IS 'Rebuildable plain-text search projection; div[data-hide] content excluded'");
        }
        try (var select = connection.prepareStatement("SELECT id, content_html FROM forum.topic ORDER BY id");
             var update = connection.prepareStatement("UPDATE forum.topic SET search_text = ? WHERE id = ?")) {
            select.setFetchSize(500);
            try (var rows = select.executeQuery()) {
                int pending = 0;
                while (rows.next()) {
                    var document = Jsoup.parseBodyFragment(rows.getString("content_html"));
                    document.select("div[data-hide]").remove();
                    update.setString(1, document.text().trim());
                    update.setLong(2, rows.getLong("id"));
                    update.addBatch();
                    if (++pending == 500) {
                        update.executeBatch();
                        pending = 0;
                    }
                }
                if (pending > 0) update.executeBatch();
            }
        }
    }
}
