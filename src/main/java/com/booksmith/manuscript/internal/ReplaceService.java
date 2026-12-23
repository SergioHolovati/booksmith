package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.booksmith.universe.api.Universes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Buscar e trocar no livro todo ou em alguns capítulos (trocar o nome de um personagem, por exemplo).
 *
 * <p>Procura no texto dos parágrafos, títulos de seção, citações e listas (os nós de texto do documento). As
 * menções com "@" ficam de fora e são contadas à parte: o nome delas vem da ficha (trocar o nome na ficha troca
 * todas). Antes de trocar, cada capítulo mudado ganha uma versão no histórico ("Antes de trocar …"), e é por ela
 * que se desfaz. Sem diferenciar maiúsculas, a troca acompanha a primeira letra ("Lia" vira "Ana", "LIA" vira
 * "ANA").
 *
 * <p>Para trocar o nome de um personagem: sem diferenciar acentos, "Sergio" acha também "Sérgio" e "SÉRGIO"; a
 * busca mostra como o nome foi escrito em cada forma e o que há fora do texto (títulos dos capítulos, sinopse e
 * notas), que também pode ser trocado. Com uma ficha escolhida, cada ocorrência no texto vira uma menção "@"
 * ligada a ela: daí em diante, trocar o nome na ficha troca no livro todo.
 */
@Service
@RequiredArgsConstructor
public class ReplaceService {

    static final int MAX_QUERY = 100;
    static final int SNIPPETS = 3;
    private static final int SNIPPET_CONTEXT = 40;
    private static final String TEXT = "text";
    private static final String CONTENT = "content";

    private final BookService bookService;
    private final ChapterRepository chapterRepository;
    private final ChapterService chapterService;
    private final JsonMapper jsonMapper;
    private final ChapterNoteRepository chapterNotes;
    private final BookNoteService bookNotes;
    private final Universes universes;

    /** O que buscar: o texto e as opções. {@code ignoreAccents}: "Sergio" acha "Sérgio". */
    public record Query(String text, boolean matchCase, boolean wholeWord, boolean ignoreAccents) {

        public Query(String text, boolean matchCase, boolean wholeWord) {
            this(text, matchCase, wholeWord, false);
        }
    }

    /** A ficha a que as ocorrências ficam ligadas, como menção "@". */
    public record Link(UUID id, String kind) {
    }

    /** Como o texto aparece escrito ("Sérgio", "SERGIO") e quantas vezes, no texto e fora dele. */
    public record Form(String text, int count) {
    }

    /**
     * Onde mais aparece, fora do texto dos capítulos.
     *
     * @param kind {@code title} (título do capítulo), {@code synopsis}, {@code note} (nota do livro) ou
     *             {@code chapter-note} (nota de um trecho do capítulo)
     */
    public record Extra(String kind, UUID id, String label, int count) {
    }

    /** As formas achadas e o que há fora do texto. */
    public record Overview(List<Form> forms, List<Extra> extras) {
    }

    /** Um capítulo com ocorrências: quantas no texto, quantas em menções "@" (não trocadas) e alguns trechos. */
    public record ChapterHits(UUID chapterId, String title, int position, int count, int mentions,
                              List<String> snippets) {
    }

    /** Quantas trocas em cada capítulo mudado. */
    public record Replaced(UUID chapterId, String title, int count, long version) {
    }

    @Transactional(readOnly = true)
    public List<ChapterHits> search(UUID ownerId, UUID bookId, Query query, Collection<UUID> chapterIds) {
        bookService.require(ownerId, bookId);
        Pattern pattern = pattern(query);
        List<ChapterHits> hits = new ArrayList<>();
        for (Chapter chapter : chapters(bookId, chapterIds)) {
            Counter counter = new Counter();
            walk(readContent(chapter), pattern, null, query.matchCase(), counter);
            if (counter.text > 0 || counter.mentions > 0) {
                hits.add(new ChapterHits(chapter.getId(), chapter.getTitle(), chapter.getPosition(), counter.text,
                        counter.mentions, snippets(chapter.getContentText(), pattern)));
            }
        }
        return hits;
    }

