package com.booksmith.manuscript.api;

import com.booksmith.common.error.ApiException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Os gêneros literários que o autor marca no livro (até {@link #MAX}), além do tipo de livro: é o que o leitor procura
 * na Estante ("romance", "terror"…). Lista fixa para a vitrine filtrar sem variações de escrita; o nome de cada um
 * fica no app (pt e en).
 */
public final class LiteraryGenres {

    public static final int MAX = 3;

    public static final List<String> ALL = List.of("romance", "thriller", "fantasy", "horror", "mystery", "scifi",
            "dystopia", "adventure", "drama", "comedy", "historical", "biography", "self_help", "religion", "poetry",
            "young_adult");

    private LiteraryGenres() {
    }

    /**
     * Os gêneros escolhidos, sem repetição e na ordem do autor.
     *
     * @throws ApiException 422 {@code book_genres_invalid} com gênero fora da lista ou mais de {@link #MAX}
     */
    public static List<String> clean(List<String> genres) {
        if (genres == null) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String genre : genres) {
            String code = genre == null ? "" : genre.strip().toLowerCase(Locale.ROOT);
            if (!ALL.contains(code)) {
                throw ApiException.unprocessable("book_genres_invalid", "Gênero desconhecido: escolha da lista.");
            }
            out.add(code);
        }
        if (out.size() > MAX) {
            throw ApiException.unprocessable("book_genres_invalid",
                    "Escolha até %d gêneros.".formatted(MAX)).withMessageKey("book_genres_invalid.max").withArgs(MAX);
        }
        return List.copyOf(out);
    }
}
