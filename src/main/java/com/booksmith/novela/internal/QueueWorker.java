package com.booksmith.novela.internal;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Os trabalhadores de uma {@link RedisQueue}: {@code threads} trabalhos por vez neste servidor, em threads próprias
 * (gerar imagem ou montar filme leva minutos e não segura nenhuma requisição). O trabalho sempre sai da fila depois de
 * tratado; quem quer tentar de novo põe uma mensagem nova ({@link NovelaFilms}). Fila vazia: olha de novo em
 * {@link #IDLE}. Redis fora do ar: espera {@link #DOWN} e tenta de novo, sem derrubar nada.
 */
@Slf4j
class QueueWorker implements SmartLifecycle {

    static final Duration IDLE = Duration.ofSeconds(2);
    static final Duration DOWN = Duration.ofSeconds(30);

    private final RedisQueue queue;
    private final int threads;
    private final Consumer<RedisQueue.Message> handler;
    private final List<Thread> running = new ArrayList<>();
    private volatile boolean on;

    QueueWorker(RedisQueue queue, int threads, Consumer<RedisQueue.Message> handler) {
        this.queue = queue;
        this.threads = threads;
        this.handler = handler;
    }

    @Override
    public void start() {
        on = true;
        for (int i = 0; i < threads; i++) {
            running.add(Thread.ofVirtual().name(queue.name() + "-" + i).start(this::loop));
        }
    }

    /**
     * Para de pegar trabalho novo. O que está no meio não é interrompido: se a API desligar antes de terminar, a
     * mensagem fica sem confirmação e volta para a fila (interromper confirmaria um trabalho pela metade).
     */
    @Override
    public void stop() {
        on = false;
        running.clear();
    }

    @Override
    public boolean isRunning() {
        return on;
    }

    private void loop() {
        boolean warned = false;
        while (on) {
            try {
                Optional<RedisQueue.Message> message = queue.next();
                warned = false;
                if (message.isEmpty()) {
                    Thread.sleep(IDLE);
                    continue;
                }
                handle(message.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                if (!warned) {
                    log.warn("Fila {} sem resposta (o Redis caiu?): {}", queue.name(), e.getMessage());
                    warned = true;
                }
                if (!pause()) {
                    return;
                }
            }
        }
    }

    /** Trata e tira da fila; erro de quem trata fica no log (a mensagem não volta sozinha). */
    void handle(RedisQueue.Message message) {
        try {
            handler.accept(message);
        } catch (RuntimeException e) {
            log.error("Fila {}: o trabalho {} falhou", queue.name(), message.id(), e);
        } finally {
            queue.done(message);
        }
    }

    private static boolean pause() {
        try {
            Thread.sleep(DOWN);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
