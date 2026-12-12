package com.booksmith.shelf.internal;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ShelfPlagiarismTest {

    private static final String TEXT = "Lia abriu a porta do café da avó e viu as xícaras alinhadas na prateleira de "
            + "madeira escura. Tomás esperava lá fora, com a carta no bolso e o chapéu na mão, sem saber o que dizer "
            + "a ela depois de tantos anos longe da cidade. O vento trazia o cheiro do mar e das redes molhadas do porto, "
            + "e as gaivotas gritavam sobre os telhados como se anunciassem uma tempestade que ninguém queria ver.";

    @Test
    void sameTextWithOtherPunctuationCaseAndAccentsGivesTheSamePrints() {
        String copied = "<p>" + TEXT.toUpperCase().replace(",", ";").replace("é", "e") + "</p>";

        assertThat(ShelfPlagiarism.fingerprints(copied)).isEqualTo(ShelfPlagiarism.fingerprints(TEXT));
        assertThat(ShelfPlagiarism.fingerprints(TEXT)).isNotEmpty();
    }

    @Test
    void differentTextSharesAlmostNothing() {
        String other = "A nave pousou no deserto vermelho de Marte enquanto os três astronautas discutiam quem sairia "
                + "primeiro para coletar as amostras de gelo que a missão inteira esperava encontrar debaixo das rochas "
                + "antigas, perto da cratera onde o rádio tinha falhado pela última vez na semana anterior ao pouso.";
        Set<Long> shared = new HashSet<>(ShelfPlagiarism.fingerprints(TEXT));
        shared.retainAll(ShelfPlagiarism.fingerprints(other));

        assertThat(shared).isEmpty();
    }

    @Test
    void shortTextHasFewPrints() {
        List<Long> prints = ShelfPlagiarism.fingerprints("Ela disse oi.");

        assertThat(prints).isEmpty();
    }
}
