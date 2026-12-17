package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.universe.api.Universes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Agrupamentos (V87): o livro nasce avulso, com o caderno dele (fichas, notas, imagens). Ele pode virar um universo,
 * uma série ou uma coleção, entrar num agrupamento que já existe ou sair de um, sem perder nada.
 */
@Service
@RequiredArgsConstructor
public class BookGroupService {

    static final String BOOK = "book";
    static final Set<String> GROUP_KINDS = Set.of("universe", "series", "collection");

    private final BookRepository bookRepository;
    private final ChapterRepository chapterRepository;
    private final BookService bookService;
    private final Universes universes;
    private final JsonMapper jsonMapper;

    /**
     * Onde o livro está: o caderno ou o agrupamento, os outros livros dele e as fichas, marcando as que aparecem no
     * texto deste livro (o padrão de "levar junto" ao sair).
     */
    @Transactional(readOnly = true)
    public Group group(UUID ownerId, UUID bookId) {
        Book book = bookService.require(ownerId, bookId);
        UUID universeId = book.getUniverseId();
        String kind = universes.kindOf(ownerId, universeId);
        List<OtherBook> others = bookRepository
                .findAllByOwnerIdAndUniverseIdAndDeletedAtIsNullOrderByCreatedAtAsc(ownerId, universeId).stream()
                .filter(b -> !b.getId().equals(bookId))
                .map(b -> new OtherBook(b.getId(), b.getTitle()))
                .toList();
        List<Sheet> sheets = new ArrayList<>();
        if (!others.isEmpty()) {
            List<Chapter> chapters = chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId);
            for (Universes.KnownEntity entity : universes.entities(universeId)) {
                sheets.add(new Sheet(entity.id(), entity.kind(), entity.name(), appears(entity, chapters)));
            }
        }
        return new Group(universeId, kind, universes.nameOf(ownerId, universeId), others, sheets);
    }

    /**
     * Faz do livro um agrupamento novo ({@code universe}, {@code series} ou {@code collection}) com o nome dado. Se o
     * livro estava sozinho, o próprio caderno vira o agrupamento (nada muda de lugar). Se dividia um agrupamento com
     * outros livros, ele sai primeiro, levando as fichas escolhidas.
     */
    @Transactional
    public Group makeGroup(UUID ownerId, UUID bookId, String kind, String name, Collection<UUID> copySheets) {
        if (kind == null || !GROUP_KINDS.contains(kind)) {
            throw ApiException.unprocessable("universe_kind_invalid", "Escolha universo, série ou coleção.");
        }
        if (name == null || name.isBlank()) {
            throw ApiException.unprocessable("universe_invalid", "Dê um nome ao agrupamento.");
        }
        Book book = bookService.require(ownerId, bookId);
        if (sharedWithOthers(book)) {
            leave(ownerId, bookId, copySheets);
        }
        universes.regroup(ownerId, book.getUniverseId(), kind, name);
        return group(ownerId, bookId);
    }

    /** Entra num agrupamento que já existe (universo, série ou coleção), pela junção de {@link BookService}. */
    @Transactional
    public BookService.UniverseMove join(UUID ownerId, UUID bookId, UUID groupId) {
        if (BOOK.equals(universes.kindOf(ownerId, groupId))) {
            throw ApiException.unprocessable("group_is_book", "Esse é o caderno de outro livro, não um agrupamento.");
        }
        return bookService.moveToUniverse(ownerId, bookId, groupId);
    }

    /**
     * O livro volta a ser avulso. Sozinho no agrupamento, o agrupamento vira o caderno dele (nada se perde). Com
     * outros livros, ganha um caderno novo com cópias das fichas escolhidas; as menções do texto passam a apontar para
     * as cópias. Imagens já usadas pelo livro continuam valendo (são do mesmo dono).
     */
    @Transactional
    public Group leave(UUID ownerId, UUID bookId, Collection<UUID> copySheets) {
        Book book = bookService.require(ownerId, bookId);
        UUID current = book.getUniverseId();
        if (!sharedWithOthers(book)) {
            universes.regroup(ownerId, current, BOOK, book.getTitle());
            return group(ownerId, bookId);
        }
        UUID notebook = universes.createForBook(ownerId, book.getTitle());
        Map<UUID, UUID> copies = universes.copyEntities(ownerId, current, notebook,
                copySheets == null ? List.of() : copySheets);
        book.setUniverseId(notebook);
        remapMentions(bookId, copies);
        return group(ownerId, bookId);
    }

    private boolean sharedWithOthers(Book book) {
        return bookRepository.countByUniverseIdAndIdNotAndDeletedAtIsNull(book.getUniverseId(), book.getId()) > 0;
    }

    /** Troca, no documento de cada capítulo, o id de cada ficha pelo da cópia (as menções com "@"). */
    private void remapMentions(UUID bookId, Map<UUID, UUID> copies) {
        if (copies.isEmpty()) {
            return;
        }
        for (Chapter chapter : chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId)) {
            String content = chapter.getContent();
            String changed = content;
            for (Map.Entry<UUID, UUID> copy : copies.entrySet()) {
                changed = changed.replace(copy.getKey().toString(), copy.getValue().toString());
            }
            if (!changed.equals(content)) {
                chapter.applyDocument(ManuscriptDocument.parse(jsonMapper.readTree(changed), jsonMapper));
            }
        }
    }

    /** A ficha aparece no livro: mencionada com "@" ou com o nome (ou outro nome) escrito no texto. */
    static boolean appears(Universes.KnownEntity entity, List<Chapter> chapters) {
        String id = entity.id().toString();
        List<Pattern> names = new ArrayList<>();
        names.add(word(entity.name()));
        entity.aliases().forEach(alias -> names.add(word(alias)));
        for (Chapter chapter : chapters) {
            if (chapter.getContent() != null && chapter.getContent().contains(id)) {
                return true;
            }
            String text = chapter.getContentText() == null ? "" : chapter.getContentText().toLowerCase(Locale.ROOT);
            if (names.stream().anyMatch(p -> p != null && p.matcher(text).find())) {
                return true;
            }
        }
        return false;
    }

    private static Pattern word(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(name.strip().toLowerCase(Locale.ROOT))
                + "(?![\\p{L}\\p{N}])");
    }

    /** @param kind {@code book} (avulso), {@code universe}, {@code series} ou {@code collection} */
    public record Group(UUID universeId, String kind, String name, List<OtherBook> otherBooks, List<Sheet> sheets) {
    }

    public record OtherBook(UUID id, String title) {
    }

    /** @param appears a ficha aparece no texto deste livro (vem marcada para levar junto ao sair) */
    public record Sheet(UUID id, String kind, String name, boolean appears) {
    }
}
