package com.booksmith.manuscript.internal;

import com.booksmith.manuscript.internal.ImportedText.Paragraph;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Acha o sumário (ou o plano do livro) no arquivo importado: o título "Sumário" seguido de linhas curtas, ou um bloco
 * de pelo menos 6 linhas curtas em que a maioria é numerada ("3 - …", "2.1 - …") ou é parte/capítulo/página sem
 * número. O {@link OutlineParser} lê os itens.
 */
final class OutlineFinder {

    /** Um bloco de sumário sem título precisa de pelo menos tantas linhas curtas e numeradas. */
    private static final int MIN_OUTLINE_LINES = 6;
    private static final int OUTLINE_LINE_MAX = 180;
    private static final int LONG_SENTENCE = 100;

    /** Os parágrafos {@code from} a {@code to} (inclusive); {@code titled}: o primeiro é o título "Sumário". */
    record Range(int from, int to, boolean titled) {

        boolean contains(int index) {
            return index >= from && index <= to;
        }

        /** O primeiro parágrafo com itens (depois do título, se houver). */
        int firstItem() {
            return titled ? from + 1 : from;
        }
    }

    private OutlineFinder() {
    }

    static Optional<Range> find(List<Paragraph> paragraphs) {
        Optional<Range> titled = titled(paragraphs);
        return titled.isPresent() ? titled : untitled(paragraphs);
    }

    /** Depois do título "Sumário": as linhas curtas seguidas, até um título repetido (já é o texto do livro). */
    private static Optional<Range> titled(List<Paragraph> paragraphs) {
        for (int i = 0; i < paragraphs.size(); i++) {
            if (!HeadingPatterns.isToc(HeadingPatterns.key(paragraphs.get(i).text()))) {
                continue;
            }
            int end = i;
            Set<String> seen = new HashSet<>();
            for (int j = i + 1; j < paragraphs.size() && outlineLine(paragraphs.get(j)); j++) {
                if (!seen.add(OutlineParser.titleKey(paragraphs.get(j).text()))) {
                    break; // o mesmo título de novo: já é o texto do livro
                }
                end = j;
            }
            // A última linha seguida de texto corrido é o título do texto que começa ali
            if (end > i + 1 && end + 1 < paragraphs.size() && !outlineLine(paragraphs.get(end + 1))) {
                end--;
            }
            return end > i ? Optional.of(new Range(i, end, true)) : Optional.empty();
        }
        return Optional.empty();
    }

    /** Sem título: o maior bloco de linhas curtas em que a maioria tem cara de item de sumário. */
    private static Optional<Range> untitled(List<Paragraph> paragraphs) {
        Range best = null;
        int i = 0;
        while (i < paragraphs.size()) {
            if (!outlineLine(paragraphs.get(i))) {
                i++;
                continue;
            }
            int j = i;
            int structured = 0;
            while (j < paragraphs.size() && outlineLine(paragraphs.get(j))) {
                if (structuredLine(paragraphs.get(j))) {
                    structured++;
                }
                j++;
            }
            int end = j - 1;
            // A última linha seguida de texto corrido é o título do texto que começa ali, não um item do sumário
            if (j < paragraphs.size() && end > i && !outlineLine(paragraphs.get(j))) {
                end--;
            }
            int lines = end - i + 1;
            boolean mostlyStructured = structured * 10 >= lines * 6;
            if (lines >= MIN_OUTLINE_LINES && mostlyStructured && (best == null || lines > best.to() - best.from() + 1)) {
                best = new Range(i, end, false);
            }
            i = j;
        }
        return Optional.ofNullable(best);
    }

    /** Linha (ou parágrafo com quebras de linha) de sumário: cada linha curta, nada de texto corrido. */
    private static boolean outlineLine(Paragraph paragraph) {
        String t = paragraph.text().strip();
        if (t.isEmpty() || HeadingPatterns.isDecorative(t) || t.length() > OUTLINE_LINE_MAX * 4) {
            return false;
        }
        return t.lines().allMatch(line -> line.strip().length() <= OUTLINE_LINE_MAX
                && !(line.strip().length() > LONG_SENTENCE && line.strip().endsWith(".")));
    }

    private static boolean structuredLine(Paragraph paragraph) {
        String t = paragraph.text().strip().lines().findFirst().orElse("").strip();
        String norm = HeadingPatterns.key(t);
        return HeadingPatterns.isNumberedLine(t) || HeadingPatterns.isPart(norm) || HeadingPatterns.isChapterLabel(norm)
                || HeadingPatterns.isUnnumbered(norm);
    }
}
