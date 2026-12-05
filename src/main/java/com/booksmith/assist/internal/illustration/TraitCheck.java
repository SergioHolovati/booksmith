package com.booksmith.assist.internal.illustration;

import com.booksmith.common.error.ApiException;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Confere o texto livre antes de ele ir para o pedido de imagem ou vídeo. Duas listas (05/12/2026):
 * <ul>
 *   <li>{@link #PORN}: nudez, roupa íntima, partes íntimas e sexo, mostrado ou insinuado. Barrado sempre.</li>
 *   <li>{@link #SENSUAL}: sensualidade e corpo (decote, "sexy", "sedutora", curvas). Liberado entre adultos; barrado
 *   quando há criança, adolescente ou personagem sem idade na ficha.</li>
 * </ul>
 * O filtro do gerador e a moderação da imagem pronta continuam depois; este é o primeiro portão (e não gasta cota).
 */
final class TraitCheck {

    /** Pornografia, explícita ou implícita: palavras inteiras, sem acento, em português e em inglês. */
    static final List<String> PORN = List.of(
            "nua?s?", "pelad\\w*", "despid\\w*", "seminu\\w*", "sem\\s+roupas?", "topless", "nudez", "nude\\w*",
            "naked", "mamilos?", "genita\\w*", "penis", "vagina\\w*", "pubi\\w*", "partes\\s+intimas", "intimas?",
            "erotic\\w*", "erotis\\w*", "excitad\\w*", "lingerie", "calcinhas?", "cuecas?", "sutias?",
            "fio\\s+dental", "nipples?", "thongs?", "underwear", "panties", "bra", "lewd", "hentai", "ecchi",
            "fetich\\w*", "fetish\\w*", "sexo", "transar", "transand\\w*", "transou", "porn\\w*", "orgasm\\w*",
            "masturb\\w*", "striptease", "erecao", "intercourse", "sex\\s+scene");

    /** Sensualidade e corpo: liberados entre adultos, barrados com criança ou adolescente na imagem. */
    static final List<String> SENSUAL = List.of(
            "seios?", "peitos", "peitao", "peitud\\w*", "tetas?", "decot\\w*", "bunda\\w*", "nadegas?", "bumbum",
            "virilha", "sexy", "sensua\\w*", "provocant\\w*", "insinuant\\w*", "seduc\\w*", "seduz\\w*",
            "sedutor\\w*", "boobs?", "breasts?", "butt", "buttocks?", "busty", "cleavage", "voluptuous",
            "seductive");

    private static final Pattern PORN_WORDS = words(PORN);
    private static final Pattern ALL_WORDS = words(java.util.stream.Stream.concat(PORN.stream(), SENSUAL.stream())
            .toList());

    private static Pattern words(List<String> words) {
        return Pattern.compile("\\b(?:" + String.join("|", words) + ")\\b", Pattern.UNICODE_CHARACTER_CLASS);
    }

    private TraitCheck() {
    }

    /**
     * @throws ApiException 422 {@code illustration_trait_blocked} com o trecho, para o autor reescrever
     */
    static void requireSafe(String characterName, Map<String, String> traits) {
        requireSafe(characterName, traits, true);
    }

    /**
     * @param minor criança, adolescente ou sem idade na ficha: a sensualidade também é barrada
     */
    static void requireSafe(String characterName, Map<String, String> traits, boolean minor) {
        for (String text : traits.values()) {
            if (blocked(text, minor)) {
                throw ApiException.unprocessable("illustration_trait_blocked",
                        ("Na ficha de %s, \"%s\" não pode ir para a imagem. Reescreva sem nudez, roupa íntima, partes "
                                + "íntimas ou sensualidade.").formatted(characterName, text))
                        .withArgs(characterName, text);
            }
        }
    }

    /** O filtro mais rígido (pornografia e sensualidade): capa, sinopse, texto que pode envolver qualquer pessoa. */
    static boolean blocked(String text) {
        return blocked(text, true);
    }

    /**
     * @param minors há (ou pode haver) criança ou adolescente: também barra a sensualidade; senão, só a pornografia
     */
    static boolean blocked(String text, boolean minors) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String plain = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
        return (minors ? ALL_WORDS : PORN_WORDS).matcher(plain).find();
    }
}
