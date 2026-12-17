package com.booksmith.manuscript.internal;

import com.booksmith.manuscript.api.BookTypes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lê o catálogo de {@code classpath:book-types/*.json} na subida e confere: um arquivo por {@link BookGenre}, nada a
 * mais, revisões sem repetir, as de código pelo nome e as próprias com tarefa e rótulos. Um arquivo errado não deixa a
 * API subir (e quebra o teste antes).
 */
@Component
public class BookTypeCatalog implements BookTypes {

    /** Os rótulos das revisões de código, para o app mostrar todas pela mesma lista. */
    static final Map<String, Map<String, String>> BUILT_IN_LABELS = Map.of(
            "spelling", Map.of("pt", "Ortografia e gramática", "en", "Spelling and grammar"),
            "style", Map.of("pt", "Frases e estilo", "en", "Sentences and style"),
            "holes", Map.of("pt", "Furos de roteiro", "en", "Plot holes"),
            "continuity", Map.of("pt", "Continuidade", "en", "Continuity"),
            "improvements", Map.of("pt", "Melhorias no enredo", "en", "Plot improvements"));

    /** As de código que leem o livro inteiro (as outras, só o trecho). */
    static final Set<String> BUILT_IN_BOOK = Set.of("holes", "continuity", "improvements");

    private final List<BookType> types;
    private final Map<String, BookType> byId = new LinkedHashMap<>();

    @Autowired
    public BookTypeCatalog(JsonMapper jsonMapper) {
        this(load(jsonMapper));
    }

    BookTypeCatalog(List<BookType> loaded) {
        this.types = loaded.stream().map(BookTypeCatalog::complete)
                .sorted(Comparator.comparingInt(BookType::order)).toList();
        types.forEach(t -> byId.put(t.id(), t));
        validate(types);
    }

    @Override
    public List<BookType> all() {
        return types;
    }

    @Override
    public BookType of(String genre) {
        BookType type = genre == null ? null : byId.get(genre);
        return type != null ? type : byId.get(BookGenre.OTHER.name());
    }

    private static List<BookType> load(JsonMapper jsonMapper) {
        try {
            Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath:book-types/*.json");
            List<BookType> loaded = new ArrayList<>();
            // Campos que o arquivo não traz (a revisão de código só tem o id) ficam no padrão: false, 0
            JsonMapper lenient = jsonMapper.rebuild()
                    .disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
            for (Resource file : files) {
                try (InputStream in = file.getInputStream()) {
                    loaded.add(lenient.readValue(in, BookType.class));
                }
            }
            return loaded;
        } catch (IOException e) {
            throw new UncheckedIOException("Não foi possível ler o catálogo de tipos de livro", e);
        }
    }

    /** Preenche o que é de código: rótulos e escopo das revisões prontas, listas vazias em vez de nulas. */
    private static BookType complete(BookType t) {
        List<Review> reviews = t.reviews() == null ? List.of() : t.reviews().stream()
                .map(r -> r.builtIn()
                        ? new Review(r.id(), BUILT_IN_LABELS.getOrDefault(r.id(), Map.of()),
                        r.hint() == null ? Map.of() : r.hint(), null, BUILT_IN_BOOK.contains(r.id()), r.max())
                        : new Review(r.id(), r.label(), r.hint() == null ? Map.of() : r.hint(), r.task(), r.book(),
                        r.max() <= 0 ? 8 : r.max()))
                .toList();
        return new BookType(t.id(), t.family(), t.order(), t.label(),
                t.description() == null ? Map.of() : t.description(), t.unit(), t.datedUnit(), t.verse(),
                t.pictureBook(), t.tools() == null ? new Tools(false, false, false) : t.tools(),
                t.names() == null ? Map.of() : t.names(), t.groups() == null ? List.of() : t.groups(),
                t.note() == null ? "" : t.note().strip(), reviews, t.ideas() == null ? List.of() : t.ideas(),
                t.forms() == null ? List.of() : t.forms().stream().map(BookTypeCatalog::complete).toList());
    }

    private static Form complete(Form f) {
        return new Form(f.id(), f.label(), f.description() == null ? Map.of() : f.description(),
                f.stanzas() == null ? List.of() : f.stanzas(), f.stanza(), f.meter() == null ? List.of() : f.meter(),
                f.rhyme() == null ? List.of() : f.rhyme(), f.rule() == null ? "" : f.rule().strip());
    }

    static void validate(List<BookType> types) {
        Set<String> expected = new HashSet<>();
        EnumSet.allOf(BookGenre.class).forEach(g -> expected.add(g.name()));
        Set<String> found = new HashSet<>();
        for (BookType t : types) {
            require(expected.contains(t.id()), "tipo desconhecido: " + t.id());
            require(found.add(t.id()), "tipo repetido: " + t.id());
            require(hasBoth(t.label()) && hasBoth(t.unit()), t.id() + ": rótulo e unidade em pt e en");
            require(t.verse() == BookGenre.valueOf(t.id()).verse(), t.id() + ": verso diferente do código");
            require(t.pictureBook() == (BookGenre.valueOf(t.id()) == BookGenre.CHILDREN),
                    t.id() + ": livro ilustrado diferente do código");
            Set<String> ids = new HashSet<>();
            for (Review r : t.reviews()) {
                require(ids.add(r.id()), t.id() + ": revisão repetida " + r.id());
                require(r.id().matches("[a-z][a-z_]{1,30}"), t.id() + ": id de revisão inválido " + r.id());
                if (r.builtIn()) {
                    require(BUILT_IN_REVIEWS.contains(r.id()), t.id() + ": revisão sem tarefa " + r.id());
                } else {
                    require(!BUILT_IN_REVIEWS.contains(r.id()), t.id() + ": " + r.id() + " é de código");
                    require(hasBoth(r.label()) && r.task().startsWith("Tarefa:"), t.id() + ": " + r.id()
                            + " precisa de rótulo pt/en e tarefa começando por \"Tarefa:\"");
                }
            }
            require(t.reviews().stream().anyMatch(r -> "spelling".equals(r.id())), t.id() + ": sem ortografia");
            Set<String> ideaIds = new HashSet<>();
            for (Idea i : t.ideas()) {
                require(ideaIds.add(i.id()) && i.id().matches("[a-z][a-z_]{1,30}"), t.id() + ": ideia " + i.id());
                require(hasBoth(i.label()) && i.request() != null && !i.request().isBlank()
                        && ("ideas".equals(i.mode()) || "questions".equals(i.mode())), t.id() + ": ideia " + i.id());
            }
            require(t.forms().isEmpty() || t.verse(), t.id() + ": forma de poema fora de livro em verso");
            Set<String> formIds = new HashSet<>();
            for (Form f : t.forms()) {
                require(formIds.add(f.id()) && f.id().matches("[a-z][a-z_]{1,30}"), t.id() + ": forma " + f.id());
                require(hasBoth(f.label()) && hasBoth(f.description()) && notBlank(f.rule()),
                        t.id() + ": forma " + f.id() + " sem rótulo, descrição ou regra");
                require(f.stanzas().stream().allMatch(n -> n > 0) && f.stanza() >= 0
                        && f.meter().stream().allMatch(n -> n > 0 && n <= 16), t.id() + ": forma " + f.id());
                for (String scheme : f.rhyme()) {
                    require(scheme.matches("[A-Zx]+"), t.id() + ": rima " + scheme + " em " + f.id());
                }
            }
            for (String g : t.groups()) {
                require(Arrays.asList("universe", "series", "collection").contains(g), t.id() + ": grupo " + g);
            }
        }
        require(found.equals(expected), "faltam tipos no catálogo: " + difference(expected, found));
    }

    private static Set<String> difference(Set<String> a, Set<String> b) {
        Set<String> out = new HashSet<>(a);
        out.removeAll(b);
        return out;
    }

    private static boolean hasBoth(Map<String, String> text) {
        return text != null && notBlank(text.get("pt")) && notBlank(text.get("en"));
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException("Catálogo de tipos de livro: " + message);
        }
    }
}
