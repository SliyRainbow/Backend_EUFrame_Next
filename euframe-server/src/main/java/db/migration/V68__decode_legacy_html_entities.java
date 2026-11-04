package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.jsoup.Jsoup;
import org.jsoup.parser.Parser;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;

/**
 * 老站迁移遗留的 HTML 转义：作品标题和标签名是纯文本字段，却存着 {@code Win&amp;Mac}、{@code 第三十六章&nbsp; 黑暗降临}，
 * 页面按文本输出，用户看到的就是字面上的 {@code &amp;}。
 *
 * <p>只来自那次迁移：现在的写入路径不做 HTML 转义（纯文本由前端按文本渲染），开发库上共 9 个标题、1 个标签。
 * 这里各解码一次（{@link Parser#unescapeEntities} 只解一层：{@code &amp;lt;} 得到字面的 {@code &lt;}，不会再被解成 {@code <}），
 * 不间断空格换成普通空格、连续空白并成一个；解码后不变的行不写。</p>
 *
 * <p>标题改了，search_text 这个投影要跟着重算，公式与 V48 相同、刻意内联（迁移必须冻结，
 * 应用侧日后调整不能改变这次的结果）。标签名解码后若与已有标签撞名（normalized_name 唯一），
 * 跳过不动——那是同义词合并的事，交给后台的标签管理。</p>
 */
public class V68__decode_legacy_html_entities extends BaseJavaMigration {
    private static final String ENTITY = "'&(#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]*);'";

    @Override public Integer getChecksum() { return 68001; }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        decodeTitles(connection);
        decodeTagNames(connection);
    }

    private static void decodeTitles(Connection connection) throws SQLException {
        try (var select = connection.prepareStatement(
                "SELECT id, title, summary, body_html FROM content.article WHERE title ~ " + ENTITY + " ORDER BY id");
             var update = connection.prepareStatement(
                     "UPDATE content.article SET title = ?, search_text = ? WHERE id = ?")) {
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    String title = rows.getString("title");
                    String decoded = decode(title);
                    if (decoded.equals(title) || decoded.isEmpty()) continue;
                    String summary = rows.getString("summary");
                    String body = rows.getString("body_html");
                    update.setString(1, decoded);
                    update.setString(2, decoded + "\n" + (summary == null ? "" : summary) + "\n"
                            + Jsoup.parseBodyFragment(body == null ? "" : body).text());
                    update.setLong(3, rows.getLong("id"));
                    update.addBatch();
                }
            }
            update.executeBatch();
        }
    }

    private static void decodeTagNames(Connection connection) throws SQLException {
        try (var select = connection.prepareStatement(
                "SELECT id, name FROM content.tag WHERE name ~ " + ENTITY + " ORDER BY id");
             var taken = connection.prepareStatement(
                     "SELECT 1 FROM content.tag WHERE normalized_name = ? AND id <> ?");
             var update = connection.prepareStatement(
                     "UPDATE content.tag SET name = ?, normalized_name = ? WHERE id = ?")) {
            try (var rows = select.executeQuery()) {
                while (rows.next()) {
                    long id = rows.getLong("id");
                    String name = rows.getString("name");
                    String decoded = decode(name);
                    if (decoded.equals(name) || decoded.isEmpty()) continue;
                    String normalized = decoded.toLowerCase(Locale.ROOT);
                    taken.setString(1, normalized);
                    taken.setLong(2, id);
                    try (var clash = taken.executeQuery()) {
                        if (clash.next()) continue;
                    }
                    update.setString(1, decoded);
                    update.setString(2, normalized);
                    update.setLong(3, id);
                    update.executeUpdate();
                }
            }
        }
    }

    static String decode(String value) {
        return Parser.unescapeEntities(value, false)
                .replace('\u00A0', ' ')
                .replaceAll("\\s+", " ")
                .trim();
    }
}
