package com.booksmith.manuscript.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.manuscript.internal.ReplaceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Buscar e trocar no livro todo ou em alguns capítulos. */
@RestController
@RequestMapping("/api/v1/books/{bookId}")
@RequiredArgsConstructor
class ReplaceController {

    private final ReplaceService replaceService;
    private final CurrentUser currentUser;

    /** Onde aparece: por capítulo, quantas vezes e alguns trechos. Sem {@code chapterIds}, o livro todo. */
    @PostMapping("/search")
    List<ReplaceService.ChapterHits> search(@PathVariable UUID bookId, @RequestBody @Valid SearchRequest request) {
        return replaceService.search(currentUser.id(), bookId, request.query(), request.chapterIds());
    }

    /** Troca; cada capítulo mudado ganha antes uma versão no histórico para desfazer. */
    @PostMapping("/replace")
    List<ReplaceService.Replaced> replace(@PathVariable UUID bookId, @RequestBody @Valid ReplaceRequest request) {
        return replaceService.replace(currentUser.id(), bookId, request.query(), request.replacement(),
                request.chapterIds());
    }

    record SearchRequest(@NotBlank @Size(max = 100) String text, boolean matchCase, boolean wholeWord,
                         @Size(max = 2000) List<UUID> chapterIds) {
        ReplaceService.Query query() {
            return new ReplaceService.Query(text, matchCase, wholeWord);
        }
    }

    record ReplaceRequest(@NotBlank @Size(max = 100) String text, @Size(max = 100) String replacement,
                          boolean matchCase, boolean wholeWord, @Size(max = 2000) List<UUID> chapterIds) {
        ReplaceService.Query query() {
            return new ReplaceService.Query(text, matchCase, wholeWord);
        }
    }
}
