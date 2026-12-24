package com.booksmith.shelf.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.common.time.RunAlone;
import com.booksmith.manuscript.api.Manuscripts;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Agendamento de capítulos na Estante (24/12/2026): o autor escolhe a data e a hora de cada capítulo ainda não
 * publicado; na hora, a tarefa publica o capítulo como estiver no editor, pelo mesmo caminho da publicação à mão
 * ({@link ShelfPublishing#release}): moderação, plágio, classificação e o aviso aos seguidores. Até lá o capítulo não
 * existe em {@code shelf.chapters}, então nenhuma leitura o encontra; o leitor vê só a data do próximo.
 *
 * <p>Recusa na hora marcada (capítulo vazio, conteúdo recusado…) vira falha com o motivo, que o autor vê no painel e
 * recebe por e-mail. Falha passageira tenta de novo no minuto seguinte, até {@value #MAX_ATTEMPTS} vezes.
 */
@Slf4j
@Service
public class ShelfSchedule {

    static final int MAX_ITEMS = 100;
    static final Duration MIN_AHEAD = Duration.ofMinutes(5);
    static final Duration MAX_AHEAD = Duration.ofDays(400);
    static final int MAX_ATTEMPTS = 5;
    /** Obras por rodada da tarefa (as outras ficam para o minuto seguinte). */
    static final int WORKS_PER_RUN = 50;

    private final JdbcClient jdbc;
    private final Manuscripts manuscripts;
    private final ShelfPublishing publishing;
    private final ShelfNotifier notifier;
    private final Clock clock;
    private RunAlone runAlone;

    ShelfSchedule(JdbcClient jdbc, Manuscripts manuscripts, ShelfPublishing publishing, ShelfNotifier notifier,
                  Clock clock) {
        this.jdbc = jdbc;
        this.manuscripts = manuscripts;
        this.publishing = publishing;
        this.notifier = notifier;
        this.clock = clock;
    }

    @Autowired(required = false)
    void setRunAlone(RunAlone runAlone) {
        this.runAlone = runAlone;
    }

    /** Um capítulo na agenda. {@code failedDetail}: por que não saiu na hora (nulo enquanto espera). */
    public record Item(UUID chapterId, int position, String title, Instant releaseAt, String failedCode,
                       String failedDetail) {
    }

    /** O que o autor manda: capítulo e hora (a lista inteira substitui a agenda). */
    public record Entry(UUID chapterId, Instant releaseAt) {
    }

    @Transactional(readOnly = true)
    public List<Item> list(UUID ownerId, UUID bookId) {
        Map<UUID, Manuscripts.ChapterPlan> chapters = chapters(ownerId, bookId);
        UUID workId = publishing.ownedWorkId(ownerId, bookId);
        return rows(workId).stream()
                .filter(r -> chapters.containsKey(r.chapterId()))
                .map(r -> {
                    Manuscripts.ChapterPlan c = chapters.get(r.chapterId());
                    return new Item(r.chapterId(), c.position(), ShelfRules.chapterTitle(c.title(), c.position()),
                            r.releaseAt(), r.failedCode(), r.failedDetail());
                })
                .toList();
    }

    /**
     * Troca a agenda inteira. Só capítulos deste livro que ainda não estão na Estante, de 5 minutos a 400 dias à frente.
     * A obra precisa já estar na Estante (o primeiro capítulo sai à mão, com a ficha).
     */
    @Transactional
    public List<Item> replace(UUID ownerId, UUID bookId, List<Entry> entries) {
        Map<UUID, Manuscripts.ChapterPlan> chapters = chapters(ownerId, bookId);
        UUID workId = publishing.ownedWorkId(ownerId, bookId);
        List<Entry> wanted = entries == null ? List.of() : entries;
        if (wanted.size() > MAX_ITEMS) {
            throw ApiException.unprocessable("shelf_schedule_too_many",
                    "A agenda aceita até %d capítulos.".formatted(MAX_ITEMS)).withArgs(MAX_ITEMS);
        }
        Instant now = Instant.now(clock);
        Map<UUID, Instant> clean = new LinkedHashMap<>();
        for (Entry entry : wanted) {
            if (entry == null || entry.chapterId() == null || !chapters.containsKey(entry.chapterId())) {
                throw ApiException.unprocessable("shelf_unknown_chapter", "Um dos capítulos não é deste livro.");
            }
            Instant at = entry.releaseAt();
            if (at == null || at.isBefore(now.plus(MIN_AHEAD)) || at.isAfter(now.plus(MAX_AHEAD))) {
                throw ApiException.unprocessable("shelf_schedule_time",
                        "Escolha uma data de pelo menos 5 minutos a partir de agora e até 400 dias à frente.");
            }
            if (clean.put(entry.chapterId(), at) != null) {
                throw ApiException.unprocessable("shelf_schedule_repeated", "Um capítulo apareceu duas vezes na agenda.");
            }
        }
        if (!clean.isEmpty()) {
            Set<UUID> published = new HashSet<>(jdbc.sql(
                            "select source_chapter_id from shelf.chapters where work_id = :work")
                    .param("work", workId).query(UUID.class).list());
            if (clean.keySet().stream().anyMatch(published::contains)) {
                throw ApiException.unprocessable("shelf_schedule_published",
                        "Um dos capítulos já está na Estante: só capítulos ainda não publicados entram na agenda.");
            }
        }
        jdbc.sql("delete from shelf.scheduled_chapters where work_id = :work").param("work", workId).update();
        clean.forEach((chapterId, at) -> jdbc.sql("""
                        insert into shelf.scheduled_chapters (work_id, source_chapter_id, release_at)
                        values (:work, :chapter, :at)
                        """)
                .param("work", workId).param("chapter", chapterId).param("at", Timestamp.from(at)).update());
        log.info("Agenda da Estante: workId {} com {} capítulos", workId, clean.size());
        return list(ownerId, bookId);
    }

    @Transactional
    public List<Item> cancel(UUID ownerId, UUID bookId, UUID chapterId) {
        UUID workId = publishing.ownedWorkId(ownerId, bookId);
        jdbc.sql("delete from shelf.scheduled_chapters where work_id = :work and source_chapter_id = :chapter")
                .param("work", workId).param("chapter", chapterId).update();
        return list(ownerId, bookId);
    }

    /** De minuto em minuto: publica o que chegou a hora. */
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    public void releaseDue() {
        RunAlone.run(runAlone, "estante-agenda", Duration.ofMinutes(5), this::releaseDueHere);
    }

    void releaseDueHere() {
        Timestamp now = Timestamp.from(Instant.now(clock));
        List<Due> due = jdbc.sql("""
                        select w.id as work_id, w.book_id, w.owner_id, w.title,
                               array_agg(s.source_chapter_id order by s.release_at) as chapters
                          from shelf.scheduled_chapters s
                          join shelf.works w on w.id = s.work_id
                         where s.release_at <= :now and s.failed_at is null and w.removed_at is null
                         group by w.id, w.book_id, w.owner_id, w.title
                         order by min(s.release_at)
                         limit :limit
                        """)
                .param("now", now).param("limit", WORKS_PER_RUN)
                .query((rs, n) -> new Due(rs.getObject("work_id", UUID.class), rs.getObject("book_id", UUID.class),
                        rs.getObject("owner_id", UUID.class), rs.getString("title"),
                        List.of((UUID[]) rs.getArray("chapters").getArray())))
                .list();
        for (Due work : due) {
            release(work);
        }
    }

    void release(Due work) {
        try {
            publishing.release(work.ownerId(), work.bookId(), work.chapters());
            log.info("Agenda: {} capítulos publicados na obra {}", work.chapters().size(), work.workId());
        } catch (ApiException e) {
            fail(work, e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Agenda: a obra {} não publicou agora ({}); tenta de novo", work.workId(), e.getMessage());
            List<Integer> attempts = jdbc.sql("""
                            update shelf.scheduled_chapters set attempts = attempts + 1
                             where work_id = :work and source_chapter_id in (:chapters) and failed_at is null
                            returning attempts
                            """)
                    .param("work", work.workId()).param("chapters", work.chapters()).query(Integer.class).list();
            if (attempts.stream().anyMatch(a -> a >= MAX_ATTEMPTS)) {
                fail(work, "shelf_schedule_error", "A publicação não saiu depois de várias tentativas. Tente de novo.");
            }
        }
    }

    private void fail(Due work, String code, String detail) {
        jdbc.sql("""
                        update shelf.scheduled_chapters
                           set failed_code = :code, failed_detail = :detail, failed_at = now()
                         where work_id = :work and source_chapter_id in (:chapters) and failed_at is null
                        """)
                .param("code", code).param("detail", detail == null ? null : detail.substring(0, Math.min(500, detail.length())))
                .param("work", work.workId()).param("chapters", work.chapters()).update();
        log.info("Agenda: a obra {} não publicou na hora ({})", work.workId(), code);
        notifier.scheduleFailed(work.ownerId(), work.bookId(), work.title(), detail);
    }

    private Map<UUID, Manuscripts.ChapterPlan> chapters(UUID ownerId, UUID bookId) {
        Map<UUID, Manuscripts.ChapterPlan> chapters = new LinkedHashMap<>();
        for (Manuscripts.ChapterPlan c : manuscripts.plans(ownerId, bookId)) {
            chapters.put(c.chapterId(), c);
        }
        return chapters;
    }

    private List<Row> rows(UUID workId) {
        return new ArrayList<>(jdbc.sql("""
                        select source_chapter_id, release_at, failed_code, failed_detail
                          from shelf.scheduled_chapters where work_id = :work order by release_at
                        """)
                .param("work", workId)
                .query((rs, n) -> new Row(rs.getObject("source_chapter_id", UUID.class),
                        rs.getTimestamp("release_at").toInstant(), rs.getString("failed_code"),
                        rs.getString("failed_detail")))
                .list());
    }

    private record Row(UUID chapterId, Instant releaseAt, String failedCode, String failedDetail) {
    }

    record Due(UUID workId, UUID bookId, UUID ownerId, String title, List<UUID> chapters) {
    }
}
