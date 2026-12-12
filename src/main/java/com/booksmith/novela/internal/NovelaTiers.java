package com.booksmith.novela.internal;

import com.booksmith.billing.api.Entitlements;
import com.booksmith.billing.api.NovelaLimits;
import com.booksmith.common.error.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

/**
 * O que o plano de cada conta libera na novela ({@link NovelaLimits}). As contas de {@code UNLIMITED_USERS} (a do
 * dono) ficam com o dos planos pagos; sem planos (testes de unidade), também.
 */
@Component
public class NovelaTiers {

    private final NovelaProperties properties;
    private Entitlements entitlements;

    public NovelaTiers(NovelaProperties properties) {
        this.properties = properties;
    }

    @Autowired(required = false)
    void setEntitlements(Entitlements entitlements) {
        this.entitlements = entitlements;
    }

    public NovelaLimits of(UUID ownerId) {
        if (entitlements == null || properties.unlimitedUsers().contains(ownerId)) {
            return NovelaLimits.PRECISE;
        }
        return NovelaLimits.of(entitlements.plan(ownerId));
    }

    /** Recusa as imagens de referência no plano sem elas (402, com o plano atual, para o app mostrar os planos). */
    public void requireImages(UUID ownerId) {
        if (!of(ownerId).images()) {
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "novela_images_plan",
                    "No plano Grátis a novela sai direto do texto, sem imagens de referência. Assine o Escritor ou o "
                            + "Autor para usar rostos, folhas, cenários e quadros.",
                    Map.of("plan", entitlements == null ? "" : entitlements.plan(ownerId).name()));
        }
    }

    /** Recusa a duração acima do que o plano libera. */
    public void requireSeconds(UUID ownerId, Integer seconds) {
        int max = of(ownerId).maxSceneSeconds();
        if (seconds != null && seconds > max) {
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "novela_seconds_plan",
                    "No seu plano as cenas vão até %d segundos. Assine o Escritor ou o Autor para cenas de até 15 s."
                            .formatted(max), Map.of("maxSeconds", max)).withArgs(max);
        }
    }
}
