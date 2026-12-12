package com.booksmith.shelf.internal;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Checagem de plágio ao publicar na Estante: cada capítulo publicado vira um conjunto de "impressões digitais"
 * (trechos de 8 palavras, sem acento, maiúscula nem pontuação, uma amostra de 1 em 4). Ao publicar, o capítulo é
 * comparado com as obras de outros autores: muito parecido recusa, parecido abre uma denúncia para a equipe olhar.
 * Só compara com o que está na Estante (livros de fora não entram).
 */
@Slf4j
@Component
class ShelfPlagiarism {

    /** Palavras de cada trecho comparado. */
    static final int SHINGLE = 8;
    /** Guarda 1 trecho em cada {@code SAMPLE} (pelo valor do hash): o índice fica pequeno e a comparação, igual. */
    static final int SAMPLE = 4;
    /** Capítulo com menos impressões que isto é curto demais para comparar (falso positivo em frases comuns). */
    static final int MIN_PRINTS = 12;
    /** A partir daqui, recusa a publicação. */
    static final double BLOCK = 0.30;
    /** A partir daqui, publica e abre denúncia de plágio para a equipe conferir. */
    static final double REVIEW = 0.10;
    /** Quem "denuncia" na verificação automática. */
    static final UUID AUTOMATIC = new UUID(0, 0);

    private static final Pattern TAGS = Pattern.compile("<[^>]+>");
    private static final Pattern ENTITIES = Pattern.compile("&[a-zA-Z#0-9]+;");
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final JdbcClient jdbc;

    ShelfPlagiarism(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A obra de outro autor mais parecida com o capítulo, e quanto (0 a 1) das impressões dele ela tem. */
    record Match(UUID workId, String slug, String title, double share) {
    }

    /** As impressões digitais de um texto (HTML ou texto puro), sem repetir. */
    static List<Long> fingerprints(String html) {
        String text = ENTITIES.matcher(TAGS.matcher(html == null ? "" : html).replaceAll(" ")).replaceAll(" ");
        String plain = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT);
        String[] words = NOT_WORD.matcher(plain).replaceAll(" ").strip().split(" ");
        Set<Long> prints = new LinkedHashSet<>();
        for (int i = 0; i + SHINGLE <= words.length; i++) {
            long hash = fnv(words, i);
            if (Math.floorMod(hash, SAMPLE) == 0) {
                prints.add(hash);
            }
        }
        return new ArrayList<>(prints);
    }

    /** FNV-1a de 64 bits sobre as palavras do trecho, separadas por espaço. */
    private static long fnv(String[] words, int from) {
        long hash = 0xcbf29ce484222325L;
        for (int i = from; i < from + SHINGLE; i++) {
            String word = i > from ? " " + words[i] : words[i];
            for (int c = 0; c < word.length(); c++) {
                hash ^= word.charAt(c);
                hash *= 0x100000001b3L;
            }
        }
        return hash;
    }

    /** A obra de outro autor (fora da moderação) que mais divide trechos com o capítulo; vazio se nenhuma. */
    Optional<Match> closest(UUID ownerId, UUID workId, List<Long> prints) {
        if (prints.size() < MIN_PRINTS) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        select w.id, w.slug, w.title, count(distinct p.hash) as hits
                          from shelf.chapter_prints p
                          join shelf.works w on w.id = p.work_id
                         where p.hash = any(:hashes) and w.owner_id <> :owner and w.id <> :work
                           and w.removed_at is null
                         group by w.id, w.slug, w.title
                         order by hits desc
                         limit 1
                        """)
                .param("hashes", prints.toArray(Long[]::new)).param("owner", ownerId).param("work", workId)
                .query((rs, n) -> new Match(rs.getObject("id", UUID.class), rs.getString("slug"),
                        rs.getString("title"), rs.getLong("hits") / (double) prints.size()))
                .optional();
    }

    /** Troca as impressões do capítulo publicado (a cada publicação ou republicação). */
    void index(UUID workId, UUID sourceChapterId, List<Long> prints) {
        jdbc.sql("delete from shelf.chapter_prints where work_id = :work and source_chapter_id = :source")
                .param("work", workId).param("source", sourceChapterId).update();
        if (prints.isEmpty()) {
            return;
        }
        jdbc.sql("""
                        insert into shelf.chapter_prints (work_id, source_chapter_id, hash)
                        select :work, :source, unnest(:hashes)
                        on conflict do nothing
                        """)
                .param("work", workId).param("source", sourceChapterId).param("hashes", prints.toArray(Long[]::new))
                .update();
    }

    /** Parecido mas abaixo da recusa: a equipe recebe uma denúncia de plágio da verificação automática. */
    void report(UUID workId, String chapterTitle, Match match) {
        jdbc.sql("""
                        insert into shelf.reports (id, target_type, target_id, reporter_id, reason, details)
                        values (:id, 'work', :work, :automatic, 'plagiarism', :details)
                        on conflict (target_type, target_id, reporter_id) do update
                           set reason = 'plagiarism', details = excluded.details, status = 'open', created_at = now(),
                               resolved_at = null, resolved_by = null
                        """)
                .param("id", UUID.randomUUID()).param("work", workId).param("automatic", AUTOMATIC)
                .param("details", "Verificação automática: o capítulo \"%s\" tem %d%% dos trechos iguais aos da obra \"%s\" (/estante/obra/%s)."
                        .formatted(chapterTitle, Math.round(match.share() * 100), match.title(), match.slug()))
                .update();
        log.info("Plágio: possível semelhança para revisão, workId {} x {} ({}%)", workId, match.workId(),
                Math.round(match.share() * 100));
    }

    /** As obras publicadas antes da checagem existir ganham as impressões ao subir o servidor (uma vez). */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void indexOldChapters() {
        record Pending(UUID workId, UUID source, String html) {
        }
        List<Pending> pending = jdbc.sql("""
                        select c.work_id, c.source_chapter_id, c.html from shelf.chapters c
                         where not exists (select 1 from shelf.chapter_prints p
                                            where p.work_id = c.work_id and p.source_chapter_id = c.source_chapter_id)
                         limit 2000
                        """)
                .query((rs, n) -> new Pending(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3)))
                .list();
        pending.forEach(p -> index(p.workId(), p.source(), fingerprints(p.html())));
        if (!pending.isEmpty()) {
            log.info("Plágio: impressões criadas para {} capítulos já publicados", pending.size());
        }
    }
}
