package com.booksmith.shelf.web;

import com.booksmith.shelf.internal.ShelfGlossary;
import com.booksmith.identity.api.CurrentUser;
import com.booksmith.shelf.internal.ShelfBeta;
import com.booksmith.shelf.internal.ShelfFeedback;
import com.booksmith.shelf.internal.ShelfPublishing;
import com.booksmith.shelf.internal.ShelfSchedule;
import com.booksmith.shelf.internal.ShelfStats;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** O autor publica o próprio livro na Estante, atualiza a ficha, republica capítulos e tira do ar. */
@RestController
@RequestMapping("/api/v1/books/{bookId}/publication")
@RequiredArgsConstructor
class PublicationController {

    private final ShelfPublishing publishing;
    private final ShelfFeedback feedback;
    private final ShelfStats stats;
    private final ShelfBeta beta;
    private final ShelfSchedule schedule;
    private final CurrentUser currentUser;

    /** 204 quando o livro ainda não foi publicado. */
    @GetMapping
    ResponseEntity<ShelfPublishing.Publication> get(@PathVariable UUID bookId) {
        return publishing.publication(currentUser.id(), bookId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** Quantas pessoas leram cada capítulo e onde pararam; 204 quando o livro não está na Estante. */
    @GetMapping("/stats")
    ResponseEntity<ShelfStats.Stats> stats(@PathVariable UUID bookId) {
        return stats.of(currentUser.id(), bookId)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** A agenda: os capítulos que saem sozinhos na data marcada (e os que não saíram, com o motivo). */
    @GetMapping("/schedule")
    List<ShelfSchedule.Item> schedule(@PathVariable UUID bookId) {
        return schedule.list(currentUser.id(), bookId);
    }

    /** Troca a agenda inteira. */
    @PutMapping("/schedule")
    List<ShelfSchedule.Item> replaceSchedule(@PathVariable UUID bookId, @RequestBody ScheduleRequest request) {
        return schedule.replace(currentUser.id(), bookId, request.items());
    }

    @DeleteMapping("/schedule/{chapterId}")
    List<ShelfSchedule.Item> cancelSchedule(@PathVariable UUID bookId, @PathVariable UUID chapterId) {
        return schedule.cancel(currentUser.id(), bookId, chapterId);
    }

    record ScheduleRequest(List<ShelfSchedule.Entry> items) {
    }

    /** Leitura beta: o link de convite ativo e quem entrou. */
    @GetMapping("/beta")
    ShelfBeta.State beta(@PathVariable UUID bookId) {
        return beta.state(currentUser.id(), bookId);
    }

    /** Gera um link de convite novo (o anterior para de funcionar). */
    @PostMapping("/beta/link")
    ShelfBeta.State newBetaLink(@PathVariable UUID bookId) {
        return beta.newLink(currentUser.id(), bookId);
    }

    /** Desliga o link; quem já entrou continua lendo. */
    @DeleteMapping("/beta/link")
    ShelfBeta.State disableBetaLink(@PathVariable UUID bookId) {
        return beta.disableLink(currentUser.id(), bookId);
    }

    @DeleteMapping("/beta/readers/{readerId}")
    ShelfBeta.State removeBetaReader(@PathVariable UUID bookId, @PathVariable UUID readerId) {
        return beta.removeReader(currentUser.id(), bookId, readerId);
    }

    /** Os comentários mais recentes dos leitores na obra inteira, ou só de um capítulo do editor ({@code chapter}). */
    @GetMapping("/comments")
    List<ShelfFeedback.ReaderComment> comments(@PathVariable UUID bookId,
                                               @RequestParam(required = false) UUID chapter) {
        return feedback.recent(currentUser.id(), bookId, chapter);
    }

    /** Quantos comentários novos (desde a última vez que o autor abriu): o selo do botão "Na Estante". */
    record Unseen(int count) {
    }

    @GetMapping("/comments/unseen")
    Unseen unseen(@PathVariable UUID bookId) {
        return new Unseen(feedback.unseen(currentUser.id(), bookId));
    }

    @PostMapping("/comments/seen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void seen(@PathVariable UUID bookId) {
        feedback.markSeen(currentUser.id(), bookId);
    }

    @PutMapping
    ShelfPublishing.Publication publish(@PathVariable UUID bookId, @RequestBody ShelfPublishing.Request request) {
        return publishing.publish(currentUser.id(), bookId, request);
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unpublish(@PathVariable UUID bookId) {
        publishing.unpublish(currentUser.id(), bookId);
    }

    /** O glossário sem spoilers da obra, com as entradas que o autor escondeu. */
    @GetMapping("/glossary")
    List<ShelfGlossary.AuthorEntry> glossary(@PathVariable UUID bookId) {
        return publishing.glossary(currentUser.id(), bookId);
    }

    record GlossaryVisibility(boolean hidden) {
    }

    @PutMapping("/glossary/{entityId}")
    List<ShelfGlossary.AuthorEntry> glossaryVisibility(
            @PathVariable UUID bookId, @PathVariable UUID entityId, @RequestBody GlossaryVisibility request) {
        return publishing.setGlossaryHidden(currentUser.id(), bookId, entityId, request.hidden());
    }

    @DeleteMapping("/chapters/{chapterId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unpublishChapter(@PathVariable UUID bookId, @PathVariable UUID chapterId) {
        publishing.unpublishChapter(currentUser.id(), bookId, chapterId);
    }
}
