package com.eypasoft.euframe.content.adapter.out.export;

import com.eypasoft.euframe.content.application.port.out.LiteratureFileWriter;
import com.eypasoft.euframe.content.application.query.GeneratedLiteratureFile;
import com.eypasoft.euframe.content.application.query.LiteratureExportBook;
import com.eypasoft.euframe.content.domain.model.LiteratureExportFormat;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Component
public class EbookFileWriter implements LiteratureFileWriter {
    private final CalibreMobiConverter mobi;
    public EbookFileWriter(CalibreMobiConverter mobi) { this.mobi = mobi; }

    @Override
    public GeneratedLiteratureFile write(LiteratureExportBook book, String author, LiteratureExportFormat format) throws IOException {
        Path directory = Files.createTempDirectory("euframe-book-");
        Path output = directory.resolve("book." + format.extension());
        Path epub = directory.resolve("source.epub");
        boolean complete = false;
        try {
            switch (format) {
                case TXT -> writeText(book, author, output);
                case EPUB -> writeEpub(book, author, output);
                case MOBI -> {
                    writeEpub(book, author, epub);
                    mobi.convert(epub, output);
                }
            }
            if (!Files.isRegularFile(output) || Files.size(output) == 0 || Files.size(output) > 64L * 1024 * 1024) {
                throw new IOException("Invalid ebook output size");
            }
            String name = book.title().replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]", "_").strip();
            if (name.isEmpty()) name = "book-" + book.id();
            complete = true;
            return new GeneratedLiteratureFile(output, name + "." + format.extension(), format);
        } finally {
            Files.deleteIfExists(epub);
            if (!complete) {
                Files.deleteIfExists(output);
                Files.deleteIfExists(directory);
            }
        }
    }

    private static void writeText(LiteratureExportBook book, String author, Path output) throws IOException {
        try (var text = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            text.write('\uFEFF'); // UTF-8 BOM for readers that otherwise guess a legacy Chinese encoding.
            text.write(book.title() + "\r\n" + author + "\r\n\r\n");
            if (book.summary() != null && !book.summary().isBlank()) text.write(book.summary() + "\r\n\r\n");
            for (var chapter : book.chapters()) {
                text.write(chapter.title() + "\r\n\r\n");
                text.write(EbookText.plain(chapter.bodyHtml()).replace("\r\n", "\n").replace("\n", "\r\n"));
                text.write("\r\n\r\n");
            }
        }
    }

    private static void writeEpub(LiteratureExportBook book, String author, Path output) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(output), StandardCharsets.UTF_8)) {
            byte[] mime = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            var first = new ZipEntry("mimetype");
            var crc = new CRC32();
            crc.update(mime);
            first.setMethod(ZipEntry.STORED);
            first.setSize(mime.length);
            first.setCrc(crc.getValue());
            zip.putNextEntry(first);
            zip.write(mime);
            zip.closeEntry();
            entry(zip, "META-INF/container.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                    <rootfiles><rootfile full-path="EPUB/package.opf" media-type="application/oebps-package+xml"/></rootfiles>
                    </container>
                    """);
            StringBuilder manifest = new StringBuilder();
            StringBuilder spine = new StringBuilder();
            StringBuilder navigation = new StringBuilder();
            StringBuilder ncx = new StringBuilder();
            int index = 0;
            for (var chapter : book.chapters()) {
                index++;
                String id = "chapter-" + index;
                String title = EbookText.xml(chapter.title());
                manifest.append("<item id=\"").append(id).append("\" href=\"").append(id)
                        .append(".xhtml\" media-type=\"application/xhtml+xml\"/>");
                spine.append("<itemref idref=\"").append(id).append("\"/>");
                navigation.append("<li><a href=\"").append(id).append(".xhtml\">").append(title).append("</a></li>");
                ncx.append("<navPoint id=\"").append(id).append("\" playOrder=\"").append(index)
                        .append("\"><navLabel><text>").append(title).append("</text></navLabel><content src=\"")
                        .append(id).append(".xhtml\"/></navPoint>");
                entry(zip, "EPUB/" + id + ".xhtml", xhtml(title,
                        "<h1>" + title + "</h1>" + EbookText.document(chapter.bodyHtml()).body().html()));
            }
            entry(zip, "EPUB/nav.xhtml", xhtml(EbookText.xml(book.title()),
                    "<nav epub:type=\"toc\" id=\"toc\"><h1>目录</h1><ol>" + navigation + "</ol></nav>"));
            String identifier = "urn:euframe:literature:" + book.id();
            entry(zip, "EPUB/toc.ncx", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                    <head><meta name="dtb:uid" content="%s"/><meta name="dtb:depth" content="1"/>
                    <meta name="dtb:totalPageCount" content="0"/><meta name="dtb:maxPageNumber" content="0"/></head>
                    <docTitle><text>%s</text></docTitle><navMap>%s</navMap></ncx>
                    """.formatted(identifier, EbookText.xml(book.title()), ncx));
            entry(zip, "EPUB/package.opf", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="book-id">
                    <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:identifier id="book-id">%s</dc:identifier><dc:title>%s</dc:title>
                    <dc:creator>%s</dc:creator><dc:language>zh</dc:language><dc:description>%s</dc:description>
                    <meta property="dcterms:modified">%s</meta></metadata>
                    <manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>%s</manifest>
                    <spine toc="ncx">%s</spine></package>
                    """.formatted(identifier, EbookText.xml(book.title()), EbookText.xml(author), EbookText.xml(book.summary()),
                    Instant.now().truncatedTo(ChronoUnit.SECONDS), manifest, spine));
        }
    }

    private static String xhtml(String title, String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"zh\">"
                + "<head><title>" + title + "</title></head><body>" + body + "</body></html>";
    }

    private static void entry(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(EbookText.xmlCharacters(text).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
