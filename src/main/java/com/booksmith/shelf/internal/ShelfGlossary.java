package com.booksmith.shelf.internal;

import com.booksmith.universe.api.Universes;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Glossário sem spoilers da obra na Estante: os personagens e lugares do universo que aparecem no texto publicado,
 * cada um com o capítulo em que aparece pela primeira vez e a frase dessa primeira aparição. O leitor vê só os que
 * já apareceram até o capítulo em que está; nada vem das fichas do autor (que podem contar o fim). O autor esconde o
 * que quiser no painel de publicação.
 */
@Service
public class ShelfGlossary {

    /** Tamanho da frase da primeira aparição. */
    static final int MAX_EXCERPT = 240;
    /** Nomes mais curtos que isto não entram na busca ("Al" acharia "Alto"). */
    static final int MIN_NAME = 3;

    private static final Pattern TAGS = Pattern.compile("<[^>]+>");
    private static final Pattern ENTITIES = Pattern.compile("&[a-zA-Z#0-9]+;");
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?…]");

    private final JdbcClient jdbc;
    private final Universes universes;

    ShelfGlossary(JdbcClient jdbc, Universes universes) {
        this.jdbc = jdbc;
        this.universes = universes;
    }

    /**
     * @param chapter o número do capítulo (1, 2, 3…) em que aparece pela primeira vez
     * @param kind    {@code character} ou {@code place}
     */
    public record Entry(UUID id, String kind, String name, int chapter, String chapterTitle, String excerpt) {
    }

    /** No painel do autor: todas, com {@code hidden}. */
    public record AuthorEntry(UUID id, String kind, String name, int chapter, String excerpt, boolean hidden) {
    }

    /** Onde o nome aparece primeiro: a posição do capítulo e a frase. */
    record FirstSeen(int position, String excerpt) {
    }

    /**
     * Refaz o glossário com o texto publicado agora. Quem o autor escondeu continua escondido; quem não aparece mais
     * sai.
     */
    @Transactional
    void rebuild(UUID workId, UUID universeId) {
        if (universeId == null) {
            jdbc.sql("delete from shelf.glossary where work_id = :work").param("work", workId).update();
            return;
        }
        record Published(int position, String text) {
        }
        List<Published> chapters = jdbc.sql("select position, html from shelf.chapters where work_id = :work order by position")
                .param("work", workId)
                .query((rs, n) -> new Published(rs.getInt(1), plain(rs.getString(2)))).list();
        List<UUID> found = new ArrayList<>();
        for (Universes.KnownEntity entity : universes.entities(universeId)) {
            List<String> names = new ArrayList<>();
            names.add(entity.name());
            names.addAll(entity.aliases() == null ? List.of() : entity.aliases());
            Optional<FirstSeen> first = Optional.empty();
            for (Published chapter : chapters) {
                first = firstSeen(chapter.text(), names).map(excerpt -> new FirstSeen(chapter.position(), excerpt));
                if (first.isPresent()) {
                    break;
                }
            }
            if (first.isEmpty()) {
                continue;
            }
            found.add(entity.id());
            jdbc.sql("""
                            insert into shelf.glossary (work_id, entity_id, kind, name, first_position, excerpt)
                            values (:work, :entity, :kind, :name, :position, :excerpt)
                            on conflict (work_id, entity_id) do update
                               set kind = excluded.kind, name = excluded.name, first_position = excluded.first_position,
                                   excerpt = excluded.excerpt
                            """)
                    .param("work", workId).param("entity", entity.id())
                    .param("kind", entity.kind().toLowerCase(Locale.ROOT)).param("name", entity.name())
                    .param("position", first.get().position()).param("excerpt", first.get().excerpt())
                    .update();
        }
        jdbc.sql("delete from shelf.glossary where work_id = :work and not (entity_id = any(:found))")
                .param("work", workId).param("found", found.toArray(UUID[]::new)).update();
    }

    /** A frase onde um dos nomes aparece primeiro no texto (palavra inteira, sem diferença de maiúscula). */
    static Optional<String> firstSeen(String text, List<String> names) {
        int best = -1;
        for (String name : names) {
            if (name == null || name.strip().length() < MIN_NAME) {
                continue;
            }
            Matcher m = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(name.strip()) + "(?![\\p{L}\\p{N}])",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
            if (m.find() && (best < 0 || m.start() < best)) {
                best = m.start();
            }
        }
        return best < 0 ? Optional.empty() : Optional.of(sentence(text, best));
    }

    /** A frase em volta da posição, cortada em {@link #MAX_EXCERPT}. */
    static String sentence(String text, int at) {
        int start = 0;
        Matcher before = SENTENCE_END.matcher(text);
        while (before.find() && before.end() <= at) {
            start = before.end();
        }
        Matcher after = SENTENCE_END.matcher(text);
        int end = after.find(at) ? after.end() : text.length();
        String sentence = text.substring(start, end).strip();
        return sentence.length() > MAX_EXCERPT ? sentence.substring(0, MAX_EXCERPT - 1).strip() + "…" : sentence;
    }

    static String plain(String html) {
        String text = TAGS.matcher(html == null ? "" : html).replaceAll(" ");
        text = ENTITIES.matcher(text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")).replaceAll(" ");
        return text.replaceAll("\\s+", " ").strip();
    }

    /** Os capítulos publicados numerados (1, 2, 3…) pela ordem no livro: os não publicados não contam. */
    private static final String NUMBERED = """
            with numbered as (select position, title, row_number() over (order by position) as number
                                from shelf.chapters where work_id = :work)
            """;

    /** O glossário do leitor: só quem já apareceu até o capítulo {@code upTo} (1, 2, 3…). */
    @Transactional(readOnly = true)
    public List<Entry> upTo(UUID workId, int upTo) {
        return jdbc.sql(NUMBERED + """
                        select g.entity_id, g.kind, g.name, n.number, n.title, g.excerpt
                          from shelf.glossary g join numbered n on n.position = g.first_position
                         where g.work_id = :work and not g.hidden and n.number <= :upTo
                         order by g.kind, lower(g.name)
                        """)
                .param("work", workId).param("upTo", upTo)
                .query((rs, n) -> new Entry(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getInt(4), rs.getString(5), rs.getString(6)))
                .list();
    }

    /** O painel do autor: todas as entradas, na ordem em que aparecem. */
    @Transactional(readOnly = true)
    public List<AuthorEntry> all(UUID workId) {
        return jdbc.sql(NUMBERED + """
                        select g.entity_id, g.kind, g.name, n.number, g.excerpt, g.hidden
                          from shelf.glossary g join numbered n on n.position = g.first_position
                         where g.work_id = :work order by n.number, lower(g.name)
                        """)
                .param("work", workId)
                .query((rs, n) -> new AuthorEntry(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getInt(4), rs.getString(5), rs.getBoolean(6)))
                .list();
    }

    /** Mostra ou esconde uma entrada (o autor decide o que é spoiler). */
    @Transactional
    public void setHidden(UUID workId, UUID entityId, boolean hidden) {
        jdbc.sql("update shelf.glossary set hidden = :hidden where work_id = :work and entity_id = :entity")
                .param("hidden", hidden).param("work", workId).param("entity", entityId).update();
    }
}
