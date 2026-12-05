package com.booksmith.billing.internal;

import com.booksmith.identity.api.UserDirectory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Pix de teste (ambiente local): nada é cobrado; o webhook de teste, com o token local, confirma o pagamento. */
class FakePix implements PixGateway {

    private final Clock clock;

    FakePix(Clock clock) {
        this.clock = clock;
    }

    @Override
    public String name() {
        return "fake";
    }

    @Override
    public Charge create(UUID userId, UserDirectory.Payer payer, long cents, UUID topupId) {
        return new Charge("fake_" + topupId, "00020126BOOKSMITH-PIX-DE-TESTE-" + cents, null,
                Instant.now(clock).plus(Duration.ofDays(1)));
    }
}
