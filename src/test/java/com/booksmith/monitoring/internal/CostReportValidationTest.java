package com.booksmith.monitoring.internal;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CostReportValidationTest {

    @Test
    void aFixedCostNeedsANameAValueAndBrlOrUsd() {
        assertThat(CostReport.name("  Servidor (Hostinger)  ")).isEqualTo("Servidor (Hostinger)");
        assertThat(CostReport.amount(new BigDecimal("89.9"))).isEqualByComparingTo("89.90");
        assertThat(CostReport.currency("USD")).isEqualTo("USD");
        assertThatThrownBy(() -> CostReport.name(" ")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> CostReport.name("x".repeat(81))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> CostReport.amount(new BigDecimal("-1"))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> CostReport.amount(null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> CostReport.currency("EUR")).isInstanceOf(ApiException.class);
    }
}
