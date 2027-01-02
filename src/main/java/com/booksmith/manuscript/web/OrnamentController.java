package com.booksmith.manuscript.web;

import com.booksmith.identity.api.CurrentUser;
import com.booksmith.manuscript.internal.OrnamentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.UUID;

/**
 * A biblioteca de ornamentos da conta e o desenho de cada um. O PNG é público (a Estante mostra o ornamento da obra
 * para quem lê): só traço, sem nome nem motivo, pelo id aleatório; não muda nunca, então vai com cache longo.
 */
@RestController
@RequestMapping("/api/v1/ornaments")
@RequiredArgsConstructor
class OrnamentController {

    private final OrnamentService ornaments;
    private final CurrentUser currentUser;

    @GetMapping
    OrnamentService.Library library() {
        return ornaments.library(currentUser.id());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        ornaments.delete(currentUser.id(), id);
    }

    @GetMapping(value = "/{id}/image.png", produces = MediaType.IMAGE_PNG_VALUE)
    ResponseEntity<byte[]> image(@PathVariable UUID id) {
        return ornaments.drawing(id)
                .map(drawing -> ResponseEntity.ok()
                        .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                        .contentType(MediaType.IMAGE_PNG)
                        .body(drawing.png("tl")))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
