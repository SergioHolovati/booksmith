package com.booksmith.universe.internal;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.StringNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FormFieldsMetersTest {

    private static final FormFields.Invalid INVALID = (key, reason) -> ApiException.unprocessable("invalid", reason);

    @ParameterizedTest
    @CsvSource({"'1,78', 1.78m", "1.78m, 1.78m", "'1.8 m', 1.80m", "2, 2.00m", "'0,45 metros', 0.45m", "'1,7M', 1.70m"})
    void acceptsWhatPeopleTypeAndStoresOneFormat(String typed, String stored) {
        assertThat(FormFields.meters("height", StringNode.valueOf(typed), INVALID)).isEqualTo(stored);
    }

    @ParameterizedTest
    @ValueSource(strings = {"alta", "178", "12", "0,1", "1,789", "1.78 cm", ""})
    void rejectsAnythingThatIsNotMeters(String typed) {
        assertThatThrownBy(() -> FormFields.meters("height", StringNode.valueOf(typed), INVALID))
                .isInstanceOf(ApiException.class);
    }
}