    /** As formas achadas (no texto e fora dele) e onde mais aparece: títulos, sinopse e notas. */
    @Transactional(readOnly = true)
    public Overview overview(UUID ownerId, UUID bookId, Query query, Collection<UUID> chapterIds) {
        Book book = bookService.require(ownerId, bookId);
        Pattern pattern = pattern(query);
        Map<String, Integer> forms = new LinkedHashMap<>();
        List<Chapter> chapters = chapters(bookId, chapterIds);
        for (Chapter chapter : chapters) {
            forms(pattern, chapter.getContentText(), forms);
        }
        List<Extra> extras = new ArrayList<>();
        for (Extra extra : extraTexts(book, chapters, chapterIds)) {
            int found = count(pattern, extra.label());
            if (found > 0) {
                forms(pattern, extra.label(), forms);
                extras.add(new Extra(extra.kind(), extra.id(), preview(extra.label(), pattern), found));
            }
        }
        List<Form> list = forms.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(e -> new Form(e.getKey(), e.getValue())).toList();
        return new Overview(list, extras);
    }

    @Transactional
    public List<Replaced> replace(UUID ownerId, UUID bookId, Query query, String replacement,
                                  Collection<UUID> chapterIds) {
        return replace(ownerId, bookId, query, replacement, chapterIds, false, false, null);
    }

    /**
     * @param extras    também nos títulos e nas notas dos capítulos escolhidos
     * @param bookTexts com {@code extras}, também na sinopse e nas notas do livro (a busca foi no livro todo)
     * @param link   a ficha: no texto, cada ocorrência vira uma menção "@" a ela, com o nome novo (ou o da ficha)
     */
    @Transactional
    public List<Replaced> replace(UUID ownerId, UUID bookId, Query query, String replacement,
                                  Collection<UUID> chapterIds, boolean extras, boolean bookTexts, Link link) {
        Book book = bookService.require(ownerId, bookId);
        String with = replacement == null ? "" : replacement;
        if (with.length() > MAX_QUERY) {
            throw ApiException.unprocessable("replace_too_long", "O texto novo pode ter até 100 caracteres.");
        }
        ObjectNode mention = link == null ? null : mentionNode(book, link, with);
        if (mention != null && with.isBlank()) {
            with = mention.path("attrs").path("label").asString("");
        }
        Pattern pattern = pattern(query);
        String label = versionLabel(query.text(), with);
        List<Replaced> done = new ArrayList<>();
        List<Chapter> chapters = chapters(bookId, chapterIds);
        for (Chapter chapter : chapters) {
            JsonNode content = readContent(chapter);
            Counter counter = new Counter();
            if (mention == null) {
                walk(content, pattern, with, query.matchCase(), counter);
            } else {
                link(content, pattern, mention, counter);
            }
            if (counter.text > 0) {
                Chapter saved = chapterService.applyReplacement(ownerId, chapter, content, label);
                done.add(new Replaced(saved.getId(), saved.getTitle(), counter.text, saved.getVersion()));
            }
        }
        if (extras) {
            replaceExtras(ownerId, book, chapters, bookTexts, pattern, with, query.matchCase());
        }
        return done;
    }

    /** A menção à ficha do universo do livro: o id e o tipo vêm da ficha; o nome, do texto novo ou da ficha. */
    private ObjectNode mentionNode(Book book, Link link, String with) {
        if (book.getUniverseId() == null || link.id() == null) {
            throw ApiException.unprocessable("replace_link_invalid", "Escolha uma ficha do universo deste livro.");
        }
        Universes.KnownEntity entity = universes.entities(book.getUniverseId()).stream()
                .filter(e -> e.id().equals(link.id())).findFirst()
                .orElseThrow(() -> ApiException.unprocessable("replace_link_invalid",
                        "Escolha uma ficha do universo deste livro."));
        String name = with.isBlank() ? entity.name() : with.strip();
        ObjectNode node = jsonMapper.createObjectNode();
        node.put("type", ManuscriptDocument.MENTION);
        ObjectNode attrs = node.putObject("attrs");
        attrs.put("id", entity.id().toString());
        attrs.put("kind", "character".equals(entity.kind()) || "place".equals(entity.kind()) ? entity.kind() : "lore");
        attrs.put("label", name);
        return node;
    }

