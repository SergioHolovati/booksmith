package com.booksmith.manuscript.web;

import com.booksmith.manuscript.api.BookTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * O catálogo de tipos de livro para o app: nomes, ferramentas, revisões e ideias de cada tipo. Os prompts ficam no
 * servidor (só o que a tela usa vai para o app).
 */
@RestController
@RequestMapping("/api/v1/book-types")
@RequiredArgsConstructor
class BookTypeController {

    private final BookTypes types;

    @GetMapping
    ResponseEntity<List<TypeView>> all() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .body(types.all().stream().map(TypeView::of).toList());
    }

    record TypeView(String id, String family, Map<String, String> label, Map<String, String> description,
                    Map<String, String> unit, boolean datedUnit, boolean verse, boolean pictureBook,
                    BookTypes.Tools tools, Map<String, Map<String, String>> names, List<String> groups,
                    List<Item> reviews, List<Item> ideas, List<FormView> forms) {

        static TypeView of(BookTypes.BookType t) {
            return new TypeView(t.id(), t.family(), t.label(), t.description(), t.unit(), t.datedUnit(), t.verse(),
                    t.pictureBook(), t.tools(), t.names(), t.groups(),
                    t.reviews().stream().map(r -> new Item(r.id(), r.label(), r.hint(), null)).toList(),
                    t.ideas().stream().map(i -> new Item(i.id(), i.label(), i.hint(), i.mode())).toList(),
                    t.forms().stream().map(f -> new FormView(f.id(), f.label(), f.description(), f.stanzas(),
                            f.stanza(), f.meter(), f.rhyme())).toList());
        }
    }

    /** Uma forma de poema sem a regra para a IA: o app confere versos, estrofes, métrica e rimas sozinho. */
    record FormView(String id, Map<String, String> label, Map<String, String> description, List<Integer> stanzas,
                    int stanza, List<Integer> meter, List<String> rhyme) {
    }

    /** @param mode só nas ideias: ideas ou questions */
    record Item(String id, Map<String, String> label, Map<String, String> hint, String mode) {
    }
}
