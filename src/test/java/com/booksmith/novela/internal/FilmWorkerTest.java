package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.stream.RecordId;

import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

class FilmWorkerTest {

    private final FilmQueue queue = mock(FilmQueue.class);
    private final NovelaFilms films = mock(NovelaFilms.class);
    private final FilmWorker worker = new FilmWorker(queue, films);
    private final UUID film = UUID.randomUUID();

    @Test
    void aReadyFilmLeavesTheQueue() {
        FilmQueue.Job job = new FilmQueue.Job(RecordId.of("1-0"), film, 1);
        when(films.render(film, 1)).thenReturn(NovelaFilms.Outcome.READY);

        worker.handle(job);

        verify(queue).done(job);
        verify(queue, never()).add(any(), anyInt());
    }

    @Test
    void aTemporaryFailureGoesBackToTheEndOfTheQueueWithTheNextAttempt() {
        FilmQueue.Job job = new FilmQueue.Job(RecordId.of("1-0"), film, 2);
        when(films.render(film, 2)).thenReturn(NovelaFilms.Outcome.RETRY);

        worker.handle(job);

        verify(queue).add(film, 3);
        verify(queue).done(job);
    }

    @Test
    void aMessageWithoutAFilmIsDroppedWithoutRendering() {
        FilmQueue.Job job = new FilmQueue.Job(RecordId.of("1-0"), null, 1);

        worker.handle(job);

        verifyNoInteractions(films);
        verify(queue).done(job);
    }

    @Test
    void theMessageCarriesTheFilmAndTheAttempt() {
        var record = org.springframework.data.redis.connection.stream.StreamRecords
                .<String, Object, Object>mapBacked(java.util.Map.of("film", film.toString(), "attempt", "2"))
                .withStreamKey(FilmQueue.STREAM).withId(RecordId.of("5-0"));

        FilmQueue.Job job = FilmQueue.job(record);

        org.assertj.core.api.Assertions.assertThat(job.filmId()).isEqualTo(film);
        org.assertj.core.api.Assertions.assertThat(job.attempt()).isEqualTo(2);
        org.assertj.core.api.Assertions.assertThat(job.messageId().getValue()).isEqualTo("5-0");
    }
}