    /** Os textos de fora: títulos e notas dos capítulos escolhidos; a sinopse e as notas do livro no livro todo. */
    private List<Extra> extraTexts(Book book, List<Chapter> chapters, Collection<UUID> chapterIds) {
        List<Extra> texts = new ArrayList<>();
        boolean wholeBook = chapterIds == null || chapterIds.isEmpty();
        for (Chapter chapter : chapters) {
            if (chapter.getTitle() != null) {
                texts.add(new Extra("title", chapter.getId(), chapter.getTitle(), 0));
            }
        }
        if (wholeBook && book.getSynopsis() != null) {
            texts.add(new Extra("synopsis", book.getId(), book.getSynopsis(), 0));
        }
        if (wholeBook) {
            for (BookNoteService.Note note : bookNotes.list(book.getOwnerId(), book.getId())) {
                String text = (note.title() == null ? "" : note.title() + "\n") + (note.body() == null ? "" : note.body());
                texts.add(new Extra("note", note.id(), text, 0));
            }
        }
        for (Chapter chapter : chapters) {
            for (ChapterNote note : chapterNotes.findAllByChapterIdOrderByCreatedAtAsc(chapter.getId())) {
                String text = (note.getQuote() == null ? "" : note.getQuote() + "\n") + note.getBody();
                texts.add(new Extra("chapter-note", note.getId(), text, 0));
            }
        }
        return texts;
    }

    private void replaceExtras(UUID ownerId, Book book, List<Chapter> chapters, boolean wholeBook,
                               Pattern pattern, String with, boolean matchCase) {
        for (Chapter chapter : chapters) {
            String title = chapter.getTitle();
            if (title != null && count(pattern, title) > 0) {
                String changed = replaceAll(pattern, title, with, matchCase).strip();
                if (!changed.isEmpty()) {
                    chapterService.rename(ownerId, chapter.getId(), changed);
                }
            }
            for (ChapterNote note : chapterNotes.findAllByChapterIdOrderByCreatedAtAsc(chapter.getId())) {
                if (count(pattern, note.getBody()) > 0 || note.getQuote() != null && count(pattern, note.getQuote()) > 0) {
                    String body = replaceAll(pattern, note.getBody(), with, matchCase);
                    note.setBody(body.isBlank() ? note.getBody() : body);
                    if (note.getQuote() != null) {
                        note.setQuote(replaceAll(pattern, note.getQuote(), with, matchCase));
                    }
                    chapterNotes.save(note);
                }
            }
        }
        if (!wholeBook) {
            return;
        }
        if (book.getSynopsis() != null && count(pattern, book.getSynopsis()) > 0) {
            bookService.replaceSynopsis(ownerId, book.getId(), replaceAll(pattern, book.getSynopsis(), with, matchCase));
        }
        for (BookNoteService.Note note : bookNotes.list(ownerId, book.getId())) {
            String title = note.title();
            String body = note.body();
            boolean inTitle = title != null && count(pattern, title) > 0;
            boolean inBody = body != null && count(pattern, body) > 0;
            if (inTitle || inBody) {
                String newTitle = inTitle ? replaceAll(pattern, title, with, matchCase) : null;
                String newBody = inBody ? replaceAll(pattern, body, with, matchCase) : null;
                bookNotes.update(ownerId, note.id(), newTitle == null || newTitle.isBlank() ? null : newTitle,
                        newBody == null || newBody.isBlank() ? null : newBody, null);
            }
        }
    }

