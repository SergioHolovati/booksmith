package com.booksmith.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ResendEmailSenderTest {

    private static ResendEmailSender sender(String logoUrl) {
        return new ResendEmailSender(new MailProperties(false, "", "Booksmith <a@b.c>", logoUrl), List.of());
    }

    @Test
    void todoEmailTemOLogoEONomeNoTopo() {
        String html = sender("https://app.example/icons/icon-192.png").withHeader("<p>oi</p>");

        assertThat(html).startsWith("<table").endsWith("<p>oi</p>")
                .contains("src=\"https://app.example/icons/icon-192.png\"").contains(">Booksmith</td>");
    }

    @Test
    void semEnderecoDoLogoOEmailSaiComoEra() {
        assertThat(sender("").withHeader("<p>oi</p>")).isEqualTo("<p>oi</p>");
        assertThat(sender(null).withHeader("<p>oi</p>")).isEqualTo("<p>oi</p>");
    }

    @Test
    void oEnderecoDoLogoEntraEscapado() {
        assertThat(sender("https://x/\"><script>").withHeader("")).doesNotContain("<script>");
    }
}
