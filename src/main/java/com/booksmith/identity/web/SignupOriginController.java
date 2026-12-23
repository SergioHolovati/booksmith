package com.booksmith.identity.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.identity.internal.growth.SignupOrigins;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A origem do cadastro (utm do link) mandada pelo app logo depois do primeiro login: é o caminho do cadastro pelo
 * Google, que não passa pelo formulário. Conta antiga é ignorada (responde igual, sem dizer nada).
 */
@RestController
@RequestMapping("/api/v1/me/signup-origin")
@RequiredArgsConstructor
class SignupOriginController {

    private final SignupOrigins origins;
    private final CurrentUser currentUser;

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void record(@RequestBody OriginRequest request) {
        origins.recordAfterLogin(currentUser.id(), request.origin());
    }

    record OriginRequest(@Size(max = 200) String utmSource, @Size(max = 200) String utmCampaign,
                         @Size(max = 200) String utmContent) {
        SignupOrigins.Origin origin() {
            return new SignupOrigins.Origin(utmSource, utmCampaign, utmContent);
        }
    }
}
