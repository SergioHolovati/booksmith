package com.booksmith.conduct.internal;

import com.booksmith.common.conduct.ConductSignal;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Recebe os sinais dos outros módulos quando a transação deles termina, gravada ou desfeita: uma tentativa recusada
 * (plágio bloqueado ao publicar) desfaz a transação e mesmo assim precisa chegar. Como a equipe confirma cada
 * sugestão, um sinal de algo que não chegou a ser gravado só aparece na fila e é descartado.
 */
@Component
class ConductSignals {

    private final StrikeService strikes;

    ConductSignals(StrikeService strikes) {
        this.strikes = strikes;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    void on(ConductSignal signal) {
        strikes.suggest(signal);
    }
}
