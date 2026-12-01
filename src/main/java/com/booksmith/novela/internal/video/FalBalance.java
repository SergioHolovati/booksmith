package com.booksmith.novela.internal.video;

import com.booksmith.common.costs.BalanceSource;
import org.springframework.stereotype.Component;

/**
 * O saldo da conta da fal.ai do Booksmith (vídeo das contas da casa). Precisa da chave de leitura
 * ({@code FAL_BILLING_KEY}); a chave de gerar vídeo não lê o saldo. O cliente já guarda a resposta por dois minutos.
 */
@Component
class FalBalance implements BalanceSource {

    static final String CONSOLE = "https://fal.ai/dashboard/billing";

    private final VideoModel video;
    private final VideoProperties properties;

    FalBalance(VideoModel video, VideoProperties properties) {
        this.video = video;
        this.properties = properties;
    }

    @Override
    public Balance balance() {
        if ("off".equals(properties.effectiveProvider()) || "fake".equals(properties.effectiveProvider())) {
            return new Balance("fal.ai (vídeo)", null, "USD", "Vídeo com IA desligado neste servidor.", CONSOLE);
        }
        if (!properties.checksBalance()) {
            return new Balance("fal.ai (vídeo)", null, "USD",
                    "Falta a chave de leitura (FAL_BILLING_KEY) no servidor para ver o saldo aqui.", CONSOLE);
        }
        Double balance = video.balance(null);
        return balance == null
                ? new Balance("fal.ai (vídeo)", null, "USD", "Não deu para consultar a fal.ai agora.", CONSOLE)
                : new Balance("fal.ai (vídeo)", balance, "USD", null, CONSOLE);
    }
}
