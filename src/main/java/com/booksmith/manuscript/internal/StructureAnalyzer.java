package com.booksmith.manuscript.internal;

import com.booksmith.common.i18n.AppMessages;
import com.booksmith.manuscript.internal.ImportedText.Paragraph;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Lê a estrutura de um arquivo importado e propõe as divisões do livro para o escritor aprovar: partes, capítulos,
 * capítulos sem número (apresentação, introdução, conclusão…), subcapítulos (seções dentro do capítulo),
 * dedicatória e o sumário do arquivo.
 *
 * <p>Não depende só dos estilos de título: muita gente marca o capítulo com negrito e letra maior, e escreve o
 * sumário (ou o plano do livro) como uma lista numerada sem título. Cada parágrafo curto ganha uma nota a partir de
 * sinais (palavra-chave, estilo de título, tamanho da letra em relação ao corpo do texto, negrito, maiúsculas); um
 * bloco de linhas curtas e numeradas é lido como sumário ({@link OutlineParser}) e cruzado com os títulos do texto.
 * Sem IA: regras determinísticas, rápidas e sem custo.
 */
final class StructureAnalyzer {

    enum Kind {
        /** Parte do livro ("Parte 1"): agrupa capítulos, sem texto próprio. */
        PART,
        /** Capítulo numerado ou com título. */
        CHAPTER,
        /** Capítulo sem número: apresentação, introdução, prefácio, conclusão, epílogo… */
        UNNUMBERED,
        /** Subcapítulo: título dentro do capítulo. */
        SECTION,
        /** Dedicatória: vai para as páginas do livro. */
        DEDICATION,
        /** Parece título, mas fica como texto comum. */
        TEXT,
        /** Sai do livro (linha decorativa, subtítulo solto). */
        REMOVE
    }

    enum Confidence { HIGH, MEDIUM, LOW }

    /**
     * Uma divisão proposta: {@code index} é a posição do parágrafo em {@link Analysis#paragraphs()};
     * {@code words} e {@code excerpt} descrevem o texto até a próxima divisão.
     */
    record Division(int index, Kind kind, String title, Confidence confidence, List<String> reasons, int words,
                    String excerpt, boolean inOutline) {
    }

    /**
     * O sumário encontrado no arquivo: os parágrafos {@code from} a {@code to} (inclusive) e os itens lidos, cada um
     * com o índice da divisão do texto que tem o mesmo título (ou -1, se ainda não tem texto).
     */
    record Outline(int from, int to, boolean titled, List<OutlineParser.Item> items, List<Integer> matches) {

        int withText() {
            return (int) matches.stream().filter(i -> i >= 0).count();
        }
    }

    record Analysis(String documentTitle, List<Paragraph> paragraphs, List<Division> divisions, Outline outline) {
    }

    static final int MAX_TITLE_LENGTH = 120;
    private static final int EXCERPT_LENGTH = 140;

    private StructureAnalyzer() {
    }

    static Analysis analyze(ImportedText.Result text) {
        List<Paragraph> paragraphs = new ArrayList<>(text.paragraphs().stream().filter(p -> !p.isBlank()).toList());
        String documentTitle = takeDocumentTitle(paragraphs);
        dropBackMatter(paragraphs);

        int body = bodySize(paragraphs);
        Optional<OutlineFinder.Range> outlineRange = OutlineFinder.find(paragraphs);
        List<Candidate> candidates = new ArrayList<>();
        for (int i = 0; i < paragraphs.size(); i++) {
            if (inOutline(outlineRange, i)) {
                continue; // o sumário não é texto do livro
            }
            Candidate candidate = candidate(i, paragraphs.get(i), body);
            if (candidate != null) {
                candidates.add(candidate);
            }
        }
        resolveGenericHeadings(candidates);
        Outline outline = outlineRange.map(range -> outline(range, paragraphs, candidates)).orElse(null);
        dropEmptyLeadingHeadings(candidates, paragraphs.size());

        List<Division> divisions = new ArrayList<>();
        for (int n = 0; n < candidates.size(); n++) {
            if (candidates.get(n).kind != Kind.TEXT) {
                divisions.add(division(candidates, n, paragraphs, outlineRange));
            }
        }
        return new Analysis(documentTitle, List.copyOf(paragraphs), List.copyOf(divisions), outline);
    }

    /** O título do documento (estilo Título do Word no primeiro parágrafo) sai do texto, com os subtítulos dele. */
    private static String takeDocumentTitle(List<Paragraph> paragraphs) {
        if (paragraphs.isEmpty() || !paragraphs.getFirst().title()) {
            return null;
        }
        String title = clip(paragraphs.removeFirst().text());
        while (!paragraphs.isEmpty() && paragraphs.getFirst().subtitle()) {
            paragraphs.removeFirst();
        }
        return title;
    }

