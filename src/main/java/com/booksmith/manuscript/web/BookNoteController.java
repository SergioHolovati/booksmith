package com.booksmith.manuscript.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.manuscript.internal.BookNoteService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** As notas do livro: as do autor e as respostas da IA guardadas. */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class BookNoteController {

    private final BookNoteService notes;
    private final CurrentUser currentUser;

    @GetMapping("/books/{bookId}/notes")
    List<BookNoteService.Note> list(@PathVariable UUID bookId) {
        return notes.list(currentUser.id(), bookId);
    }

    @PostMapping("/books/{bookId}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    BookNoteService.Note create(@PathVariable UUID bookId, @RequestBody CreateNote request) {
        return notes.create(currentUser.id(), bookId, request.title(), request.body(), request.chapterId(),
                request.plot());
    }

    /** Campos ausentes ficam como estão. */
    @PatchMapping("/book-notes/{noteId}")
    BookNoteService.Note update(@PathVariable UUID noteId, @RequestBody UpdateNote request) {
        return notes.update(currentUser.id(), noteId, request.title(), request.body(), request.pinned(),
                request.plot());
    }

    @DeleteMapping("/book-notes/{noteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID noteId) {
        notes.delete(currentUser.id(), noteId);
    }

    /** Limpa as notas da IA do livro (as do autor ficam). */
    @DeleteMapping("/books/{bookId}/notes/ai")
    Deleted deleteAi(@PathVariable UUID bookId) {
        return new Deleted(notes.deleteAi(currentUser.id(), bookId));
    }

    record Deleted(int deleted) {
    }

    /**
     * @param chapterId opcional: a nota foi escrita neste capítulo (a nota da barra do editor)
     * @param plot      opcional: {@code open} marca a nota como plot em aberto (a IA não aponta como furo)
     */
    record CreateNote(String title, String body, UUID chapterId, String plot) {
    }

    /** @param plot {@code open}, {@code resolved} ou {@code none}; ausente fica como está */
    record UpdateNote(String title, String body, Boolean pinned, String plot) {
    }
}
