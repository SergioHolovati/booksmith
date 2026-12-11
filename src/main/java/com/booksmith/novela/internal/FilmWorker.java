package com.booksmith.novela.internal;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * O trabalhador da fila dos filmes: um filme por vez neste servidor, numa thread própria (a montagem leva minutos e
 * não segura nenhuma requisição). Fila vazia: olha de novo em {@link #IDLE}. Redis fora do ar: espera {@link #DOWN} e
 * tenta de novo, sem derrubar nada.
 */
@Slf4j
@Component
class FilmWorker implements SmartLifecycle {

    static final Duration IDLE = Duration.ofSeconds(2);
    static final Duration DOWN = Duration.ofSeconds(30);

    private final FilmQueue queue;
    private final NovelaFilms films;
    private volatile boolean running;
    private Thread thread;

    FilmWorker(FilmQueue queue, NovelaFilms films) {
        this.queue = queue;
        this.films = films;
    }

    @Override
    public void start() {
        running = true;
        thread = Thread.ofVirtual().name("film-worker").start(this::loop);
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void loop() {
        boolean warned = false;
        while (running) {
            try {
                Optional<FilmQueue.Job> job = queue.next();
                warned = false;
                if (job.isEmpty()) {
                    Thread.sleep(IDLE);
                    continue;
                }
                handle(job.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                if (!warned) {
                    log.warn("Fila dos filmes sem resposta (o Redis caiu?): {}", e.getMessage());
                    warned = true;
                }
                if (!pause(DOWN)) {
                    return;
                }
            }
        }
    }

    /** Monta; se falhou e ainda dá para tentar, volta para o fim da fila com a próxima tentativa. */
    void handle(FilmQueue.Job job) {
        if (job.filmId() != null) {
            NovelaFilms.Outcome outcome = films.render(job.filmId(), job.attempt());
            if (outcome == NovelaFilms.Outcome.RETRY) {
                queue.add(job.filmId(), job.attempt() + 1);
            }
        }
        queue.done(job);
    }

    private boolean pause(Duration duration) {
        try {
            Thread.sleep(duration);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