    /** Do primeiro parágrafo de fim de livro (marcado na leitura do arquivo) em diante, nada entra. */
    private static void dropBackMatter(List<Paragraph> paragraphs) {
        for (int i = 0; i < paragraphs.size(); i++) {
            if (paragraphs.get(i).backMatter()) {
                paragraphs.subList(i, paragraphs.size()).clear();
                return;
            }
        }
    }

    private static Outline outline(OutlineFinder.Range range, List<Paragraph> paragraphs, List<Candidate> candidates) {
        List<String> lines = new ArrayList<>();
        for (int i = range.firstItem(); i <= range.to(); i++) {
            paragraphs.get(i).text().lines().forEach(lines::add); // item com quebra de linha: uma linha por item
        }
        List<OutlineParser.Item> items = OutlineParser.parse(lines);
        return new Outline(range.from(), range.to(), range.titled(), items, match(items, candidates));
    }

    /** A divisão do candidato {@code n}: o texto vai até a próxima divisão do mesmo nível (ou de qualquer nível, no subcapítulo). */
    private static Division division(List<Candidate> candidates, int n, List<Paragraph> paragraphs,
                                     Optional<OutlineFinder.Range> outlineRange) {
        Candidate c = candidates.get(n);
        int end = c.kind == Kind.SECTION ? nextAny(candidates, n, paragraphs.size())
                : nextChapterLevel(candidates, n, paragraphs.size());
        int words = 0;
        StringBuilder excerpt = new StringBuilder();
        for (int i = c.index + 1; i < end; i++) {
            if (inOutline(outlineRange, i)) {
                continue;
            }
            String t = paragraphs.get(i).text().strip();
            words += wordCount(t);
            if (excerpt.length() < EXCERPT_LENGTH && !isDivisionAt(candidates, i)) {
                excerpt.append(excerpt.isEmpty() ? "" : " ").append(t.replace('\n', ' '));
            }
        }
        return new Division(c.index, c.kind, c.title, confidence(c), List.copyOf(c.reasons), words,
                shorten(excerpt.toString()), c.inOutline);
    }

    private static boolean inOutline(Optional<OutlineFinder.Range> range, int index) {
        return range.isPresent() && range.get().contains(index);
    }

    // ===== Sumário =====


    /**
     * Para cada item do sumário, a divisão do texto com o mesmo título (cada divisão casa uma vez só): título igual;
     * senão, quase igual (70% das palavras); senão, o mesmo número ("2 - …" e "Capítulo 2 - …") com metade das
     * palavras em comum. Rascunho de sumário e texto final quase nunca batem letra por letra.
     */
    private static List<Integer> match(List<OutlineParser.Item> items, List<Candidate> candidates) {
        List<Candidate> pool = candidates.stream().filter(c -> c.kind != Kind.REMOVE).toList();
        Set<Candidate> used = new HashSet<>();
        List<Integer> matches = new ArrayList<>();
        for (OutlineParser.Item item : items) {
            String number = OutlineParser.number(item.title());
            Candidate found = null;
            double best = 0;
            for (Candidate c : pool) {
                if (used.contains(c)) {
                    continue;
                }
                String key = OutlineParser.titleKey(c.title);
                double score = key.equals(item.key()) ? 1.0 : OutlineParser.similarity(key, item.key());
                boolean sameNumber = number != null && number.equals(OutlineParser.number(c.title));
                boolean accept = score >= 0.7 || (sameNumber && score >= 0.5);
                if (accept && score > best) {
                    best = score;
                    found = c;
                }
            }
            if (found == null) {
                matches.add(-1);
                continue;
            }
            used.add(found);
            found.inOutline = true;
            found.reasons.add(AppMessages.current("server.structureAnalyzer.esta_no_sumario_do"));
            if (found.kind == Kind.TEXT) {
                found.kind = item.kind() == OutlineParser.Kind.SECTION ? Kind.SECTION : Kind.CHAPTER;
            }
            matches.add(found.index);
        }
        return matches;
    }

    // ===== Sinais =====

    private static final class Candidate {
        final int index;
        final String title;
        Kind kind;
        /** Peso visual: estilo de título, tamanho, negrito, maiúsculas. */
        final int weight;
        final boolean keyword;
        final boolean headingStyle;
        boolean inOutline;
        final List<String> reasons = new ArrayList<>();

        Candidate(int index, String title, Kind kind, int weight, boolean keyword, boolean headingStyle) {
            this.index = index;
            this.title = title;
            this.kind = kind;
            this.weight = weight;
            this.keyword = keyword;
            this.headingStyle = headingStyle;
        }
    }

