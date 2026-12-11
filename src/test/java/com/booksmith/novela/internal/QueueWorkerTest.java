package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class QueueWorkerTest {

    private final RedisQueue queue = mock(RedisQueue.class);
    private final RedisQueue.Message message = new RedisQueue.Message(RecordId.of("1-0"), Map.of("job", "x"));

    @Test
    void theWorkLeavesTheQueueAfterItIsHandled() {
        List<RedisQueue.Message> handled = new ArrayList<>();
        new QueueWorker(queue, 1, handled::add).handle(message);

        assertThat(handled).containsExactly(message);
        verify(queue).done(message);
    }

    @Test
    void aFailureInTheHandlerStillTakesTheWorkOutAndOnlyGoesToTheLog() {
        new QueueWorker(queue, 1, m -> {
            throw new IllegalStateException("quebrou");
        }).handle(message);

        verify(queue).done(message);
    }

    @Test
    void theMessageCarriesIdsAndNumbersAsText() {
        UUID film = UUID.randomUUID();
        var record = StreamRecords.<String, Object, Object>mapBacked(Map.of("film", film.toString(), "attempt", "2"))
                .withStreamKey("novela:films").withId(RecordId.of("5-0"));

        RedisQueue.Message read = RedisQueue.message(record);

        assertThat(read.uuid("film")).isEqualTo(film);
        assertThat(read.number("attempt", 1)).isEqualTo(2);
        assertThat(read.uuid("nada")).isNull();
        assertThat(read.number("nada", 1)).isEqualTo(1);
        assertThat(read.id().getValue()).isEqualTo("5-0");
    }
}
