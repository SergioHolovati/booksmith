package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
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

    /** O que buscar: o texto e as opções. */
    public record Query(String text, boolean matchCase, boolean wholeWord) {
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

    @Transactional
    public List<Replaced> replace(UUID ownerId, UUID bookId, Query query, String replacement,
                                  Collection<UUID> chapterIds) {
        bookService.require(ownerId, bookId);
        String with = replacement == null ? "" : replacement;
        if (with.length() > MAX_QUERY) {
            throw ApiException.unprocessable("replace_too_long", "O texto novo pode ter até 100 caracteres.");
        }
        Pattern pattern = pattern(query);
        String label = versionLabel(query.text(), with);
        List<Replaced> done = new ArrayList<>();
        for (Chapter chapter : chapters(bookId, chapterIds)) {
            JsonNode content = readContent(chapter);
            Counter counter = new Counter();
            walk(content, pattern, with, query.matchCase(), counter);
            if (counter.text > 0) {
                Chapter saved = chapterService.applyReplacement(ownerId, chapter, content, label);
                done.add(new Replaced(saved.getId(), saved.getTitle(), counter.text, saved.getVersion()));
            }
        }
        return done;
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

    static Pattern pattern(Query query) {
        String text = query == null || query.text() == null ? "" : query.text();
        if (text.isBlank()) {
            throw ApiException.unprocessable("search_empty", "Digite o que procurar.");
        }
        if (text.length() > MAX_QUERY) {
            throw ApiException.unprocessable("search_too_long", "A busca pode ter até 100 caracteres.");
        }
        String regex = Pattern.quote(text);
        if (query.wholeWord()) {
            regex = "(?<![\\p{L}\\p{N}])" + regex + "(?![\\p{L}\\p{N}])";
        }
        return query.matchCase() ? Pattern.compile(regex)
                : Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static int count(Pattern pattern, String text) {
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
