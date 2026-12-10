package com.booksmith.novela.internal;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * As filas da novela no Redis (10/12/2026), para nada pesado ficar preso na memória de um servidor: os filmes (um por
 * vez por servidor; a montagem é longa e usa muito disco) e as imagens (rostos, folhas, cenários e quadros; dois por
 * vez por servidor, o mesmo que o gerador de imagens aceita ao mesmo tempo).
 */
@Configuration
class NovelaQueues {

    static final String FILMS = "films";
    static final String IMAGES = "images";

    @Bean
    @Qualifier(FILMS)
    RedisQueue filmQueue(StringRedisTemplate redis) {
        return new RedisQueue(redis, "novela:films", "montadores", Duration.ofMinutes(15));
    }

    @Bean
    @Qualifier(IMAGES)
    RedisQueue imageQueue(StringRedisTemplate redis) {
        // A geração tem até 2 minutos; sem resposta em 10, o servidor caiu no meio
        return new RedisQueue(redis, "novela:images", "geradores", Duration.ofMinutes(10));
    }

    @Bean
    QueueWorker filmWorker(@Qualifier(FILMS) RedisQueue filmQueue, NovelaFilms films) {
        return new QueueWorker(filmQueue, 1, films::handle);
    }

    @Bean
    QueueWorker imageWorker(@Qualifier(IMAGES) RedisQueue imageQueue, NovelaJobs jobs) {
        return new QueueWorker(imageQueue, NovelaJobs.WORKERS, jobs::handle);
    }
}