    /** Soma cada forma achada ("Sérgio", "SERGIO") no texto. */
    private static void forms(Pattern pattern, String text, Map<String, Integer> forms) {
        if (text == null) {
            return;
        }
        Matcher m = pattern.matcher(text);
        while (m.find() && forms.size() < 50) {
            forms.merge(m.group(), 1, Integer::sum);
        }
    }

    /** O começo do texto de fora, em volta da primeira ocorrência. */
    private static String preview(String text, Pattern pattern) {
        List<String> pieces = snippets(text, pattern);
        return pieces.isEmpty() ? text : pieces.getFirst();
    }

    // ===== Por dentro =====

    private List<Chapter> chapters(UUID bookId, Collection<UUID> chapterIds) {
        List<Chapter> all = chapterRepository.findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(bookId);
        if (chapterIds == null || chapterIds.isEmpty()) {
            return all;
        }
        return all.stream().filter(c -> chapterIds.contains(c.getId())).toList();
    }

    private JsonNode readContent(Chapter chapter) {
        return jsonMapper.readTree(chapter.getContent());
    }

    /** Conta (e, com {@code replacement}, troca) nos nós de texto; nas menções só conta. */
    private static void walk(JsonNode node, Pattern pattern, String replacement, boolean matchCase, Counter counter) {
        if (node == null || !node.isObject()) {
            return;
        }
        String type = node.path("type").asString("");
        if (ManuscriptDocument.MENTION.equals(type)) {
            counter.mentions += count(pattern, node.path("attrs").path("label").asString(""));
            return;
        }
        if (TEXT.equals(type) && node.has(TEXT)) {
            String text = node.get(TEXT).asString("");
            int found = count(pattern, text);
            counter.text += found;
            if (found > 0 && replacement != null) {
                String changed = replaceAll(pattern, text, replacement, matchCase);
                if (changed.isEmpty()) {
                    // Nó de texto vazio é inválido no documento: um espaço no lugar não muda o sentido
                    changed = " ";
                }
                ((ObjectNode) node).put(TEXT, changed);
            }
            return;
        }
        JsonNode children = node.get(CONTENT);
        if (children != null && children.isArray()) {
            for (JsonNode child : children) {
                walk(child, pattern, replacement, matchCase, counter);
            }
        }
    }

    /**
     * Troca as ocorrências nos nós de texto por menções à ficha: o nó de texto se divide em pedaços (com as mesmas
     * marcas) e menções. As menções que já existem ficam como estão (só contam).
     */
    private static void link(JsonNode node, Pattern pattern, ObjectNode mention, Counter counter) {
        if (node == null || !node.isObject()) {
            return;
        }
        String type = node.path("type").asString("");
        if (ManuscriptDocument.MENTION.equals(type)) {
            counter.mentions += count(pattern, node.path("attrs").path("label").asString(""));
            return;
        }
        JsonNode children = node.get(CONTENT);
        if (children == null || !children.isArray()) {
            return;
        }
        ArrayNode rebuilt = ((ObjectNode) node).arrayNode();
        boolean changed = false;
        for (JsonNode child : children) {
            if (TEXT.equals(child.path("type").asString("")) && child.has(TEXT)) {
                String text = child.get(TEXT).asString("");
                Matcher m = pattern.matcher(text);
                int from = 0;
                boolean found = false;
                while (m.find()) {
                    found = true;
                    counter.text++;
                    if (m.start() > from) {
                        rebuilt.add(piece(child, text.substring(from, m.start())));
                    }
                    rebuilt.add(mention.deepCopy());
                    from = m.end();
                }
                if (!found) {
                    rebuilt.add(child);
                    continue;
                }
                changed = true;
                if (from < text.length()) {
                    rebuilt.add(piece(child, text.substring(from)));
                }
            } else {
                link(child, pattern, mention, counter);
                rebuilt.add(child);
            }
        }
        if (changed) {
            ((ObjectNode) node).set(CONTENT, rebuilt);
        }
    }

    /** Um pedaço do nó de texto, com as mesmas marcas (negrito, itálico). */
    private static ObjectNode piece(JsonNode original, String text) {
        ObjectNode copy = ((ObjectNode) original).deepCopy();
        copy.put(TEXT, text);
        return copy;
    }

