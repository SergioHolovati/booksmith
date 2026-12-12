package com.booksmith.monitoring.internal;

import com.booksmith.common.alerts.SecurityIncident;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Memória da API, medida a cada minuto, para achar vazamento: o que conta é a memória que <b>sobra depois da coleta
 * de lixo</b> (o heap bruto sobe e desce o tempo todo, é normal). Acima de {@link #ALERT_PERCENT}% por
 * {@link #ALERT_SAMPLES} medições seguidas (10 minutos), publica {@link SecurityIncident.Kind#MEMORY_HIGH}: e-mail à
 * equipe (um por hora) e aviso no Monitoramento do backoffice. Cada servidor mede a si mesmo.
 */
@Slf4j
@Component
public class MemoryWatch {

    static final int ALERT_PERCENT = 85;
    static final int ALERT_SAMPLES = 10;
    /** Uma hora de medições, para o gráfico do backoffice. */
    static final int KEEP = 60;

    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Deque<Sample> samples = new ArrayDeque<>();

    MemoryWatch(ApplicationEventPublisher events, Clock clock) {
        this.events = events;
        this.clock = clock;
    }

    /**
     * Uma medição, em MB.
     *
     * @param used    heap em uso agora
     * @param afterGc heap que sobrou depois da última coleta de lixo
     * @param max     o teto do heap (-Xmx)
     */
    public record Sample(Instant at, long used, long afterGc, long max) {

        public int afterGcPercent() {
            return max <= 0 ? 0 : (int) Math.round(afterGc * 100.0 / max);
        }
    }

    /** O que o backoffice mostra: a última medição, a última hora e se o alerta está ligado. */
    public record Report(Sample current, List<Sample> series, boolean high, int alertPercent) {
    }

    @Scheduled(fixedDelayString = "${booksmith.monitoring.memory-check:PT1M}", initialDelayString = "PT1M")
    public void sample() {
        record(read(clock.instant()));
    }

    /** Guarda a medição e publica o alerta enquanto a memória ficar alta. */
    synchronized void record(Sample sample) {
        samples.addLast(sample);
        while (samples.size() > KEEP) {
            samples.removeFirst();
        }
        if (high()) {
            log.warn("Memória da API alta: {}% do heap ocupado depois da coleta de lixo ({} de {} MB) há {} minutos",
                    sample.afterGcPercent(), sample.afterGc(), sample.max(), ALERT_SAMPLES);
            events.publishEvent(new SecurityIncident(SecurityIncident.Kind.MEMORY_HIGH,
                    String.valueOf(sample.afterGcPercent())));
        }
    }

    public synchronized Report report() {
        List<Sample> series = new ArrayList<>(samples);
        Sample current = series.isEmpty() ? read(clock.instant()) : series.getLast();
        return new Report(current, series, high(), ALERT_PERCENT);
    }

    /** As últimas {@link #ALERT_SAMPLES} medições, todas acima do limite. */
    private boolean high() {
        if (samples.size() < ALERT_SAMPLES) {
            return false;
        }
        return samples.stream().skip(samples.size() - (long) ALERT_SAMPLES)
                .allMatch(s -> s.afterGcPercent() >= ALERT_PERCENT);
    }

    /** Lê o heap da JVM: a soma, em cada área do heap, do que sobrou depois da última coleta. */
    static Sample read(Instant at) {
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        long afterGc = 0;
        boolean any = false;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            MemoryUsage collected = pool.getType() == MemoryType.HEAP ? pool.getCollectionUsage() : null;
            if (collected != null) {
                afterGc += collected.getUsed();
                any = true;
            }
        }
        long max = heap.getMax() > 0 ? heap.getMax() : heap.getCommitted();
        return new Sample(at, mb(heap.getUsed()), mb(any ? afterGc : heap.getUsed()), mb(max));
    }

    private static long mb(long bytes) {
        return bytes / (1024 * 1024);
    }
}
