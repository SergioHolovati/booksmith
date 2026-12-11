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

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Uma fila de trabalhos no Redis Streams (10/12/2026): a mensagem leva só ids e números (o resto fica no banco). Quem
 * pega confirma quando termina ({@link #done}). Se o servidor cai no meio, a mensagem fica sem confirmação e outro
 * trabalhador (ou o mesmo, ao voltar) pega de novo depois de {@code abandoned}. Trocar o Redis por outra fila mexe só
 * aqui. As filas estão em {@link NovelaQueues}.
 */
@Slf4j
class RedisQueue {

    /** Um trabalho da fila: o id da mensagem (para confirmar) e os campos. */
    record Message(RecordId id, Map<String, String> fields) {

        UUID uuid(String field) {
            try {
                return UUID.fromString(fields.getOrDefault(field, ""));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        int number(String field, int otherwise) {
            try {
                return Integer.parseInt(fields.getOrDefault(field, ""));
            } catch (NumberFormatException e) {
                return otherwise;
            }
        }
    }

    private final StringRedisTemplate redis;
    private final String stream;
    private final String group;
    private final Duration abandoned;
    /** O nome deste servidor no grupo (muda a cada vez que a API sobe: o que ficou com o antigo é retomado). */
    private final String consumer = "api-" + UUID.randomUUID();
    private volatile boolean groupReady;

    RedisQueue(StringRedisTemplate redis, String stream, String group, Duration abandoned) {
        this.redis = redis;
        this.stream = stream;
        this.group = group;
        this.abandoned = abandoned;
    }

    String name() {
        return stream;
    }

    void add(Map<String, String> fields) {
        redis.opsForStream().add(stream, fields);
    }

    /** O próximo trabalho: primeiro um abandonado por um servidor que caiu, senão um novo. Vazio = fila parada. */
    Optional<Message> next() {
        requireGroup();
        List<MapRecord<String, Object, Object>> records = abandoned();
        if (records.isEmpty()) {
            records = redis.opsForStream().read(Consumer.from(group, consumer), StreamReadOptions.empty().count(1),
                    StreamOffset.create(stream, ReadOffset.lastConsumed()));
        }
        if (records == null || records.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(message(records.getFirst()));
    }

    /** Terminou (deu certo ou não adianta repetir): sai da fila. */
    void done(Message message) {
        redis.opsForStream().acknowledge(stream, group, message.id());
        redis.opsForStream().delete(stream, message.id());
    }

    private List<MapRecord<String, Object, Object>> abandoned() {
        for (PendingMessage pending : redis.opsForStream().pending(stream, group, Range.unbounded(), 10)) {
            if (pending.getElapsedTimeSinceLastDelivery().compareTo(abandoned) >= 0) {
                List<MapRecord<String, Object, Object>> claimed = redis.opsForStream()
                        .claim(stream, group, consumer, abandoned, pending.getId());
                if (!claimed.isEmpty()) {
                    log.warn("Fila {}: {} retomado de {} (sem resposta havia {})", stream, pending.getIdAsString(),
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
            redis.opsForStream().createGroup(stream, ReadOffset.from("0-0"), group);
        } catch (DataAccessException e) {
            if (!String.valueOf(e.getMostSpecificCause().getMessage()).contains("BUSYGROUP")) {
                throw e;
            }
        }
        groupReady = true;
    }

    static Message message(MapRecord<String, Object, Object> record) {
        Map<String, String> fields = new LinkedHashMap<>();
        record.getValue().forEach((key, value) -> fields.put(String.valueOf(key), String.valueOf(value)));
        return new Message(record.getId(), fields);
    }
}