    private static Candidate candidate(int index, Paragraph paragraph, int body) {
        String raw = paragraph.text().strip();
        if (raw.isEmpty() || raw.contains("\n") || raw.length() > MAX_TITLE_LENGTH) {
            return null;
        }
        String norm = HeadingPatterns.key(raw);
        boolean decorative = HeadingPatterns.isDecorative(raw);
        int level = paragraph.title() ? 1 : paragraph.headingLevel();
        boolean bold = paragraph.allBold();
        boolean caps = raw.length() >= 4 && raw.equals(raw.toUpperCase(Locale.ROOT)) && raw.chars().anyMatch(Character::isLetter);
        double ratio = body > 0 && paragraph.size() > 0 ? (double) paragraph.size() / body : 1.0;
        boolean bigger = ratio >= 1.15;
        boolean sentence = raw.length() > 60 && raw.endsWith(".") && level == 0;

        Kind kind = null;
        boolean keyword = true;
        if (HeadingPatterns.isPart(norm)) {
            kind = Kind.PART;
        } else if (HeadingPatterns.isChapterLabel(norm)) {
            kind = Kind.CHAPTER;
        } else if (HeadingPatterns.isUnnumbered(norm)) {
            kind = Kind.UNNUMBERED;
        } else if (HeadingPatterns.isDedication(norm)) {
            kind = Kind.DEDICATION;
        } else if (HeadingPatterns.isNumberedSection(norm)) {
            kind = Kind.SECTION;
        } else {
            keyword = false;
        }
        boolean looksLikeHeading = level > 0 || bigger || (bold && raw.length() <= 80) || (caps && raw.length() <= 70);
        if (decorative) {
            return looksLikeHeading ? removable(index, raw) : null;
        }
        if (!keyword && (!looksLikeHeading || sentence)) {
            return null;
        }
        if (keyword && !looksLikeHeading && raw.length() > 70) {
            return null; // frase comum que começa com "Dia 3 de…" ou "Introdução ao…" no meio do texto
        }
        int weight = (level > 0 ? (4 - Math.min(level, 3)) * 10 : 0) + (int) Math.round((ratio - 1) * 40)
                + (bold ? 4 : 0) + (caps ? 2 : 0);
        Candidate c = new Candidate(index, clip(raw), kind == null ? Kind.TEXT : kind, weight, keyword, level > 0);
        if (keyword) {
            c.reasons.add(switch (c.kind) {
                case PART -> AppMessages.current("server.structureAnalyzer.comeca_com_parte");
                case CHAPTER -> AppMessages.current("server.structureAnalyzer.starts_with_number", firstWord(raw));
                case UNNUMBERED -> AppMessages.current("server.structureAnalyzer.unnumbered", firstWord(raw));
                case DEDICATION -> AppMessages.current("server.structureAnalyzer.e_a_dedicatoria");
                case SECTION -> AppMessages.current("server.structureAnalyzer.numerado_como_subcapitulo_1");
                default -> "";
            });
        }
        if (level > 0) {
            c.reasons.add(paragraph.title() ? AppMessages.current("server.structureAnalyzer.estilo_titulo_do_word") : AppMessages.current("server.structureAnalyzer.heading_level", level));
        }
        if (bigger) {
            c.reasons.add(AppMessages.current("server.structureAnalyzer.bigger_font", Math.round(paragraph.size() / 2.0)));
        }
        if (bold && level == 0) {
            c.reasons.add(AppMessages.current("server.structureAnalyzer.all_bold"));
        }
        if (caps) {
            c.reasons.add(AppMessages.current("server.structureAnalyzer.em_maiusculas"));
        }
        return c;
    }

    private static Candidate removable(int index, String raw) {
        Candidate c = new Candidate(index, clip(raw), Kind.REMOVE, 0, false, false);
        c.reasons.add("Linha decorativa");
        return c;
    }

