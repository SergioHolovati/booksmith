package com.booksmith.engagement.internal;

import com.booksmith.billing.api.Plan;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NewsletterRendererTest {

    private static final TipCatalog.Tip FREE = TipCatalog.find("ditar").orElseThrow();
    private static final TipCatalog.Tip PLUS = TipCatalog.find("divulgar").orElseThrow();

    @Test
    void theEmailEscapesTheTextAndBringsTheUnsubscribeLink() {
        String html = NewsletterRenderer.render(
                new NewsletterRenderer.Content("Oi <b>você</b>\n\nSegundo parágrafo", "", List.of(FREE)),
                false, Plan.GRATIS, LocalDate.of(2027, 1, 15), "https://app", "https://app/api/v1/newsletter/"
                        + "unsubscribe?token=abc");
        assertThat(html).contains("Oi &lt;b&gt;você&lt;/b&gt;").doesNotContain("<b>você");
        assertThat(html).contains("Segundo parágrafo").contains("Você sabia?");
        assertThat(html).contains("https://app/ajuda/ditar-texto");
        assertThat(html).contains("unsubscribe?token=abc").contains("Não quero mais receber");
        assertThat(html).contains("janeiro").doesNotContain("Novidades");
    }

    @Test
    void aTipFromAnotherPlanSaysWhichPlanInTheRecipientsLanguage() {
        var content = new NewsletterRenderer.Content("Hi", "New things", List.of(PLUS));
        String pt = NewsletterRenderer.render(content, false, Plan.ESCRITOR, LocalDate.of(2027, 1, 1), "u", "x");
        assertThat(pt).contains("No plano Autor+.");
        String en = NewsletterRenderer.render(content, true, Plan.GRATIS, LocalDate.of(2027, 1, 1), "u", "x");
        assertThat(en).contains("On the Author+ plan.").contains("What's new").contains("January");
        String mine = NewsletterRenderer.render(content, false, Plan.AUTOR_PLUS, LocalDate.of(2027, 1, 1), "u", "x");
        assertThat(mine).doesNotContain("No plano");
    }
}
