package com.eypasoft.euframe.content.adapter.out.export;

import com.eypasoft.euframe.content.application.query.LiteratureExportBook;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import javax.xml.parsers.DocumentBuilderFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EbookFileWriterTest {
    private final LiteratureExportBook book = new LiteratureExportBook(42, 9, "中文书名 & <测试>", "简介", List.of(
            new LiteratureExportBook.Chapter(301, "第一章 & 开始", "<p>你好，世界🌈</p><p>第二段<br>换行</p><script>恶意脚本</script><img src='https://external.test/a.png' alt='月光'>"),
            new LiteratureExportBook.Chapter(299, "第二章", "<p>最后一章\u0007\uFFFF</p>")));
    private final EbookFileWriter writer = new EbookFileWriter(new CalibreMobiConverter("unused-for-native-formats"));

    @Test
    void txtPreservesUnicodeParagraphsAndOrderAndCleansItsTemporaryFile() throws Exception {
        var file = writer.write(book, "作者", LiteratureExportFormat.TXT);
        try (file) {
            String text = Files.readString(file.path());
            assertTrue(text.startsWith("\uFEFF中文书名"));
            assertTrue(text.contains("你好，世界🌈\r\n\r\n第二段\r\n换行"));
            assertTrue(text.contains("[月光]"));
            assertFalse(text.contains("恶意脚本"));
            assertFalse(text.contains("<p>"));
            assertTrue(text.indexOf("第一章") < text.indexOf("第二章"));
            assertTrue(file.filename().endsWith(".txt"));
            assertFalse(file.filename().contains("<"));
        }
        assertFalse(Files.exists(file.path()));
        assertFalse(Files.exists(file.path().getParent()));
    }

    @Test
    void epubHasAStoredMimetypeValidXmlMetadataAndOrderedNavigation() throws Exception {
        try (var file = writer.write(book, "作者", LiteratureExportFormat.EPUB);
             var zip = new ZipFile(file.path().toFile(), StandardCharsets.UTF_8)) {
            var first = zip.entries().nextElement();
            assertEquals("mimetype", first.getName());
            assertEquals(ZipEntry.STORED, first.getMethod());
            assertEquals("application/epub+zip", new String(zip.getInputStream(first).readAllBytes(), StandardCharsets.UTF_8));
            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            for (var entry : zip.stream().filter(entry -> !entry.getName().equals("mimetype")).toList()) {
                try (var input = zip.getInputStream(entry)) { assertNotNull(factory.newDocumentBuilder().parse(input)); }
            }
            String opf = new String(zip.getInputStream(zip.getEntry("EPUB/package.opf")).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(opf.contains("<dc:creator>作者</dc:creator>"));
            assertTrue(opf.indexOf("idref=\"chapter-1\"") < opf.indexOf("idref=\"chapter-2\""));
            String chapter = new String(zip.getInputStream(zip.getEntry("EPUB/chapter-1.xhtml")).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(chapter.contains("你好，世界🌈"));
            assertFalse(chapter.contains("<script"));
            assertFalse(chapter.contains("external.test"));
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "EUFRAME_EBOOK_CONVERTER", matches = ".+")
    void calibreProducesAnActualMobiContainer() throws Exception {
        var converter = new EbookFileWriter(new CalibreMobiConverter(System.getenv("EUFRAME_EBOOK_CONVERTER")));
        try (var file = converter.write(book, "作者", LiteratureExportFormat.MOBI)) {
            byte[] bytes = Files.readAllBytes(file.path());
            assertTrue(bytes.length > 1024);
            assertEquals("BOOKMOBI", new String(bytes, 60, 8, StandardCharsets.US_ASCII));
        }
    }
}