    /**
     * Títulos sem palavra-chave ganham o tipo pela aparência, comparada com a dos capítulos reconhecidos: parecido ou
     * mais forte → capítulo; mais fraco → subcapítulo. Sem capítulo reconhecido, o visual mais comum é o capítulo.
     */
    private static void resolveGenericHeadings(List<Candidate> candidates) {
        List<Integer> chapterWeights = candidates.stream()
                .filter(c -> c.keyword && (c.kind == Kind.CHAPTER || c.kind == Kind.UNNUMBERED))
                .map(c -> c.weight).sorted().toList();
        Integer reference = chapterWeights.isEmpty() ? null : chapterWeights.get(chapterWeights.size() / 2);
        if (reference == null) {
            Map<Integer, Integer> counts = new HashMap<>();
            candidates.stream().filter(c -> c.kind == Kind.TEXT).forEach(c -> counts.merge(c.weight, 1, Integer::sum));
            reference = counts.entrySet().stream().filter(e -> e.getValue() >= 2)
                    .max(Map.Entry.<Integer, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
                    .map(Map.Entry::getKey).orElse(null);
        }
        for (Candidate c : candidates) {
            if (c.kind != Kind.TEXT) {
                continue;
            }
            if (reference == null) {
                c.kind = c.headingStyle ? Kind.CHAPTER : Kind.TEXT;
            } else if (c.weight >= reference - 3) {
                c.kind = Kind.CHAPTER;
                c.reasons.add(AppMessages.current("server.structureAnalyzer.mesma_aparencia_dos_capitulos"));
            } else if (c.weight > 0) {
                c.kind = Kind.SECTION;
                c.reasons.add(AppMessages.current("server.structureAnalyzer.titulo_menor_que_o"));
            }
        }
    }

    /**
     * Título sem texto antes de outro capítulo, no começo do arquivo (o subtítulo do livro, uma linha de efeito):
     * sugere tirar. Partes não têm texto mesmo, e ficam.
     */
    private static void dropEmptyLeadingHeadings(List<Candidate> candidates, int size) {
        boolean seenChapter = false;
        for (int n = 0; n < candidates.size(); n++) {
            Candidate c = candidates.get(n);
            boolean chapterLevel = c.kind == Kind.CHAPTER || c.kind == Kind.UNNUMBERED;
            // Antes do primeiro capítulo, um "subcapítulo" não tem a que pertencer: conta como título solto
            boolean loose = chapterLevel || (c.kind == Kind.SECTION && !seenChapter);
            if (loose && !c.keyword && !c.inOutline && !seenChapter) {
                int end = nextChapterLevel(candidates, n, size);
                boolean empty = true;
                for (int i = c.index + 1; i < end && empty; i++) {
                    empty = isDivisionAt(candidates, i);
                }
                if (end == c.index + 1 || empty) {
                    c.kind = Kind.REMOVE;
                    c.reasons.add(AppMessages.current("server.structureAnalyzer.sem_texto_antes_da"));
                    continue;
                }
            }
            seenChapter |= chapterLevel;
        }
    }

    /** O fim do capítulo: a próxima parte, capítulo, página sem número ou dedicatória. */
    private static int nextChapterLevel(List<Candidate> candidates, int n, int size) {
        for (int m = n + 1; m < candidates.size(); m++) {
            Kind kind = candidates.get(m).kind;
            if (kind == Kind.PART || kind == Kind.CHAPTER || kind == Kind.UNNUMBERED || kind == Kind.DEDICATION) {
                return candidates.get(m).index;
            }
        }
        return size;
    }

    /** O fim do subcapítulo: qualquer divisão seguinte. */
    private static int nextAny(List<Candidate> candidates, int n, int size) {
        for (int m = n + 1; m < candidates.size(); m++) {
            if (candidates.get(m).kind != Kind.TEXT) {
                return candidates.get(m).index;
            }
        }
        return size;
    }

    private static boolean isDivisionAt(List<Candidate> candidates, int index) {
        for (Candidate c : candidates) {
            if (c.index == index && c.kind != Kind.TEXT) {
                return true;
            }
        }
        return false;
    }

    private static Confidence confidence(Candidate c) {
        if (c.inOutline || (c.keyword && (c.headingStyle || c.weight >= 4))) {
            return Confidence.HIGH;
        }
        if (c.keyword || c.headingStyle) {
            return Confidence.MEDIUM;
        }
        return Confidence.LOW;
    }

    /** O tamanho mais comum entre os parágrafos longos (o corpo do texto); 0 se o arquivo não diz. */
    static int bodySize(List<Paragraph> paragraphs) {
        Map<Integer, Integer> counts = new HashMap<>();
        for (Paragraph p : paragraphs) {
            if (p.size() > 0 && p.text().length() > 120) {
                counts.merge(p.size(), 1, Integer::sum);
            }
        }
        return counts.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(0);
    }


    private static String firstWord(String text) {
        String word = text.strip().split("[\\s:.\\-–—]+", 2)[0];
        return word.isEmpty() ? text : word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1).toLowerCase(Locale.ROOT);
    }

    static int wordCount(String text) {
        String t = text.strip();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    private static String clip(String text) {
        String t = text.replace('\n', ' ').strip();
        return t.length() > 200 ? t.substring(0, 200).strip() : t;
    }

    private static String shorten(String text) {
        if (text.length() <= EXCERPT_LENGTH) {
            return text;
        }
        int cut = text.lastIndexOf(' ', EXCERPT_LENGTH);
        return text.substring(0, cut > 40 ? cut : EXCERPT_LENGTH).strip() + "…";
    }
}
