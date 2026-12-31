package com.booksmith.common.costs;

import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * O livro-caixa dos fornecedores: cada uso pago (tokens do Claude, créditos do FLUX, segundos de vídeo da fal.ai) é
 * lançado na hora, com o valor em dólar. É o que o backoffice soma na aba Custos. Nunca derruba o pedido do autor:
 * se a gravação falhar, fica só no log.
 */
@Slf4j
@Component
public class CostLedger {

    private final JdbcClient jdbc;

    public CostLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @param provider     anthropic, bfl ou fal
     * @param item         o modelo
     * @param kind         o uso (script, sheet, video…), ou null
     * @param userId       quem gerou, ou null (tarefa do sistema)
     * @param quantity     tokens, créditos ou segundos
     * @param unit         tokens, credits ou seconds
     * @param usd          o custo
     * @param paidByAuthor saiu da conta do próprio autor (não é custo do Booksmith)
     */
    /** Quanto a conta gastou de fornecedores (custo nosso, sem o que saiu da chave dela) desde {@code since}. */
    public double spentBy(UUID userId, java.time.Instant since) {
        if (userId == null || since == null) {
            return 0;
        }
        try {
            BigDecimal usd = jdbc.sql("""
                            select coalesce(sum(usd), 0) from ops.cost_events
                            where user_id = :user and not paid_by_author and created_at >= :since""")
                    .param("user", userId).param("since", java.sql.Timestamp.from(since)).query(BigDecimal.class).single();
            return usd.doubleValue();
        } catch (RuntimeException e) {
            log.warn("Gasto da conta não lido: {}", e.getMessage());
            return 0;
        }
    }

    public void record(String provider, String item, String kind, UUID userId, double quantity, String unit,
                       double usd, boolean paidByAuthor) {
        try {
            jdbc.sql("""
                            insert into ops.cost_events (provider, item, kind, user_id, quantity, unit, usd, paid_by_author)
                            values (:provider, :item, :kind, :user, :quantity, :unit, :usd, :paid)
                            """)
                    .param("provider", provider).param("item", item == null ? "?" : item).param("kind", kind)
                    .param("user", userId)
                    .param("quantity", BigDecimal.valueOf(quantity).setScale(4, RoundingMode.HALF_UP))
                    .param("unit", unit)
                    .param("usd", BigDecimal.valueOf(usd).setScale(6, RoundingMode.HALF_UP))
                    .param("paid", paidByAuthor)
                    .update();
        } catch (RuntimeException e) {
            log.warn("Custo não lançado ({} {} US$ {}): {}", provider, item, usd, e.getMessage());
        }
    }
}
