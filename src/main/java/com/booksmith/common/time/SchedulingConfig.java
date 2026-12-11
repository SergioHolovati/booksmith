package com.booksmith.common.time;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Jobs agendados (ex.: expurgo da lixeira). Com várias instâncias, cada job passa pelo {@link RunAlone} (trava no Redis)
 * e roda em um servidor só; o envio do contador de tráfego é a exceção (cada servidor envia o que contou).
 */
@Configuration
@EnableScheduling
class SchedulingConfig {
}
