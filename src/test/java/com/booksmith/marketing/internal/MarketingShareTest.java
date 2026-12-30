package com.booksmith.marketing.internal;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MarketingShareTest {

    @Test
    void thePreviewEscapesTheAuthorTextAndUsesTheCover() {
        var page = new MarketingService.PublicPage("o-farol", "O <Farol> \"de\" Lia", "/media/u/covers/c.jpg",
                "Lia acende o farol.", "Toda luz & chama.", "Longa", List.of(), List.of(), List.of(), List.of(), List.of(),
                null, false, null, false);
        String html = MarketingShare.html(page, "https://booksmith.com.br");
        assertThat(html).contains("<title>O &lt;Farol&gt; &quot;de&quot; Lia</title>")
                .contains("content=\"Toda luz &amp; chama. Lia acende o farol.\"")
                .contains("og:image\" content=\"https://booksmith.com.br/media/u/covers/c.jpg\"")
                .contains("og:url\" content=\"https://booksmith.com.br/l/o-farol\"")
                .doesNotContain("<Farol>");
    }

    @Test
    void withoutCoverOrSloganThePreviewStillWorks() {
        var page = new MarketingService.PublicPage("x-y", "Livro", null, "Uma frase " + "longa ".repeat(60), "",
                "", List.of(), List.of(), List.of(), List.of(), List.of(), null, false, null, false);
        String html = MarketingShare.html(page, "https://booksmith.com.br");
        assertThat(html).doesNotContain("og:image").contains("twitter:card\" content=\"summary\"");
        assertThat(MarketingShare.shorten("a ".repeat(300))).hasSizeLessThanOrEqualTo(MarketingShare.DESCRIPTION_MAX);
    }
}
