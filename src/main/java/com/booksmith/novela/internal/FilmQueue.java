package com.booksmith.novela.internal;

import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * A fila dos filmes (10/12/2026), no Redis Streams: a mensagem é só o id do filme e a tentativa; as cenas ficam no
 * banco. Cada servidor da API tem um trabalhador ({@link FilmWorker}) que pega um filme por vez e confirma quando
 * termina. Se o servidor cai no meio, a mensagem fica sem confirmação e outro trabalhador (ou o mesmo, ao voltar)
 * pega de novo depois de {@link #ABANDONED}.
 */
@Slf4j
@Component
class FilmQueue {

    static final String STREAM = "novela:films";
    static final String GROUP = "montadores";
    /** Entregue há mais que isto sem confirmação: o servidor caiu no meio da montagem. */
    static final Duration ABANDONED = Duration.ofMinutes(15);
    private static final String FILM = "film";
    private static final String ATTEMPT = "attempt";

    /** Um filme da fila: o id da mensagem (para confirmar), o filme e a tentativa (1, 2, 3). */
    record Job(RecordId messageId, UUID filmId, int attempt) {
    }

    private final StringRedisTemplate redis;
    /** O nome deste trabalhador no grupo (muda a cada vez que a API sobe: o que ficou com o antigo é retomado). */
    private final String consumer = "api-" + UUID.randomUUID();
    private volatile boolean groupReady;

    FilmQueue(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Põe o filme na fila. */
    void add(UUID filmId, int attempt) {
        redis.opsForStream().add(STREAM, Map.of(FILM, filmId.toString(), ATTEMPT, Integer.toString(attempt)));
    }

    /** O próximo filme: primeiro um abandonado por um servidor que caiu, senão um novo. Vazio = fila parada. */
    Optional<Job> next() {
        requireGroup();
        List<MapRecord<String, Object, Object>> records = abandoned();
        if (records.isEmpty()) {
            records = redis.opsForStream().read(Consumer.from(GROUP, consumer), StreamReadOptions.empty().count(1),
                    StreamOffset.create(STREAM, ReadOffset.lastConsumed()));
        }
        if (records == null || records.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(job(records.getFirst()));
    }

    /** Terminou (pronto ou falha que não adianta repetir): sai da fila. */
    void done(Job job) {
        redis.opsForStream().acknowledge(STREAM, GROUP, job.messageId());
        redis.opsForStream().delete(STREAM, job.messageId());
    }

    private List<MapRecord<String, Object, Object>> abandoned() {
        for (PendingMessage pending : redis.opsForStream().pending(STREAM, GROUP, Range.unbounded(), 10)) {
            if (pending.getElapsedTimeSinceLastDelivery().compareTo(ABANDONED) >= 0) {
                List<MapRecord<String, Object, Object>> claimed = redis.opsForStream()
                        .claim(STREAM, GROUP, consumer, ABANDONED, pending.getId());
                if (!claimed.isEmpty()) {
                    log.warn("Filme retomado da fila: {} estava com {} desde {}", pending.getIdAsString(),
                            pending.getConsumerName(), pending.getElapsedTimeSinceLastDelivery());
                    return claimed;
                }
            }
        }
        return List.of();
    }

    /** O grupo nasce junto com a fila (o Redis responde BUSYGROUP se ele já existe). */
    private void requireGroup() {
        if (groupReady) {
            return;
        }
        try {
            redis.opsForStream().createGroup(STREAM, ReadOffset.from("0-0"), GROUP);
        } catch (DataAccessException e) {
            if (!String.valueOf(e.getMostSpecificCause().getMessage()).contains("BUSYGROUP")) {
                throw e;
            }
        }
        groupReady = true;
    }

    static Job job(MapRecord<String, Object, Object> record) {
        Map<Object, Object> value = record.getValue();
        int attempt;
        try {
            attempt = Integer.parseInt(String.valueOf(value.get(ATTEMPT)));
        } catch (NumberFormatException e) {
            attempt = 1;
        }
        UUID film;
        try {
            film = UUID.fromString(String.valueOf(value.get(FILM)));
        } catch (IllegalArgumentException e) {
            film = null;
        }
        return new Job(record.getId(), film, attempt);
    }
}
