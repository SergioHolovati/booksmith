package com.booksmith.billing.web;

import com.booksmith.billing.internal.WalletService;
import com.booksmith.billing.internal.WalletTopups;
import com.booksmith.identity.api.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** "Saldo": quanto há, o extrato, os preços e a recarga por Pix. */
@RestController
@RequestMapping("/api/v1/me/wallet")
@RequiredArgsConstructor
class WalletController {

    private final WalletService wallet;
    private final WalletTopups topups;
    private final CurrentUser currentUser;

    /**
     * @param enabled          o saldo está ligado
     * @param topupOpen        dá para recarregar (Pix configurado)
     * @param videoCentsPerSecond preço do segundo de vídeo por gerador
     */
    record WalletView(boolean enabled, boolean topupOpen, long balanceCents, List<WalletService.Pack> packs,
                      Map<String, Long> videoCentsPerSecond, List<WalletTopups.Topup> pending,
                      List<WalletService.Entry> entries) {
    }

    record TopupRequest(Long cents) {
    }

    @GetMapping
    WalletView get() {
        UUID userId = currentUser.id();
        return new WalletView(wallet.enabled(), topups.available(), wallet.balance(userId), wallet.packs(),
                wallet.prices(), topups.pending(userId), wallet.entries(userId, 50));
    }

    @PostMapping("/topups")
    @ResponseStatus(HttpStatus.CREATED)
    WalletTopups.Topup topup(@RequestBody TopupRequest request) {
        return topups.create(currentUser.id(), request == null || request.cents() == null ? 0 : request.cents());
    }

    @GetMapping("/topups/{id}")
    WalletTopups.Topup topup(@PathVariable UUID id) {
        return topups.get(currentUser.id(), id);
    }
}
