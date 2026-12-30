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
        assertThat(new MarketingProperties(null, null).allowed(other)).isTrue();
        assertThat(new MarketingProperties(Set.of(), Set.of(owner)).allowed(other)).isFalse();
        assertThat(new MarketingProperties(Set.of(), Set.of(owner)).allowed(owner)).isTrue();
        assertThat(new MarketingProperties(Set.of(other), Set.of(owner)).allowed(owner)).isFalse();
    }
}
