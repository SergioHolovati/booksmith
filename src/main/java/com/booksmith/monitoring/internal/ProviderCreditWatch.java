package com.booksmith.monitoring.internal;

import com.booksmith.common.alerts.SecurityIncident;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A última recusa por falta de crédito de cada fornecedor pago (imagens, vídeo), guardada no Redis por
 * {@link #KEEP}: o backoffice mostra o aviso em Monitoramento até um dia depois da última recusa. O e-mail à equipe
 * sai pelo alerta de segurança. Sem Redis, só o aviso some; a API segue normal.
 */
@Slf4j
@Component
public class ProviderCreditWatch {

    static final Duration KEEP = Duration.ofHours(24);
    /** Os fornecedores pagos com chave do Booksmith: ilustrações (Black Forest Labs) e vídeo da novela (fal.ai). */
    static final List<String> PROVIDERS = List.of("flux", "fal");

    private final StringRedisTemplate redis;
    private final Clock clock;

    ProviderCreditWatch(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    /** O fornecedor e a última recusa. */
    public record ProviderAlert(String provider, Instant lastRefusal) {
    }

    @EventListener
    public void on(SecurityIncident incident) {
        if (incident.kind() != SecurityIncident.Kind.PROVIDER_NO_CREDIT || !PROVIDERS.contains(incident.detail())) {
            return;
        }
        try {
            redis.opsForValue().set(key(incident.detail()), clock.instant().toString(), KEEP);
        } catch (RuntimeException e) {
            log.warn("Não deu para guardar o aviso de crédito do fornecedor {}: {}", incident.detail(), e.getMessage());
        }
    }

    /** Os fornecedores que recusaram por falta de crédito nas últimas 24 horas. */
    public List<ProviderAlert> recent() {
        List<ProviderAlert> alerts = new ArrayList<>();
        try {
            for (String provider : PROVIDERS) {
                String value = redis.opsForValue().get(key(provider));
                if (value != null) {
                    alerts.add(new ProviderAlert(provider, Instant.parse(value)));
                }
            }
        } catch (RuntimeException e) {
            log.warn("Não deu para ler os avisos de crédito dos fornecedores: {}", e.getMessage());
        }
        return alerts;
    }

    private static String key(String provider) {
        return "monitoring:provider-no-credit:" + provider;
    }
}
