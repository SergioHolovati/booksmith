package com.booksmith.manuscript.internal;

import com.booksmith.manuscript.internal.ImportedText.Paragraph;
import com.booksmith.manuscript.internal.ImportedText.Result;
import com.booksmith.manuscript.internal.ImportedText.Segment;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PoemsImportTest {

    private static final String POEM = """
            Mar de dentro
            onde a noite deita
            seu barco

            e o farol
            não dorme
            """;

    @Test
    void textoPuroDePoesiaGuardaOsVersosESeparaAsEstrofes() {
        Result result = ImportFormat.read(POEM.getBytes(StandardCharsets.UTF_8), "poemas.txt", true);

        assertThat(result.paragraphs()).hasSize(2);
        assertThat(result.paragraphs().get(0).text()).isEqualTo("Mar de dentro\nonde a noite deita\nseu barco");
        assertThat(result.paragraphs().get(1).text()).isEqualTo("e o farol\nnão dorme");
    }

    @Test
    void textoPuroSemPoesiaContinuaUmParagrafoPorLinha() {
        Result result = ImportFormat.read(POEM.getBytes(StandardCharsets.UTF_8), "poemas.txt", false);

        assertThat(result.paragraphs()).hasSize(5);
    }

    @Test
    void markdownDePoesiaGuardaAQuebraDeLinhaSimples() {
        String md = "# O farol\n\nMar de dentro\nonde a noite deita\n\ne o farol\n";

        Result result = ImportFormat.read(md.getBytes(StandardCharsets.UTF_8), "fotos.md", true);

        assertThat(result.paragraphs()).extracting(Paragraph::headingLevel).containsExactly(1, 0, 0);
        assertThat(result.paragraphs().get(1).text()).isEqualTo("Mar de dentro\nonde a noite deita");
        Result prose = ImportFormat.read(md.getBytes(StandardCharsets.UTF_8), "fotos.md", false);
        assertThat(prose.paragraphs().get(1).text()).isEqualTo("Mar de dentro onde a noite deita");
    }

    @Test
    void wordComUmVersoPorParagrafoViraEstrofes() {
        Result word = new Result(List.of(heading("O farol"), line("Mar de dentro"), line("onde a noite deita"),
                line(""), line("e o farol"), line("não dorme")), 0, 0, 0);

        Result result = Poems.stanzas(word);

        assertThat(result.paragraphs()).extracting(Paragraph::text)
                .containsExactly("O farol", "Mar de dentro\nonde a noite deita", "e o farol\nnão dorme");
        assertThat(result.paragraphs().get(0).headingLevel()).isEqualTo(1);
    }

    @Test
    void wordQueJaTemEstrofesComQuebraDeLinhaFicaComoEsta() {
        Paragraph stanza = new Paragraph(0, false, false, false,
                List.of(new Segment("Mar de dentro", Set.of()), Segment.lineBreak(), new Segment("seu barco", Set.of())));
        Result word = new Result(List.of(stanza, line("e o farol")), 0, 0, 0);

        assertThat(Poems.stanzas(word)).isSameAs(word);
    }

    private static Paragraph line(String text) {
        return Paragraph.plain(false, text);
    }

    private static Paragraph heading(String text) {
        return new Paragraph(1, false, false, false, List.of(new Segment(text, Set.of())));
    }
}
