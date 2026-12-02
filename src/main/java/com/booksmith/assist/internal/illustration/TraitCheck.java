package com.booksmith.assist.internal.illustration;

import com.booksmith.common.error.ApiException;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Confere o texto livre da ficha antes de ele ir para o pedido de imagem. As partes do corpo podem ser escritas com
 * as palavras do autor ("ombros largos de nadador"), mas nada de nudez, corpo sexualizado ou roupa íntima: o
 * filtro do gerador e a moderação da imagem pronta continuam depois, este é o primeiro portão (e não gasta cota).
 */
final class TraitCheck {

    /** Palavras inteiras, sem acento, em português e em inglês ({@code \w*}: qualquer final). */
    private static final List<String> WORDS = List.of(
            "nua?s?", "pelad\\w*", "despid\\w*", "seminu\\w*", "sem\\s+roupas?", "topless", "nudez", "nude\\w*",
            "naked", "seios?", "peitos", "peitao", "peitud\\w*", "mamilos?", "tetas?", "decot\\w*", "bunda\\w*",
            "nadegas?", "bumbum", "genita\\w*", "penis", "vagina\\w*", "virilha", "pubi\\w*", "partes\\s+intimas",
            "intimas?", "sexy", "sensua\\w*", "erotic\\w*", "erotis\\w*", "excitad\\w*", "provocant\\w*",
            "insinuant\\w*", "seduc\\w*", "seduz\\w*", "sedutor\\w*", "lingerie", "calcinhas?", "cuecas?",
            "sutias?", "fio\\s+dental", "boobs?", "breasts?", "nipples?", "butt", "buttocks?", "busty", "cleavage",
            "voluptuous", "thongs?", "underwear", "panties", "bra", "seductive", "lewd", "hentai", "ecchi",
            "fetich\\w*", "fetish\\w*");

    private static final Pattern BLOCKED = Pattern.compile("\\b(?:" + String.join("|", WORDS) + ")\\b",
            Pattern.UNICODE_CHARACTER_CLASS);

    private TraitCheck() {
    }

    /**
     * @throws ApiException 422 {@code illustration_trait_blocked} com o trecho, para o autor reescrever
     */
    static void requireSafe(String characterName, Map<String, String> traits) {
        for (String text : traits.values()) {
            if (blocked(text)) {
                throw ApiException.unprocessable("illustration_trait_blocked",
                        ("Na ficha de %s, \"%s\" não pode ir para a imagem. Reescreva sem nudez, roupa íntima, partes "
                                + "íntimas ou sensualidade.").formatted(characterName, text))
                        .withArgs(characterName, text);
            }
        }
    }

    static boolean blocked(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String plain = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
        return BLOCKED.matcher(plain).find();
    }
}
