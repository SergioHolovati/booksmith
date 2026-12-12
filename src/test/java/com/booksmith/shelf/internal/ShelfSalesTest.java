package com.booksmith.shelf.internal;

import com.booksmith.billing.api.Plan;
import com.booksmith.billing.api.SalePayments;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShelfSalesTest {

    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    private final SalePayments payments = mock(SalePayments.class);
    private final ShelfSales sales = new ShelfSales(null, payments, null, null, Clock.fixed(NOW, ZoneOffset.UTC));

    ShelfSalesTest() {
        when(payments.settings()).thenReturn(new SalePayments.Settings(true, 199, 18, 7, 20));
    }

    @Test
    void readerPaysAuthorPricePlusCommissionByPlanPlusFee() {
        assertThat(ShelfSales.commissionPercent(Plan.GRATIS)).isEqualTo(30);
        assertThat(ShelfSales.commissionPercent(Plan.ESCRITOR)).isEqualTo(20);
        assertThat(ShelfSales.commissionPercent(Plan.AUTOR)).isEqualTo(12);

        ShelfSales.Price price = sales.price(2000, 12);
        assertThat(price.authorCents()).isEqualTo(2000);
        assertThat(price.commissionCents()).isEqualTo(240);
        assertThat(price.feeCents()).isEqualTo(199);
        assertThat(price.totalCents()).isEqualTo(2439);
        assertThat(sales.price(999, 30).commissionCents()).isEqualTo(300);
    }

    @Test
    void bookOnSaleLocksChaptersAfterTheFreeSample() {
        ShelfSales.Sale sale = new ShelfSales.Sale(1500, null, 2, null);

        assertThat(sales.lockedByRule(sale, chapter(2, null))).isFalse();
        assertThat(sales.lockedByRule(sale, chapter(3, null))).isTrue();
    }

    @Test
    void chapterPriceAloneLocksForGoodButWithEarlyAccessOnlyWhileEarly() {
        assertThat(sales.lockedByRule(new ShelfSales.Sale(null, 200, 1, null), chapter(2, null))).isTrue();

        ShelfSales.Sale early = new ShelfSales.Sale(null, 200, 0, 7);
        assertThat(sales.lockedByRule(early, chapter(5, NOW.plusSeconds(3600)))).isTrue();
        assertThat(sales.lockedByRule(early, chapter(5, NOW.minusSeconds(1)))).isFalse();
        assertThat(sales.lockedByRule(early, chapter(5, null))).isFalse();
    }

    @Test
    void epubHasMimetypeFirstStoredAndTheBuyerMarkInEveryChapter() throws IOException {
        ShelfReading.WorkCard work = new ShelfReading.WorkCard(UUID.randomUUID(), "o-farol", "O Farol & a Lia", null,
                null, null, false, null, "LIVRE", List.of(), List.of(), null, "COMPLETE", UUID.randomUUID(), "Ana",
                2, 100, 0, NOW, List.of());
        byte[] file = ShelfSalesEpub.zip(work, List.of(
                new ShelfSalesEpub.Chapter("Um", "<p>Choveu.</p><img src=\"/media/x.png\" alt=\"\"/>"),
                new ShelfSalesEpub.Chapter("Dois", "<p>Parou.</p>")), "Exemplar de Bia");

        List<String> names = new ArrayList<>();
        StringBuilder chapterOne = new StringBuilder();
        StringBuilder opf = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                names.add(entry.getName());
                if (names.size() == 1) {
                    assertThat(entry.getMethod()).isEqualTo(ZipEntry.STORED);
                }
                String text = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                if (entry.getName().endsWith("chapter-1.xhtml")) {
                    chapterOne.append(text);
                }
                if (entry.getName().endsWith("content.opf")) {
                    opf.append(text);
                }
            }
        }
        assertThat(names.getFirst()).isEqualTo("mimetype");
        assertThat(names).contains("META-INF/container.xml", "OEBPS/content.opf", "OEBPS/nav.xhtml",
                "OEBPS/chapter-2.xhtml");
        assertThat(chapterOne).contains("Choveu.", "Exemplar de Bia").doesNotContain("<img");
        assertThat(opf).contains("O Farol &amp; a Lia").doesNotContain("O Farol & a Lia");
        assertThat(ShelfSalesEpub.masked("maria@gmail.com")).isEqualTo("ma***@gmail.com");
        assertThat(ShelfSalesEpub.masked("x")).isEmpty();
    }

    private static ShelfSales.ChapterState chapter(int number, Instant earlyUntil) {
        return new ShelfSales.ChapterState(UUID.randomUUID(), number, "Cap " + number, earlyUntil);
    }
}
