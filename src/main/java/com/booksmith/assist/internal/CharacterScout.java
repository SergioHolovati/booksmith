package com.booksmith.assist.internal;

import com.booksmith.manuscript.api.Manuscripts.Block;
import com.booksmith.manuscript.api.Manuscripts.ChapterText;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * O filtro antes da IA, no próprio servidor e sem custo: acha os nomes próprios que se repetem no livro (palavra com
 * maiúscula no meio da frase), tira os que já têm ficha no universo e junta alguns trechos de cada um. Só esses
 * trechos vão para a IA, não o livro inteiro: sai mais barato e ela acerta mais.
 */
final class CharacterScout {

    /** Um nome que pode ser personagem, quantas vezes aparece e alguns trechos onde aparece. */
    record Candidate(String name, int mentions, List<String> excerpts) {
    }

    static final int MAX_CANDIDATES = 40;
    static final int MAX_EXCERPTS = 3;
    static final int EXCERPT_CHARS = 280;
    static final int MIN_MENTIONS = 2;

    private static final Pattern SENTENCE = Pattern.compile("(?<=[.!?…:])\\s+|\\s+[—–-]\\s+|^[—–-]\\s*|\\n");
    private static final Pattern WORD = Pattern.compile("[\\p{L}][\\p{L}\\p{M}'’-]*");
    private static final Set<String> CONNECTORS = Set.of("de", "da", "do", "das", "dos", "e", "van", "von", "del", "di");
    /** Títulos: "Dona Celeste" vira "Celeste" (o título não é o nome). */
    private static final Set<String> TITLES = Set.of("dona", "seu", "sr", "sra", "senhor", "senhora", "doutor",
            "doutora", "dr", "dra", "professor", "professora", "padre", "irmã", "irma", "tio", "tia", "vovó", "vovo",
            "vovô", "mestre", "capitão", "capitao", "rei", "rainha", "príncipe", "principe", "princesa", "lady", "lorde",
            "sir", "mr", "mrs", "miss");
    /** Palavras que aparecem com maiúscula no meio da frase e não são personagem. */
    private static final Set<String> NOT_NAMES = Set.of("deus", "jesus", "cristo", "eu", "você", "voce", "ele", "ela",
            "janeiro", "fevereiro", "março", "marco", "abril", "maio", "junho", "julho", "agosto", "setembro",
            "outubro", "novembro", "dezembro", "segunda", "terça", "terca", "quarta", "quinta", "sexta", "sábado",
            "sabado", "domingo", "natal", "páscoa", "pascoa", "capítulo", "capitulo", "parte", "fim", "ok", "tv",
            "internet", "google", "whatsapp", "instagram", "brasil", "portugal", "rua", "avenida", "praça", "praca");

    /** Palavras comuns no começo da frase: não começam um nome ("Então Caio disse" é "Caio"). */
    private static final Set<String> STARTERS = Set.of("a", "o", "as", "os", "um", "uma", "em", "no", "na", "nos",
            "nas", "de", "do", "da", "e", "mas", "quando", "entao", "depois", "antes", "agora", "ontem", "hoje",
            "amanha", "ali", "aqui", "la", "se", "porque", "enquanto", "assim", "logo", "ainda", "ja", "nem", "sim",
            "nao", "bom", "boa", "oi", "ola", "ah", "oh", "obrigado", "obrigada", "com", "sem", "para", "por", "foi",
            "era", "mais", "muito", "tudo", "nada", "cada", "toda", "todo", "isso", "esse", "essa", "este", "esta",
            "ele", "ela", "eles", "elas", "eu", "voce", "meu", "minha", "seu", "sua");

    private CharacterScout() {
    }

