package com.booksmith.manuscript.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * O catálogo de tipos de livro (levantamento de 16/12/2026): para cada tipo, como chamar as coisas, quais ferramentas
 * aparecem e o que a IA confere. Os arquivos ficam em {@code src/main/resources/book-types/}, um por tipo, e passam
 * por teste e pelo saude como o resto do código.
 */
public interface BookTypes {

    /** As revisões que existem em código (os textos ficam em {@code Prompts.REVIEW_TASKS}). */
    List<String> BUILT_IN_REVIEWS = List.of("spelling", "style", "holes", "continuity", "improvements");

    List<BookType> all();

    /** O tipo pelo id do gênero do livro (FICTION, POETRY…); o de "Outro" se não existir. */
    BookType of(String genre);

    /**
     * @param family      ficcao, poesia, vida-real, ideias, religioso, ensino, pratico, outro
     * @param label       pt e en
     * @param description pt e en, a frase que ajuda a escolher o tipo
     * @param unit        pt e en: "Capítulo", "Poema", "Página"… (o título padrão de um capítulo novo)
     * @param datedUnit   o capítulo novo leva a data de hoje no título (diário)
     * @param verse       em versos (estrofes, Enter quebra o verso)
     * @param pictureBook livro ilustrado (cada capítulo é uma página)
     * @param tools       ferramentas visíveis: cast (personagens), places, timeline
     * @param names       nomes trocados das ferramentas: characters, timeline → pt e en
     * @param groups      os agrupamentos que combinam com o tipo (o primeiro é o sugerido)
     * @param note        o contexto do tipo para a IA (português), ou vazio
     * @param reviews     as revisões com IA do tipo, na ordem em que rodam
     * @param ideas       as ideias e perguntas da IA no livro
     */
    record BookType(String id, String family, int order, Map<String, String> label, Map<String, String> description,
                    Map<String, String> unit, boolean datedUnit, boolean verse, boolean pictureBook, Tools tools,
                    Map<String, Map<String, String>> names, List<String> groups, String note, List<Review> reviews,
                    List<Idea> ideas, List<Form> forms) {

        public Optional<Review> review(String id) {
            return reviews.stream().filter(r -> r.id().equals(id)).findFirst();
        }

        public Optional<Form> form(String id) {
            return id == null ? Optional.empty() : forms.stream().filter(f -> f.id().equals(id)).findFirst();
        }

        public Optional<Idea> idea(String id) {
            return ideas.stream().filter(i -> i.id().equals(id)).findFirst();
        }

        /** "Capítulo", "Poema"… no idioma do livro (pt se não houver). */
        public String unitIn(String language) {
            String key = language != null && language.startsWith("en") ? "en" : "pt";
            return unit.getOrDefault(key, unit.getOrDefault("pt", "Capítulo"));
        }
    }

    record Tools(boolean cast, boolean places, boolean timeline) {
    }

    /**
     * Uma forma de poema (soneto, haicai, sextilha…) que o capítulo de um livro em verso pode seguir. O app confere
     * sem IA o que dá para contar; a IA recebe {@code rule} no material da revisão.
     *
     * @param stanzas as estrofes fixas, em versos ({@code [4,4,3,3]} no soneto); vazio = livre
     * @param stanza  todas as estrofes com este número de versos (6 na sextilha); 0 = livre
     * @param meter   sílabas poéticas de cada verso da estrofe, repetindo ({@code [5,7,5]}); vazio = livre
     * @param rhyme   esquemas aceitos por estrofe, um por tamanho ("xAxAxA"; x = sem rima); vazio = livre
     * @param rule    a regra em português, para a IA
     */
    record Form(String id, Map<String, String> label, Map<String, String> description, List<Integer> stanzas,
                int stanza, List<Integer> meter, List<String> rhyme, String rule) {
    }

    /**
     * Uma revisão do tipo. As de código ({@link #BUILT_IN_REVIEWS}) vêm sem {@code task}.
     *
     * @param task    a tarefa para a IA (português), começando por "Tarefa:"
     * @param book    lê o livro inteiro (fichas, outros capítulos); senão, só o trecho e os nomes
     * @param max     quantos apontamentos no máximo
     */
    record Review(String id, Map<String, String> label, Map<String, String> hint, String task, boolean book, int max) {

        public boolean builtIn() {
            return task == null || task.isBlank();
        }
    }

    /**
     * Uma ideia ou pergunta da IA no livro (no lugar de universo, personagem e enredo, que são da ficção).
     *
     * @param mode    ideas ou questions
     * @param request o que pedir à IA (português), como em "Pedido: perguntas {request}."
     */
    record Idea(String id, Map<String, String> label, Map<String, String> hint, String mode, String request) {
    }
}
