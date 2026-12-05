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

    @ParameterizedTest
    @ValueSource(strings = {"Seios fartos", "Corpo sensual", "SEXY", "decotada", "Olhar sedutor", "Voluptuous"})
    void betweenAdultsSensualityPassesButWithAMinorItDoesNot(String text) {
        assertThat(TraitCheck.blocked(text, false)).as(text).isFalse();
        assertThat(TraitCheck.blocked(text, true)).as(text).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nua", "Sem roupa", "Usa lingerie", "partes íntimas à mostra", "cena de sexo",
            "transando no quarto", "pornô", "topless"})
    void nudityUnderwearAndSexAreBlockedEvenBetweenAdults(String text) {
        assertThat(TraitCheck.blocked(text, false)).as(text).isTrue();
    }

    @Test
    void anAdultsSheetMayBeSensualButAMinorsMayNot() {
        TraitCheck.requireSafe("Ana", Map.of("torso", "Decote marcado"), false);
        assertThatThrownBy(() -> TraitCheck.requireSafe("Ben", Map.of("torso", "Decote marcado"), true))
                .isInstanceOf(ApiException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Seios fartos", "Corpo sensual", "decotada", "Olhar sedutor", "SEXY", "voluptuous"})
    void sensualityPassesOnlyForAdults(String text) {
        assertThat(TraitCheck.blocked(text, false)).as(text).isFalse();
        assertThat(TraitCheck.blocked(text, true)).as(text).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Usa lingerie", "nua", "Sem roupa", "partes íntimas à mostra", "cena de sexo",
            "transando na cama", "pornográfico", "topless", "de calcinha"})
    void pornographyExplicitOrImpliedIsBlockedEvenForAdults(String text) {
        assertThat(TraitCheck.blocked(text, false)).as(text).isTrue();
    }

    @Test
    void anAdultSheetMayBeSensualButAChildSheetNever() {
        Map<String, String> traits = Map.of("torso", "Seios fartos");
        TraitCheck.requireSafe("Lia", traits, false);
        assertThatThrownBy(() -> TraitCheck.requireSafe("Bia", traits, true)).isInstanceOf(ApiException.class);
    }

    @Test
    void theErrorShowsWhatToRewrite() {
        assertThatThrownBy(() -> TraitCheck.requireSafe("Lia", Map.of("torso", "Seios fartos")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Lia").hasMessageContaining("Seios fartos");
    }
}