    /**
     * @param known os nomes e apelidos que já têm ficha (personagens e lugares do universo)
     */
    static List<Candidate> candidates(List<ChapterText> chapters, Collection<String> known) {
        Set<String> knownNames = new HashSet<>();
        Set<String> knownWords = new HashSet<>();
        for (String name : known) {
            if (name == null || name.isBlank()) {
                continue;
            }
            knownNames.add(plain(name));
            for (String word : plain(name).split(" ")) {
                if (word.length() >= 3 && !CONNECTORS.contains(word)) {
                    knownWords.add(word);
                }
            }
        }
        Map<String, Tally> tallies = new LinkedHashMap<>();
        for (ChapterText chapter : chapters) {
            for (Block block : chapter.blocks()) {
                if (block.text() == null || block.text().isBlank()) {
                    continue;
                }
                for (String sentence : SENTENCE.split(block.text())) {
                    scan(sentence.strip(), tallies);
                }
            }
        }
        List<Candidate> result = new ArrayList<>();
        for (Tally tally : tallies.values()) {
            String key = plain(tally.name);
            boolean isKnown = knownNames.contains(key)
                    || java.util.Arrays.stream(key.split(" ")).allMatch(w -> knownWords.contains(w) || CONNECTORS.contains(w));
            if (tally.midSentence > 0 && tally.mentions >= MIN_MENTIONS && !isKnown) {
                result.add(new Candidate(tally.name, tally.mentions, List.copyOf(tally.excerpts)));
            }
        }
        result.sort(Comparator.comparingInt(Candidate::mentions).reversed());
        return result.size() > MAX_CANDIDATES ? List.copyOf(result.subList(0, MAX_CANDIDATES)) : result;
    }

    private static void scan(String sentence, Map<String, Tally> tallies) {
        var matcher = WORD.matcher(sentence);
        List<String> words = new ArrayList<>();
        // spaced.get(k): entre a palavra k-1 e a k só há espaço (vírgula ou outro sinal cortam o nome)
        List<Boolean> spaced = new ArrayList<>();
        int previousEnd = -1;
        while (matcher.find()) {
            words.add(matcher.group());
            spaced.add(previousEnd >= 0 && sentence.substring(previousEnd, matcher.start()).isBlank());
            previousEnd = matcher.end();
        }
        for (int i = 0; i < words.size(); i++) {
            if (!capitalized(words.get(i)) || TITLES.contains(plain(words.get(i)))
                    || (i == 0 && STARTERS.contains(plain(words.get(i))))) {
                continue;
            }
            int start = i;
            StringBuilder name = new StringBuilder(words.get(i));
            int parts = 1;
            while (i + 1 < words.size() && parts < 3 && spaced.get(i + 1)) {
                String next = words.get(i + 1);
                if (capitalized(next)) {
                    name.append(' ').append(next);
                    i++;
                    parts++;
                } else if (CONNECTORS.contains(next) && i + 2 < words.size() && spaced.get(i + 2)
                        && capitalized(words.get(i + 2))) {
                    name.append(' ').append(next).append(' ').append(words.get(i + 2));
                    i += 2;
                    parts++;
                } else {
                    break;
                }
            }
            String found = name.toString();
            if (NOT_NAMES.contains(plain(found))) {
                continue;
            }
            boolean afterTitle = start > 0 && TITLES.contains(plain(words.get(start - 1)));
            boolean mid = start > 0 || afterTitle;
            Tally tally = tallies.computeIfAbsent(plain(found), k -> new Tally(found));
            tally.mentions++;
            if (mid) {
                tally.midSentence++;
            }
            if (tally.excerpts.size() < MAX_EXCERPTS && tally.excerpts.stream().noneMatch(sentence::equals)) {
                tally.excerpts.add(sentence.length() > EXCERPT_CHARS ? sentence.substring(0, EXCERPT_CHARS) + "…" : sentence);
            }
        }
    }

    private static boolean capitalized(String word) {
        return word.length() >= 2 && Character.isUpperCase(word.codePointAt(0))
                && word.codePoints().skip(1).anyMatch(Character::isLowerCase);
    }

    static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }

    private static final class Tally {
        final String name;
        int mentions;
        int midSentence;
        final List<String> excerpts = new ArrayList<>();

        Tally(String name) {
            this.name = name;
        }
    }
}
