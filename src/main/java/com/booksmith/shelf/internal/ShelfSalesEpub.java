package com.booksmith.shelf.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * O ePub do livro comprado na Estante: a cópia publicada (a que foi vendida), com a marca de quem comprou (nome,
 * e-mail e o número do pedido) no começo do livro e no fim de cada capítulo. As imagens ficam de fora (estão no
 * servidor, que o leitor de ePub não acessa); as legendas ficam.
 */
@Component
public class ShelfSalesEpub {

    private static final Pattern IMAGE = Pattern.compile("<img\\b[^>]*/>");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")
            .withZone(ZoneId.of("America/Sao_Paulo"));

    private final JdbcClient jdbc;
    private final UserDirectory users;

    ShelfSalesEpub(JdbcClient jdbc, UserDirectory users) {
        this.jdbc = jdbc;
        this.users = users;
    }

    record Chapter(String title, String html) {
    }

    record Order(UUID id, Timestamp paidAt) {
    }

    /** Só para quem comprou o livro inteiro (pago e não reembolsado); 403 {@code shelf_epub_not_bought} se não. */
    @Transactional(readOnly = true)
    public byte[] write(ShelfReading.WorkCard work, UUID buyerId) {
        Order order = jdbc.sql("""
                        select id, paid_at from shelf.purchases
                         where work_id = :work and buyer_id = :buyer and chapter_id is null and status = 'paid'
                         order by paid_at limit 1
                        """)
                .param("work", work.id()).param("buyer", buyerId)
                .query((rs, n) -> new Order(rs.getObject("id", UUID.class), rs.getTimestamp("paid_at")))
                .optional()
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "shelf_epub_not_bought",
                        "O ePub é de quem comprou o livro inteiro."));
        List<Chapter> chapters = jdbc.sql("select title, html from shelf.chapters where work_id = :work order by position")
                .param("work", work.id())
                .query((rs, n) -> new Chapter(rs.getString("title"), rs.getString("html"))).list();
        String name = users.displayName(buyerId).orElse("Leitor");
        String email = users.email(buyerId).map(ShelfSalesEpub::masked).orElse("");
        String mark = "Exemplar de %s%s · comprado em %s · pedido %s".formatted(name,
                email.isEmpty() ? "" : " (" + email + ")", DATE.format(order.paidAt().toInstant()),
                order.id().toString().substring(0, 8));
        return zip(work, chapters, mark);
    }

    static byte[] zip(ShelfReading.WorkCard work, List<Chapter> chapters, String mark) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            stored(zip, "mimetype", "application/epub+zip");
            add(zip, "META-INF/container.xml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                    </container>
                    """);
            String language = "pt-BR";
            add(zip, "OEBPS/front.xhtml", page(language, work.title(), "<section class=\"front\"><h1>" + escape(work.title())
                    + "</h1><p>" + escape(work.authorName()) + "</p><p class=\"mark\">" + escape(mark) + "</p></section>"));
            StringBuilder manifest = new StringBuilder();
            StringBuilder spine = new StringBuilder();
            StringBuilder nav = new StringBuilder();
            for (int i = 0; i < chapters.size(); i++) {
                Chapter chapter = chapters.get(i);
                String file = "chapter-%d.xhtml".formatted(i + 1);
                String body = "<section><h2>" + escape(chapter.title()) + "</h2>"
                        + IMAGE.matcher(chapter.html() == null ? "" : chapter.html()).replaceAll("")
                        + "<p class=\"mark\">" + escape(mark) + "</p></section>";
                add(zip, "OEBPS/" + file, page(language, chapter.title(), body));
                manifest.append("<item id=\"c").append(i + 1).append("\" href=\"").append(file)
                        .append("\" media-type=\"application/xhtml+xml\"/>");
                spine.append("<itemref idref=\"c").append(i + 1).append("\"/>");
                nav.append("<li><a href=\"").append(file).append("\">").append(escape(chapter.title())).append("</a></li>");
            }
            add(zip, "OEBPS/nav.xhtml", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="%s">
                    <head><title>%s</title></head>
                    <body><nav epub:type="toc"><h1>Sumário</h1><ol>%s</ol></nav></body></html>
                    """.formatted(language, escape(work.title()), nav));
            add(zip, "OEBPS/content.opf", """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xml:lang="%s">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:identifier id="id">urn:uuid:%s</dc:identifier>
                        <dc:title>%s</dc:title>
                        <dc:creator>%s</dc:creator>
                        <dc:language>%s</dc:language>
                        <meta property="dcterms:modified">2026-01-01T00:00:00Z</meta>
                      </metadata>
                      <manifest>
                        <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                        <item id="front" href="front.xhtml" media-type="application/xhtml+xml"/>
                        %s
                      </manifest>
                      <spine><itemref idref="front"/>%s</spine>
                    </package>
                    """.formatted(language, work.id(), escape(work.title()), escape(work.authorName()), language,
                    manifest, spine));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    /** "ma***@gmail.com": dá para reconhecer o dono sem entregar o e-mail inteiro a quem achar o arquivo. */
    static String masked(String email) {
        int at = email.indexOf('@');
        if (at < 1) {
            return "";
        }
        return email.substring(0, Math.min(2, at)) + "***" + email.substring(at);
    }

    private static String page(String language, String title, String body) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml" xml:lang="%s">
                <head><title>%s</title><style>.mark{font-size:.75em;color:#777;text-align:center;margin-top:2em}</style></head>
                <body>%s</body></html>
                """.formatted(language, escape(title), body);
    }

    /** O "mimetype" vai primeiro e sem compressão, como o ePub exige. */
    private static void stored(ZipOutputStream zip, String name, String text) throws IOException {
        byte[] data = text.getBytes(StandardCharsets.US_ASCII);
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(data.length);
        CRC32 crc = new CRC32();
        crc.update(data);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(data);
        zip.closeEntry();
    }

    private static void add(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
