package com.booksmith.engagement.web;

import com.booksmith.engagement.internal.TipsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * O descadastro da newsletter pelo link do e-mail, sem login. O GET só mostra o botão (leitores de e-mail e antivírus
 * abrem os links sozinhos); o POST descadastra: é o do botão e o do "Cancelar inscrição" do Gmail (RFC 8058).
 */
@RestController
@RequestMapping("/api/v1/newsletter/unsubscribe")
@RequiredArgsConstructor
class NewsletterUnsubscribeController {

    private final TipsService tips;

    @GetMapping(produces = MediaType.TEXT_HTML_VALUE)
    String confirm(@RequestParam String token) {
        UUID parsed = parse(token);
        if (parsed == null) {
            return page("Link inválido", "Este link de descadastro não é válido. Dá para desligar a newsletter no "
                    + "app, em Perfil.", null);
        }
        return page("Não quer mais receber a newsletter?", "Você para de receber as dicas do Booksmith por e-mail. "
                + "Os e-mails da sua conta (senha, segurança) continuam chegando.", parsed);
    }

    @PostMapping(produces = MediaType.TEXT_HTML_VALUE)
    String unsubscribe(@RequestParam String token) {
        UUID parsed = parse(token);
        if (parsed != null) {
            tips.unsubscribe(parsed);
        }
        // A mesma resposta com ou sem token válido: não revela quais tokens existem
        return page("Pronto", "Você não vai mais receber a newsletter do Booksmith. Se mudar de ideia, ligue de novo "
                + "no app, em Perfil.", null);
    }

    private static UUID parse(String token) {
        try {
            return UUID.fromString(token);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Uma página simples (texto fixo; o token é um UUID já conferido). */
    static String page(String title, String text, UUID token) {
        String form = token == null ? "" : "<form method=\"post\" action=\"/api/v1/newsletter/unsubscribe?token="
                + token + "\"><button type=\"submit\" style=\"padding:12px 22px;border:0;border-radius:999px;"
                + "background:#ff7a1a;color:#111;font:bold 16px Arial,sans-serif;cursor:pointer\">"
                + "Não quero mais receber</button></form>";
        return "<!DOCTYPE html><html lang=\"pt-BR\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" "
                + "content=\"width=device-width,initial-scale=1\"><meta name=\"robots\" content=\"noindex\"><title>"
                + title + " | Booksmith</title></head><body style=\"margin:0;background:#0b0b0b;color:#f4e7d4;"
                + "font:17px/1.6 Arial,sans-serif\"><main style=\"max-width:520px;margin:12vh auto;padding:0 20px\">"
                + "<p style=\"font:bold 20px Arial,sans-serif;color:#ff7a1a\">Booksmith</p><h1 style=\"font-size:26px\">"
                + title + "</h1><p>" + text + "</p>" + form + "</main></body></html>";
    }
}
