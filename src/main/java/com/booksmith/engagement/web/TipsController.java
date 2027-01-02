package com.booksmith.engagement.web;

import com.booksmith.common.i18n.AppLocale;
import com.booksmith.engagement.internal.TipsService;
import com.booksmith.identity.api.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** As dicas do popup ("Você sabia que...") e as escolhas da conta: dicas ligadas e newsletter. */
@RestController
@RequestMapping("/api/v1/me/tips")
@RequiredArgsConstructor
class TipsController {

    private final TipsService tips;
    private final CurrentUser currentUser;

    /** @param tips as dicas, as do plano da pessoa primeiro */
    record TipsView(boolean enabled, boolean newsletter, List<TipsService.TipView> tips) {
    }

    /**
     * @param enabled    dicas ao abrir o app (null = não muda)
     * @param newsletter newsletter por e-mail (null = não muda)
     * @param source     onde a pessoa aceitou: popup ou profile
     */
    record ChoicesRequest(Boolean enabled, Boolean newsletter, String source) {
    }

    @GetMapping
    TipsView tips() {
        UUID user = currentUser.id();
        var choices = tips.choices(user);
        return new TipsView(choices.tips(), choices.newsletter(),
                tips.tips(user, AppLocale.current()));
    }

    @PutMapping
    TipsView save(@RequestBody ChoicesRequest request) {
        UUID user = currentUser.id();
        if (request.enabled() != null) {
            tips.setTips(user, request.enabled());
        }
        if (request.newsletter() != null) {
            tips.setNewsletter(user, request.newsletter(), request.source());
        }
        return tips();
    }
}
