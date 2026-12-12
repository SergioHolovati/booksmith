package com.booksmith.shelf.web;

import com.booksmith.identity.api.AuthenticatedUser;
import com.booksmith.identity.api.CurrentUser;
import com.booksmith.shelf.internal.ShelfPublishing;
import com.booksmith.shelf.internal.ShelfReading;
import com.booksmith.shelf.internal.ShelfSales;
import com.booksmith.shelf.internal.ShelfSalesEpub;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Venda de livros na Estante: a oferta da obra, a compra (fatura do Asaas), as compras e o reembolso de quem lê, o
 * ePub do livro comprado e, para o autor, a configuração da venda e o relatório de vendas.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class ShelfSalesController {

    private final ShelfSales sales;
    private final ShelfSalesEpub epub;
    private final ShelfReading reading;
    private final ShelfPublishing publishing;
    private final CurrentUser currentUser;
    private final Clock clock;

    record BuyRequest(Integer chapter) {
    }

    /** O que está à venda na obra para quem pede; 204 se nada está. */
    @GetMapping("/shelf/works/{slug}/sale")
    ResponseEntity<ShelfSales.Offer> offer(@PathVariable String slug) {
        UUID reader = currentUser.find().map(AuthenticatedUser::id).orElse(null);
        ShelfReading.WorkCard card = reading.readableCard(slug, reader);
        ShelfSales.Offer offer = sales.offer(card.id(), card.authorId(), reader);
        return offer == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(offer);
    }

    /** Compra o livro ({@code chapter} nulo) ou um capítulo; o app abre {@code invoiceUrl} para pagar. */
    @PostMapping("/shelf/works/{slug}/purchase")
    ShelfSales.Purchase buy(@PathVariable String slug, @RequestBody(required = false) BuyRequest request) {
        UUID buyer = currentUser.id();
        ShelfReading.WorkCard card = reading.readableCard(slug, buyer);
        return sales.buy(buyer, card.id(), card.authorId(), card.title(), request == null ? null : request.chapter());
    }

    @GetMapping("/shelf/purchases")
    List<ShelfSales.Purchase> purchases() {
        return sales.purchases(currentUser.id());
    }

    /** Reembolso automático (prazo e pouca leitura); fora disso, 422 {@code shelf_refund_needs_support}. */
    @PostMapping("/shelf/purchases/{id}/refund")
    ShelfSales.Purchase refund(@PathVariable UUID id) {
        return sales.refund(currentUser.id(), id);
    }

    /** O ePub do livro comprado, com a marca de quem comprou em cada capítulo. */
    @GetMapping("/shelf/works/{slug}/epub")
    ResponseEntity<byte[]> download(@PathVariable String slug) {
        UUID buyer = currentUser.id();
        ShelfReading.WorkCard card = reading.readableCard(slug, buyer);
        byte[] file = epub.write(card, buyer);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/epub+zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(card.slug() + ".epub", StandardCharsets.UTF_8).build().toString())
                .body(file);
    }

    /** O relatório de vendas do autor no ano (padrão: o ano atual), para o informe de rendimentos. */
    @GetMapping("/shelf/me/sales")
    ShelfSales.AuthorReport report(@RequestParam(required = false) Integer year) {
        int y = year == null ? LocalDate.now(clock.withZone(ZoneId.of("America/Sao_Paulo"))).getYear() : year;
        return sales.authorReport(currentUser.id(), y);
    }

    @GetMapping("/books/{bookId}/publication/sale")
    ShelfSales.Setup setup(@PathVariable UUID bookId) {
        UUID owner = currentUser.id();
        return sales.setup(owner, publishing.ownedWorkId(owner, bookId));
    }

    @PutMapping("/books/{bookId}/publication/sale")
    ShelfSales.Setup saveSetup(@PathVariable UUID bookId, @RequestBody ShelfSales.SetupRequest request) {
        UUID owner = currentUser.id();
        return sales.saveSetup(owner, publishing.ownedWorkId(owner, bookId), request);
    }
}
