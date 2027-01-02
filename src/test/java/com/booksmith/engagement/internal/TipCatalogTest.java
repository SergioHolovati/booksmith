package com.booksmith.engagement.internal;

import com.booksmith.billing.api.Plan;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TipCatalogTest {

    @Test
    void everyTipHasAUniqueIdAndTextInBothLanguages() {
        Set<String> ids = new HashSet<>();
        for (TipCatalog.Tip tip : TipCatalog.TIPS) {
            assertThat(ids.add(tip.id())).as("id repetido: %s", tip.id()).isTrue();
            assertThat(tip.id()).matches("[a-z0-9-]+");
            assertThat(tip.pt()).startsWith("Você sabia");
            assertThat(tip.en()).startsWith("Did you know");
            assertThat(tip.from()).isNotNull();
            if (tip.help() != null) {
                assertThat(tip.help()).matches("[a-z0-9-]+");
            }
        }
        assertThat(TipCatalog.TIPS).hasSizeGreaterThan(20);
    }

    @Test
    void theFreePlanHasTipsAndAPaidTipIsIncludedOnlyFromItsPlanUp() {
        assertThat(TipCatalog.TIPS).anyMatch(t -> t.from() == Plan.GRATIS);
        TipCatalog.Tip divulgar = TipCatalog.find("divulgar").orElseThrow();
        assertThat(TipCatalog.includedIn(divulgar, Plan.AUTOR)).isFalse();
        assertThat(TipCatalog.includedIn(divulgar, Plan.AUTOR_PLUS)).isTrue();
        TipCatalog.Tip ditar = TipCatalog.find("ditar").orElseThrow();
        assertThat(TipCatalog.includedIn(ditar, Plan.GRATIS)).isTrue();
        assertThat(TipCatalog.label(Plan.AUTOR_PLUS, true)).isEqualTo("Author+");
    }

    @Test
    void dictationIsFreeButTheAiPunctuationIsNotSoldAsFree() {
        // O ditado não gasta IA; a pontuação com IA gasta (a dica não pode dizer o contrário)
        assertThat(TipCatalog.find("ditar").orElseThrow().pt()).contains("não gasta usos de IA");
        assertThat(TipCatalog.find("pontuar").orElseThrow().pt()).doesNotContain("não gasta");
    }

    @Test
    void theNewsletterTakesThreeFreeTipsAndOnePaidOneTheLeastUsedFirst() {
        var first = NewsletterService.pickTips(Map.of());
        assertThat(first).hasSize(4);
        assertThat(first.subList(0, 3)).allMatch(id -> TipCatalog.find(id).orElseThrow().from() == Plan.GRATIS);
        assertThat(TipCatalog.find(first.get(3)).orElseThrow().from()).isNotEqualTo(Plan.GRATIS);

        Map<String, Integer> used = new java.util.HashMap<>();
        first.forEach(id -> used.put(id, 1));
        assertThat(NewsletterService.pickTips(used)).doesNotContainAnyElementsOf(first);
    }
}
