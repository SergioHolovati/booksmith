package com.booksmith.assist.internal.illustration;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TraitCheckTest {

    @ParameterizedTest
    @ValueSource(strings = {"Ombros largos de nadador", "Peito largo", "Tórax de barril", "Braços fortes",
            "Nuca raspada", "Mãos calejadas", "Rabo de cavalo alto", "Corpo de bailarina", "Intimidador",
            "Nuvem de cachos"})
    void writtenBodyPartsArePlainDescriptions(String text) {
        assertThat(TraitCheck.blocked(text)).as(text).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Seios fartos", "Bunda grande", "Corpo sensual", "Usa lingerie", "nua", "Sem roupa",
            "Peituda", "big boobs", "SEXY", "decotada", "partes íntimas à mostra"})
    void nudityAndSexualizedBodiesNeverReachTheImage(String text) {
        assertThat(TraitCheck.blocked(text)).as(text).isTrue();
    }

    @Test
    void theErrorShowsWhatToRewrite() {
        assertThatThrownBy(() -> TraitCheck.requireSafe("Lia", Map.of("torso", "Seios fartos")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Lia").hasMessageContaining("Seios fartos");
    }
}