    static Pattern pattern(Query query) {
        String text = query == null || query.text() == null ? "" : query.text();
        if (text.isBlank()) {
            throw ApiException.unprocessable("search_empty", "Digite o que procurar.");
        }
        if (text.length() > MAX_QUERY) {
            throw ApiException.unprocessable("search_too_long", "A busca pode ter até 100 caracteres.");
        }
        String regex = query.ignoreAccents() ? accentless(text) : Pattern.quote(text);
        if (query.wholeWord()) {
            regex = "(?<![\\p{L}\\p{N}])" + regex + "(?![\\p{L}\\p{N}])";
        }
        return query.matchCase() ? Pattern.compile(regex)
                : Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** As letras e as versões com acento de cada uma (minúsculas; a maiúscula vem do mesmo jeito). */
    private static final Map<Character, String> ACCENTS = Map.of(
            'a', "aáàâãäå", 'e', "eéèêë", 'i', "iíìîï", 'o', "oóòôõö", 'u', "uúùûü", 'c', "cç", 'n', "nñ",
            'y', "yýÿ");

    /** "Sergio" → "S[eéèêë]rg[iíìîï][oóòôõö]": cada letra aceita as versões com acento, na mesma caixa. */
    static String accentless(String text) {
        String plain = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        StringBuilder out = new StringBuilder();
        plain.codePoints().forEach(cp -> {
            String variants = cp < 0x10000 ? ACCENTS.get(Character.toLowerCase((char) cp)) : null;
            if (variants == null) {
                out.append(Pattern.quote(new String(Character.toChars(cp))));
            } else {
                out.append('[').append(Character.isUpperCase(cp) ? variants.toUpperCase(Locale.ROOT) : variants)
                        .append(']');
            }
        });
        return out.toString();
    }

    private static int count(Pattern pattern, String text) {
        if (text == null) {
            return 0;
        }
        Matcher m = pattern.matcher(text);
        int n = 0;
        while (m.find()) {
            n++;
        }
        return n;
    }

    static String replaceAll(Pattern pattern, String text, String replacement, boolean matchCase) {
        Matcher m = pattern.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(matchCase ? replacement : followCase(m.group(), replacement)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** "LIA" → "ANA", "Lia" → "Ana"; o resto fica como foi digitado. */
    static String followCase(String found, String replacement) {
        if (replacement.isEmpty() || found.isEmpty()) {
            return replacement;
        }
        boolean hasLetter = found.chars().anyMatch(Character::isLetter);
        if (hasLetter && found.length() > 1 && found.equals(found.toUpperCase(Locale.ROOT))
                && !found.equals(found.toLowerCase(Locale.ROOT))) {
            return replacement.toUpperCase(Locale.ROOT);
        }
        if (Character.isUpperCase(found.codePointAt(0)) && Character.isLowerCase(replacement.codePointAt(0))) {
            return replacement.substring(0, 1).toUpperCase(Locale.ROOT) + replacement.substring(1);
        }
        return replacement;
    }

    private static List<String> snippets(String plain, Pattern pattern) {
        List<String> out = new ArrayList<>();
        if (plain == null) {
            return out;
        }
        Matcher m = pattern.matcher(plain);
        while (out.size() < SNIPPETS && m.find()) {
            int from = Math.max(0, m.start() - SNIPPET_CONTEXT);
            int to = Math.min(plain.length(), m.end() + SNIPPET_CONTEXT);
            String piece = plain.substring(from, to).replaceAll("\\s+", " ").trim();
            out.add((from > 0 ? "…" : "") + piece + (to < plain.length() ? "…" : ""));
        }
        return out;
    }

    private static String versionLabel(String find, String with) {
        String label = "Antes de trocar \"" + find + "\" por \"" + with + "\"";
        return label.length() > 120 ? label.substring(0, 119) + "…" : label;
    }

    private static final class Counter {
        int text;
        int mentions;
    }
}
