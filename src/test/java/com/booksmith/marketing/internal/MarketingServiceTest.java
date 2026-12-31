package com.booksmith.marketing.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.marketing.internal.MarketingService.Link;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarketingServiceTest {

    @Test
    void theSuggestedAddressComesFromTheTitleWithoutAccents() {
        assertThat(MarketingService.slugOf("A Conversão do Farol!")).isEqualTo("a-conversao-do-farol");
        assertThat(MarketingService.slugOf("  Ló  ")).isEqualTo("meu-livro");
        assertThat(MarketingService.slugOf("x".repeat(80))).hasSize(60);
    }

    @Test
    void onlyHttpsLinksWithARealHost() {
        assertThat(MarketingService.https("https://www.amazon.com.br/dp/123")).isTrue();
        assertThat(MarketingService.https("http://www.amazon.com.br")).isFalse();
        assertThat(MarketingService.https("javascript:alert(1)")).isFalse();
        assertThat(MarketingService.https("https://localhost/x")).isFalse();
        assertThat(MarketingService.https("https://user:pass@evil.com")).isFalse();
        assertThat(MarketingService.https("https://a.com/ x")).isFalse();
        assertThat(MarketingService.https("https://a.com/" + "x".repeat(600))).isFalse();
    }

    @Test
    void linksKeepTheLabelOnlyForSiteAndOther() {
        List<Link> clean = MarketingService.links(List.of(
                new Link("AMAZON", "ignorado", " https://amazon.com.br/x "),
                new Link("site", "  Meu   site ", "https://meusite.com.br")));
        assertThat(clean).containsExactly(new Link("amazon", null, "https://amazon.com.br/x"),
                new Link("site", "Meu site", "https://meusite.com.br"));
    }

    @Test
    void unknownStoreOrTooManyLinksAreRefused() {
        assertThatThrownBy(() -> MarketingService.links(List.of(new Link("loja", null, "https://a.com"))))
                .isInstanceOf(ApiException.class).hasMessageContaining("loja da lista");
        List<Link> many = new ArrayList<>();
        for (int i = 0; i <= MarketingService.MAX_LINKS; i++) {
            many.add(new Link("other", "L" + i, "https://a.com/" + i));
        }
        assertThatThrownBy(() -> MarketingService.links(many)).isInstanceOf(ApiException.class);
        assertThat(MarketingService.links(null)).isEmpty();
    }

    @Test
    void accessFollowsTheListsLikeTheNovela() {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        assertThat(new MarketingProperties(null, null, false).allowed(other)).isTrue();
        assertThat(new MarketingProperties(Set.of(), Set.of(owner), false).allowed(other)).isFalse();
        assertThat(new MarketingProperties(Set.of(), Set.of(owner), false).allowed(owner)).isTrue();
        assertThat(new MarketingProperties(Set.of(other), Set.of(owner), false).allowed(owner)).isFalse();
    }

    @Test
    void readerQuotesAreAtMostThreeWithoutEmptyOnes() {
        List<MarketingService.Praise> praise = MarketingService.praise(List.of(
                new MarketingService.Praise(" ", "Ana"), new MarketingService.Praise("Li numa noite", " "),
                new MarketingService.Praise("x".repeat(400), "Bia"), new MarketingService.Praise("Três", null),
                new MarketingService.Praise("Quatro", null)));
        assertThat(praise).hasSize(MarketingService.MAX_PRAISE);
        assertThat(praise.get(0).name()).isNull();
        assertThat(praise.get(1).text()).hasSize(MarketingService.MAX_PRAISE_TEXT);
        assertThat(MarketingService.praise(null)).isEmpty();
    }

    @Test
    void theSampleKeepsWholeParagraphsUpToTheLimit() {
        assertThat(MarketingService.sampleParagraphs(List.of("Um.\n\n  Dois.  ", " ", "Três."))).containsExactly("Um.",
                "Dois.", "Três.");
        String big = "p".repeat(20_000);
        assertThat(MarketingService.sampleParagraphs(List.of(big, big))).containsExactly(big);
        assertThat(MarketingService.sampleParagraphs(java.util.Arrays.asList(null, ""))).isEmpty();
    }

    @Test
    void theLeadEmailNeedsARealShapeWithoutRegex() {
        assertThat(MarketingService.looksLikeEmail("ana@exemplo.com.br")).isTrue();
        assertThat(MarketingService.looksLikeEmail("a@b.co")).isTrue();
        assertThat(MarketingService.looksLikeEmail("")).isFalse();
        assertThat(MarketingService.looksLikeEmail("sem-arroba.com")).isFalse();
        assertThat(MarketingService.looksLikeEmail("@exemplo.com")).isFalse();
        assertThat(MarketingService.looksLikeEmail("ana@exemplo")).isFalse();
        assertThat(MarketingService.looksLikeEmail("ana@@exemplo.com")).isFalse();
        assertThat(MarketingService.looksLikeEmail("ana@exemplo..com")).isFalse();
        assertThat(MarketingService.looksLikeEmail("ana@exemplo.com.")).isFalse();
        assertThat(MarketingService.looksLikeEmail("an a@exemplo.com")).isFalse();
        assertThat(MarketingService.looksLikeEmail("a".repeat(65) + "@exemplo.com")).isFalse();
        assertThat(MarketingService.looksLikeEmail("a@" + "b.".repeat(130) + "com")).isFalse();
    }

    @Test
    void theLaunchDateMustBeARealDate() {
        assertThat(MarketingService.parseDate(" ")).isNull();
        assertThat(MarketingService.parseDate("2027-03-15")).hasToString("2027-03-15");
        assertThatThrownBy(() -> MarketingService.parseDate("15/03/2027")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> MarketingService.parseDate("1990-01-01")).isInstanceOf(ApiException.class);
    }
}
