package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.jsoup.Jsoup;

/** Bounded JDBC batches; HTML parsing keeps attributes and markup out of search results. */
public class V48__backfill_content_search_text extends BaseJavaMigration {
    @Override public Integer getChecksum() { return 48001; }

    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        try (var select = connection.prepareStatement("SELECT id,title,summary,body_html FROM content.article ORDER BY id");
             var update = connection.prepareStatement("UPDATE content.article SET search_text=? WHERE id=?")) {
            select.setFetchSize(500);
            try (var rows = select.executeQuery()) {
                int pending = 0;
                while (rows.next()) {
                    String body = rows.getString(4);
                    String title = rows.getString(2);
                    String summary = rows.getString(3);
                    update.setString(1, (title == null ? "" : title) + "\n" + (summary == null ? "" : summary)
                            + "\n" + Jsoup.parseBodyFragment(body == null ? "" : body).text());
                    update.setLong(2, rows.getLong(1));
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
