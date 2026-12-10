package com.booksmith.assist.internal.illustration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** O pedido de ilustração chega do app sem {@code strict}: o rigor máximo é decisão do servidor (novela infantil). */
class IllustrationRequestJsonTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void pedidoDoAppSemStrictÉLido() {
        var request = json.readValue("""
                {"kind": "portrait", "framing": "half", "color": true, "setAsPortrait": true}""",
                IllustrationService.Request.class);

        assertThat(request.kind()).isEqualTo("portrait");
        assertThat(request.strict()).isFalse();
        assertThat(request.strictly().strict()).isTrue();
    }

    @Test
    void oAppNãoDecideORigor() {
        var request = json.readValue("""
                {"kind": "scene", "strict": true}""", IllustrationService.Request.class);

        assertThat(request.strict()).isFalse();
    }
}
