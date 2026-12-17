package com.booksmith.manuscript.internal;

/**
 * O tipo do livro. O que cada um mostra (ferramentas, nomes, unidade) e o que a IA confere vem do catálogo em
 * {@code src/main/resources/book-types/} ({@link BookTypeCatalog}); aqui ficam só os comportamentos de código: o
 * {@link #CHILDREN} é livro ilustrado (cada capítulo é uma página) e {@link #POETRY} e {@link #CORDEL} são em versos.
 */
public enum BookGenre {
    FICTION,
    /** Coletânea de contos ou crônicas: cada capítulo é um texto que se sustenta sozinho. */
    SHORT_STORIES,
    CHILDREN,
    /** Poesia: cada capítulo é um poema, cada parágrafo uma estrofe e cada quebra de linha um verso. */
    POETRY,
    /** Literatura de cordel: estrofes de 6, 7 ou 10 versos de sete sílabas, com rima e oração rígidas. */
    CORDEL,
    BIOGRAPHY,
    AUTOBIOGRAPHY,
    MEMOIR,
    /** Diário: cada capítulo é uma entrada, com a data no título. */
    DIARY,
    /** Reportagem, relato, livro-reportagem, relato de viagem, testemunho. */
    REPORTAGE,
    SELF_HELP,
    /** Ensaio, divulgação científica, negócios, filosofia. */
    ESSAY,
    CHRISTIAN,
    SPIRITUAL,
    EDUCATIONAL,
    /** TCC, dissertação, tese, artigo longo (ABNT). */
    ACADEMIC,
    /** Manual ou guia: passos numerados, avisos. */
    MANUAL,
    RECIPES,
    OTHER;

    /** Em versos: o texto é diagramado em estrofes, o Enter do editor quebra o verso, a importação junta os versos. */
    public boolean verse() {
        return this == POETRY || this == CORDEL;
    }
}
