package com.booksmith.manuscript.internal;

import com.booksmith.manuscript.internal.ImportedText.Paragraph;
import com.booksmith.manuscript.internal.ImportedText.Result;
import com.booksmith.manuscript.internal.ImportedText.Segment;

import java.util.ArrayList;
import java.util.List;

/**
 * Poesia vinda do Word ou do LibreOffice. Quem digita poema costuma apertar Enter a cada verso e deixar um parágrafo
 * vazio entre as estrofes: aqui os versos seguidos viram uma estrofe só (um parágrafo, com quebra de linha entre os
 * versos), e o parágrafo vazio separa as estrofes. Se o arquivo já tem estrofes com quebras de linha (Shift+Enter),
 * cada parágrafo já é uma estrofe e nada muda. Títulos, partes e páginas finais passam como estão.
 */
final class Poems {

    private Poems() {
    }

    static Result stanzas(Result text) {
        if (text.paragraphs().stream().anyMatch(p -> verse(p) && p.segments().stream().anyMatch(Segment::isLineBreak))) {
            return text;
        }
        List<Paragraph> out = new ArrayList<>();
        List<Segment> stanza = new ArrayList<>();
        for (Paragraph paragraph : text.paragraphs()) {
            if (verse(paragraph) && !paragraph.isBlank()) {
                if (!stanza.isEmpty()) {
                    stanza.add(Segment.lineBreak());
                }
                stanza.addAll(paragraph.segments());
                continue;
            }
            flush(stanza, out);
            stanza = new ArrayList<>();
            if (!paragraph.isBlank()) {
                out.add(paragraph);
            }
        }
        flush(stanza, out);
        return new Result(List.copyOf(out), text.images(), text.tables(), text.footnotes());
    }

    /** Texto comum (não é título, parte nem página do fim do livro). */
    private static boolean verse(Paragraph paragraph) {
        return paragraph.headingLevel() == 0 && !paragraph.title() && !paragraph.subtitle() && !paragraph.part()
                && !paragraph.backMatter();
    }

    private static void flush(List<Segment> stanza, List<Paragraph> out) {
        if (!stanza.isEmpty()) {
            out.add(new Paragraph(0, false, false, false, List.copyOf(stanza)));
        }
    }
}
