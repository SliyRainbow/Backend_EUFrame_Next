import com.eypasoft.euframe.content.adapter.out.sanitization.JsoupRichTextSanitizer;
import com.eypasoft.euframe.forum.adapter.out.sanitization.JsoupForumContentSanitizer;
import com.eypasoft.euframe.interaction.adapter.out.sanitization.JsoupCommentSanitizer;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Applies the same HTML policies as the application to an offline import stream. */
public final class CanonicalizeBodies {
    private static final JsoupRichTextSanitizer ARTICLES = new JsoupRichTextSanitizer();
    private static final JsoupForumContentSanitizer FORUM = new JsoupForumContentSanitizer();
    private static final JsoupCommentSanitizer COMMENTS = new JsoupCommentSanitizer();

    public static void main(String[] args) throws Exception {
        var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line; (line = reader.readLine()) != null; ) {
            String[] fields = line.split("\\t", -1);
            String html = new String(Base64.getDecoder().decode(fields[2]), StandardCharsets.UTF_8);
            // A first pass unwraps legacy containers. Serializing the resulting DOM
            // a second time canonicalizes whitespace at paragraph boundaries.
            String cleaned = sanitize(fields[1], sanitize(fields[1], html));
            if (!cleaned.equals(sanitize(fields[1], cleaned))) {
                throw new IllegalStateException("Unstable native markup for " + fields[0]);
            }
            System.out.println(fields[0] + "\t" + Base64.getEncoder().encodeToString(cleaned.getBytes(StandardCharsets.UTF_8)));
        }
    }

    private static String sanitize(String kind, String html) {
        return switch (kind) {
            case "comment" -> COMMENTS.sanitize(html);
            case "forum_post", "plate" -> FORUM.sanitize(html);
            default -> ARTICLES.sanitize(html);
        };
    }
}
