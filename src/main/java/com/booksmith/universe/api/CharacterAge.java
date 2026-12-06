package com.booksmith.universe.api;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A idade do personagem, lida da ficha: a idade escrita ({@code age}, "6 meses", "32 anos", "recém-nascido") vale
 * mais que a idade aparente do formulário ({@code apparentAge}); as duas juntas decidem se é menor. Regra única para
 * a imagem, o vídeo e a moderação: na dúvida (sem idade nenhuma), conta como menor.
 *
 * @param months a idade em meses (null = não dá para ler da idade escrita)
 * @param band   a faixa ({@code baby}, {@code toddler}, {@code child}, {@code teen}, {@code young_adult},
 *               {@code adult}, {@code middle_aged}, {@code elderly}, {@code ageless}) ou null
 */
public record CharacterAge(Integer months, String band) {

    /** A chave da idade escrita (vem da ficha, não do formulário de aparência). */
    public static final String AGE = "age";
    public static final String APPARENT_AGE = "apparentAge";

    /** Faixas de quem é menor de idade. */
    public static final Set<String> MINOR_BANDS = Set.of("baby", "toddler", "child", "teen");

    private static final Pattern MONTHS = Pattern.compile("(\\d{1,2})\\s*(?:mes|meses|month|months|m)\\b");
    private static final Pattern WEEKS = Pattern.compile("(\\d{1,2})\\s*(?:semana|semanas|week|weeks)\\b");
    private static final Pattern YEARS = Pattern.compile("(\\d{1,4})(?:\\s*(?:anos?|years?|y|a)\\b|\\s*$)");
    private static final Pattern NEWBORN = Pattern.compile("\\b(?:recem[- ]?nascid\\w*|newborn|bebe|baby)\\b");

    /** A idade a partir da ficha (campo → valor). */
    public static CharacterAge of(Map<String, Universes.Trait> appearance) {
        Universes.Trait written = appearance.get(AGE);
        Universes.Trait apparent = appearance.get(APPARENT_AGE);
        return of(written == null ? null : written.value(), apparent == null ? null : apparent.value());
    }

    /**
     * @param written  a idade escrita na ficha ("6 meses") ou null
     * @param apparent o código da idade aparente ({@code child}…) ou null
     */
    public static CharacterAge of(String written, String apparent) {
        Integer months = months(written);
        String band = months != null ? band(months)
                : apparent == null || apparent.isBlank() ? null : apparent.strip();
        return new CharacterAge(months, band);
    }

    /**
     * Menor de idade: a idade escrita abaixo de 18, a faixa aparente de criança (bebê a adolescente) ou nenhuma idade
     * na ficha. Basta uma das duas dizer menor (idade escrita "20 anos" com aparência de criança continua menor).
     */
    public static boolean minor(Map<String, Universes.Trait> appearance) {
        Universes.Trait apparent = appearance.get(APPARENT_AGE);
        String apparentBand = apparent == null || apparent.value() == null ? "" : apparent.value().strip();
        if (MINOR_BANDS.contains(apparentBand)) {
            return true;
        }
        CharacterAge age = of(appearance);
        if (age.months() != null) {
            return age.months() < 18 * 12;
        }
        return age.band() == null || age.band().isEmpty();
    }

    /** "6 meses" → 6, "2 anos" → 24, "recém-nascido" → 0; texto sem número → null. */
    public static Integer months(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String folded = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).strip();
        Matcher years = YEARS.matcher(folded);
        Matcher months = MONTHS.matcher(folded);
        boolean hasYears = years.find();
        boolean hasMonths = months.find();
        if (hasYears || hasMonths) {
            // "1 ano e 6 meses" → 18
            return (hasYears ? Integer.parseInt(years.group(1)) * 12 : 0)
                    + (hasMonths ? Integer.parseInt(months.group(1)) : 0);
        }
        if (WEEKS.matcher(folded).find()) {
            return 0;
        }
        return NEWBORN.matcher(folded).find() ? 0 : null;
    }

    public static String band(int months) {
        if (months < 12) {
            return "baby";
        }
        int years = months / 12;
        if (years < 4) {
            return "toddler";
        }
        if (years < 13) {
            return "child";
        }
        if (years < 18) {
            return "teen";
        }
        if (years < 30) {
            return "young_adult";
        }
        if (years < 50) {
            return "adult";
        }
        return years < 70 ? "middle_aged" : "elderly";
    }
}
