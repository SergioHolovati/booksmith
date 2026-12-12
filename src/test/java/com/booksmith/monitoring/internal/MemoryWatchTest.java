package com.booksmith.monitoring.internal;

import com.booksmith.common.alerts.SecurityIncident;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MemoryWatchTest {

    private final List<Object> published = new ArrayList<>();
    private final MemoryWatch watch = new MemoryWatch(published::add,
            Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC));

    private static MemoryWatch.Sample sample(int minute, long afterGc) {
        return new MemoryWatch.Sample(Instant.parse("2026-12-12T10:00:00Z").plusSeconds(60L * minute), 900, afterGc, 1000);
    }

    @Test
    void alertaSoDepoisDeDezMinutosSeguidosAcimaDoLimite() {
        for (int i = 0; i < 9; i++) {
            watch.record(sample(i, 900));
        }
        assertThat(published).isEmpty();
        assertThat(watch.report().high()).isFalse();

        watch.record(sample(9, 860));
        assertThat(published).singleElement().isEqualTo(new SecurityIncident(SecurityIncident.Kind.MEMORY_HIGH, "86"));
        assertThat(watch.report().high()).isTrue();
    }

    @Test
    void umaMedicaoAbaixoZeraAContagem() {
        for (int i = 0; i < 9; i++) {
            watch.record(sample(i, 900));
        }
        watch.record(sample(9, 500));
        watch.record(sample(10, 900));
        assertThat(published).isEmpty();
        assertThat(watch.report().high()).isFalse();
    }

    @Test
    void heapBrutoAltoNaoAlertaSeAColetaLibera() {
        for (int i = 0; i < 20; i++) {
            watch.record(sample(i, 300));
        }
        assertThat(published).isEmpty();
        assertThat(watch.report().current().afterGcPercent()).isEqualTo(30);
    }

    @Test
    void guardaSoAUltimaHora() {
        for (int i = 0; i < 90; i++) {
            watch.record(sample(i, 100));
        }
        assertThat(watch.report().series()).hasSize(MemoryWatch.KEEP);
        assertThat(watch.report().series().getFirst().at()).isEqualTo(sample(30, 100).at());
    }

    @Test
    void leOHeapDaPropriaJvm() {
        MemoryWatch.Sample now = MemoryWatch.read(Instant.now());
        assertThat(now.max()).isPositive();
        assertThat(now.used()).isPositive().isLessThanOrEqualTo(now.max());
        assertThat(now.afterGcPercent()).isBetween(0, 100);
    }
}
