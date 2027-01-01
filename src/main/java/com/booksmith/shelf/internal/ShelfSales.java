package com.booksmith.shelf.internal;

import com.booksmith.billing.api.Entitlements;
import com.booksmith.billing.api.Plan;
import com.booksmith.billing.api.SalePayments;
import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.UserDirectory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Venda de livros na Estante. O autor cola a carteira Asaas dele e escolhe o preço do livro, o do capítulo avulso,
 * quantos capítulos ficam grátis e os dias de acesso antecipado. O leitor paga o preço do autor + a comissão do plano
 * do autor (30/20/12%) + a taxa do pagamento; o autor recebe o preço dele inteiro, direto na carteira (split).
 * Capítulo pago ou antecipado só abre para quem comprou o livro ou aquele capítulo. Reembolso automático em até 7
 * dias com até 20% dos capítulos pagos lidos; acima disso, só pela equipe.
 */
@Slf4j
@Component
public class ShelfSales {

    /** A carteira do Asaas é um UUID. */
    private static final Pattern WALLET = Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    static final int MIN_BOOK_CENTS = 500;
    static final int MIN_CHAPTER_CENTS = 100;
    static final int MAX_PRICE_CENTS = 50_000;

    private final JdbcClient jdbc;
    private final SalePayments payments;
    private final Entitlements entitlements;
    private final UserDirectory users;
    private final Clock clock;

    ShelfSales(JdbcClient jdbc, SalePayments payments, Entitlements entitlements, UserDirectory users, Clock clock) {
        this.jdbc = jdbc;
        this.payments = payments;
        this.entitlements = entitlements;
        this.users = users;
        this.clock = clock;
    }

    /** Preço do autor + comissão + taxa = o que o leitor paga, em centavos. */
    public record Price(int authorCents, int commissionCents, int feeCents, int totalCents, int commissionPercent) {
    }

    /** O que o autor configurou na obra. Preços nulos: não vende daquele jeito. */
    public record Setup(boolean enabled, boolean canSell, boolean hasWallet, Integer bookPriceCents,
                        Integer chapterPriceCents, int freeChapters, Integer earlyDays, Price book, Price chapter,
                        int commissionPercent, int feeCents) {
    }

    public record SetupRequest(String walletId, Integer bookPriceCents, Integer chapterPriceCents, Integer freeChapters,
                               Integer earlyDays) {
    }

    /**
     * O que o leitor vê na obra: os preços finais e o que já é dele.
     *
     * @param locked os números dos capítulos que pedem compra (fora os que a pessoa já tem)
     */
    public record Offer(Integer bookTotalCents, Integer chapterTotalCents, int freeChapters, boolean ownsBook,
                        List<Integer> ownedChapters, List<Integer> locked, List<Integer> early) {
    }

    public record Purchase(UUID id, String workSlug, String workTitle, Integer chapterNumber, String chapterTitle,
                           int totalCents, String status, String invoiceUrl, Instant createdAt, Instant paidAt,
                           boolean refundable) {
    }

    // ===== Autor =====

    @Transactional(readOnly = true)
    public Setup setup(UUID ownerId, UUID workId) {
        SalePayments.Settings s = settings();
        Plan plan = entitlements.plan(ownerId);
        int pct = commissionPercent(plan);
        boolean hasWallet = wallet(ownerId).isPresent();
        Map<String, Object> row = jdbc.sql("""
                        select book_price_cents, chapter_price_cents, free_chapters, early_days
                          from shelf.work_sales where work_id = :work
                        """)
                .param("work", workId).query().listOfRows().stream().findFirst().orElse(Map.of());
        Integer book = (Integer) row.get("book_price_cents");
        Integer chapter = (Integer) row.get("chapter_price_cents");
        int free = row.get("free_chapters") == null ? 0 : (Integer) row.get("free_chapters");
        Integer early = (Integer) row.get("early_days");
        return new Setup(payments.enabledFor(ownerId), adult(ownerId), hasWallet, book, chapter, free, early,
                book == null ? null : price(book, pct), chapter == null ? null : price(chapter, pct), pct, s.feeCents());
    }

    /** Salva a venda da obra. Sem preço e sem antecipado, a obra volta a ser toda grátis. */
    @Transactional
    public Setup saveSetup(UUID ownerId, UUID workId, SetupRequest request) {
        requireEnabled(ownerId);
        if (!adult(ownerId)) {
            throw ApiException.unprocessable("shelf_seller_underage",
                    "Para vender, é preciso ter 18 anos ou mais, com a data de nascimento no cadastro.");
        }
        Integer book = request.bookPriceCents();
        Integer chapter = request.chapterPriceCents();
        Integer early = request.earlyDays() == null || request.earlyDays() <= 0 ? null : request.earlyDays();
        int free = request.freeChapters() == null ? 0 : request.freeChapters();
        checkPrice(book, MIN_BOOK_CENTS, "shelf_book_price_invalid", "O preço do livro vai de R$ 5,00 a R$ 500,00.");
        checkPrice(chapter, MIN_CHAPTER_CENTS, "shelf_chapter_price_invalid",
                "O preço do capítulo vai de R$ 1,00 a R$ 500,00.");
        if (free < 0 || free > 1000) {
            throw ApiException.unprocessable("shelf_free_chapters_invalid", "Escolha quantos capítulos ficam grátis.");
        }
        if (early != null && (early > 365 || (book == null && chapter == null))) {
            throw ApiException.unprocessable("shelf_early_needs_price",
                    "O acesso antecipado precisa de um preço: do livro ou do capítulo avulso (até 365 dias).");
        }
        String walletId = request.walletId() == null ? null : request.walletId().strip();
        if (walletId != null && !walletId.isEmpty()) {
            if (!WALLET.matcher(walletId).matches()) {
                throw ApiException.unprocessable("shelf_wallet_invalid",
                        "O ID da carteira do Asaas tem o formato 00000000-0000-0000-0000-000000000000.");
            }
            jdbc.sql("""
                            insert into shelf.sellers (user_id, wallet_id, updated_at) values (:user, :wallet, :now)
                            on conflict (user_id) do update set wallet_id = excluded.wallet_id, updated_at = excluded.updated_at
                            """)
                    .param("user", ownerId).param("wallet", walletId).param("now", Timestamp.from(clock.instant()))
                    .update();
        }
        boolean sells = book != null || chapter != null;
        if (sells && wallet(ownerId).isEmpty()) {
            throw ApiException.unprocessable("shelf_wallet_required",
                    "Cole o ID da sua carteira do Asaas: é para lá que vai o dinheiro das vendas.");
        }
        if (!sells && early == null) {
            jdbc.sql("delete from shelf.work_sales where work_id = :work").param("work", workId).update();
            jdbc.sql("update shelf.chapters set early_until = null where work_id = :work").param("work", workId).update();
        } else {
            jdbc.sql("""
                            insert into shelf.work_sales (work_id, book_price_cents, chapter_price_cents, free_chapters,
                                                          early_days, updated_at)
                            values (:work, :book, :chapter, :free, :early, :now)
                            on conflict (work_id) do update
                               set book_price_cents = excluded.book_price_cents,
                                   chapter_price_cents = excluded.chapter_price_cents,
                                   free_chapters = excluded.free_chapters, early_days = excluded.early_days,
                                   updated_at = excluded.updated_at
                            """)
                    .param("work", workId).param("book", book).param("chapter", chapter).param("free", free)
                    .param("early", early).param("now", Timestamp.from(clock.instant())).update();
            if (early == null) {
                jdbc.sql("update shelf.chapters set early_until = null where work_id = :work").param("work", workId).update();
            }
        }
        return setup(ownerId, workId);
    }

    /** Capítulo publicado pela primeira vez agora: com antecipado ligado, só quem comprou lê por {@code early_days}. */
    void markEarlyIfNew(UUID workId, UUID sourceChapterId, Instant publishedAt) {
        UUID ownerId = jdbc.sql("select owner_id from shelf.works where id = :work").param("work", workId)
                .query(UUID.class).optional().orElse(null);
        if (!payments.enabledFor(ownerId)) {
            return;
        }
        jdbc.sql("""
                        update shelf.chapters c
                           set early_until = cast(:now as timestamptz) + make_interval(days => s.early_days)
                          from shelf.work_sales s
                         where s.work_id = c.work_id and s.early_days is not null
                           and c.work_id = :work and c.source_chapter_id = :source and c.published_at = :now
                           and c.early_until is null
                        """)
                .param("work", workId).param("source", sourceChapterId).param("now", Timestamp.from(publishedAt))
                .update();
    }

    // ===== Leitor =====

    /** O que está à venda na obra para esta pessoa; nulo se a obra não vende nada (ou a venda está desligada). */
    @Transactional(readOnly = true)
    public Offer offer(UUID workId, UUID ownerId, UUID readerId) {
        Optional<Sale> sale = sale(workId);
        if (sale.isEmpty() || !payments.enabledFor(ownerId)) {
            return null;
        }
        Sale s = sale.get();
        int pct = commissionPercent(entitlements.plan(ownerId));
        boolean mine = ownerId.equals(readerId);
        boolean ownsBook = mine || ownsBook(workId, readerId);
        List<Integer> owned = ownedChapterNumbers(workId, readerId);
        List<ChapterState> chapters = chapterStates(workId);
        List<Integer> locked = chapters.stream()
                .filter(c -> lockedByRule(s, c) && !ownsBook && !owned.contains(c.number()))
                .map(ChapterState::number).toList();
        List<Integer> early = chapters.stream().filter(c -> c.early(clock.instant())).map(ChapterState::number).toList();
        return new Offer(s.bookCents() == null ? null : price(s.bookCents(), pct).totalCents(),
                s.chapterCents() == null ? null : price(s.chapterCents(), pct).totalCents(), s.freeChapters(), ownsBook,
                owned, locked, early);
    }

    /**
     * Libera a leitura do capítulo número {@code number} (1, 2…) ou recusa com 402 {@code shelf_purchase_required}
     * (com os preços para o app mostrar "Comprar"). Quem comprou e abre um capítulo pago fica registrado (reembolso).
     */
    @Transactional
    public void requireReadable(UUID workId, UUID ownerId, UUID chapterId, int number, UUID readerId) {
        Optional<Sale> sale = sale(workId);
        if (sale.isEmpty() || !payments.enabledFor(ownerId) || ownerId.equals(readerId)) {
            return;
        }
        ChapterState chapter = chapterStates(workId).stream().filter(c -> c.id().equals(chapterId)).findFirst()
                .orElse(null);
        if (chapter == null || !lockedByRule(sale.get(), chapter)) {
            return;
        }
        if (readerId != null && (ownsBook(workId, readerId) || ownsChapter(chapterId, readerId))) {
            jdbc.sql("insert into shelf.chapter_reads (user_id, chapter_id) values (:user, :chapter) on conflict do nothing")
                    .param("user", readerId).param("chapter", chapterId).update();
            return;
        }
        Offer offer = offer(workId, ownerId, readerId);
        Map<String, Object> details = new HashMap<>();
        details.put("chapter", number);
        details.put("bookTotalCents", offer.bookTotalCents());
        details.put("chapterTotalCents", offer.chapterTotalCents());
        details.put("early", chapter.early(clock.instant()));
        throw new ApiException(HttpStatus.PAYMENT_REQUIRED, "shelf_purchase_required",
                "Este capítulo é pago. Compre o capítulo ou o livro para continuar lendo.", details);
    }

    /**
     * Compra o livro inteiro ({@code chapterNumber} nulo) ou um capítulo: cria a fatura no Asaas e devolve o link de
     * pagamento. Uma fatura em aberto do mesmo item volta em vez de criar outra.
     */
    @Transactional
    public Purchase buy(UUID buyerId, UUID workId, UUID ownerId, String workTitle, Integer chapterNumber) {
        requireEnabled(buyerId);
        requireEnabled(ownerId);
        if (ownerId.equals(buyerId)) {
            throw ApiException.unprocessable("shelf_buy_own_work", "A obra é sua: você já lê tudo.");
        }
        // Dois cliques ao mesmo tempo: o segundo espera o primeiro terminar e recebe a mesma fatura (13/12/2026)
        jdbc.sql("select 1 from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) as lock")
                .param("key", "shelf-buy:" + buyerId + ":" + workId).query(Integer.class).single();
        Sale sale = sale(workId).orElseThrow(() -> ApiException.unprocessable("shelf_not_for_sale",
                "Esta obra não está à venda."));
        UUID chapterId = null;
        String chapterTitle = null;
        Integer authorCents;
        if (chapterNumber == null) {
            authorCents = sale.bookCents();
            if (authorCents == null) {
                throw ApiException.unprocessable("shelf_not_for_sale", "O livro inteiro não está à venda; compre o capítulo.");
            }
            if (ownsBook(workId, buyerId)) {
                throw ApiException.unprocessable("shelf_already_bought", "Você já comprou este livro.");
            }
        } else {
            ChapterState chapter = chapterStates(workId).stream().filter(c -> c.number() == chapterNumber).findFirst()
                    .orElseThrow(() -> ApiException.notFound("shelf_chapter_not_found", "Capítulo não encontrado."));
            authorCents = sale.chapterCents();
            if (authorCents == null || !lockedByRule(sale, chapter)) {
                throw ApiException.unprocessable("shelf_not_for_sale", "Este capítulo não está à venda.");
            }
            if (ownsBook(workId, buyerId) || ownsChapter(chapter.id(), buyerId)) {
                throw ApiException.unprocessable("shelf_already_bought", "Você já comprou este capítulo.");
            }
            chapterId = chapter.id();
            chapterTitle = chapter.title();
        }
        String walletId = wallet(ownerId).orElseThrow(() -> ApiException.unprocessable("shelf_not_for_sale",
                "Esta obra não está à venda agora."));
        Optional<Purchase> open = openPurchase(buyerId, workId, chapterId);
        if (open.isPresent()) {
            return open.get();
        }
        int pct = commissionPercent(entitlements.plan(ownerId));
        Price price = price(authorCents, pct);
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into shelf.purchases (id, work_id, chapter_id, buyer_id, author_id, author_cents,
                                                     commission_cents, fee_cents, total_cents, commission_pct, created_at)
                        values (:id, :work, :chapter, :buyer, :author, :authorCents, :commission, :fee, :total, :pct, :now)
                        """)
                .param("id", id).param("work", workId).param("chapter", chapterId).param("buyer", buyerId)
                .param("author", ownerId).param("authorCents", price.authorCents())
                .param("commission", price.commissionCents()).param("fee", price.feeCents())
                .param("total", price.totalCents()).param("pct", pct).param("now", Timestamp.from(clock.instant()))
                .update();
        String description = chapterTitle == null ? "Livro \"%s\" na Estante do Booksmith".formatted(workTitle)
                : "Capítulo \"%s\" de \"%s\" na Estante do Booksmith".formatted(chapterTitle, workTitle);
        SalePayments.Checkout checkout = payments.create(new SalePayments.Charge(id, buyerId, clip(description),
                price.totalCents(), walletId, price.authorCents()));
        jdbc.sql("update shelf.purchases set payment_id = :payment, invoice_url = :url where id = :id")
                .param("payment", checkout.paymentId()).param("url", checkout.invoiceUrl()).param("id", id).update();
        log.info("Venda criada {}: obra {}, {} centavos (comissão {}%)", id, workId, price.totalCents(), pct);
        return purchase(id).orElseThrow();
    }

    /** O Asaas avisou: pago libera a leitura; estornado tira; vencido fecha a fatura. */
    @EventListener
    @Transactional
    public void on(SalePayments.SalePaymentUpdate update) {
        Timestamp now = Timestamp.from(clock.instant());
        int changed = switch (update.status()) {
            // Pago a menos (o valor vem do Asaas) não libera: fica no log para a equipe conferir
            case PAID -> jdbc.sql("""
                            update shelf.purchases set status = 'paid', paid_at = :now
                             where id = :id and payment_id = :payment and status in ('pending', 'expired')
                               and (cast(:paid as bigint) is null or :paid >= total_cents)
                            """).param("now", now).param("id", update.saleId()).param("payment", update.paymentId())
                    .param("paid", update.paidCents(), java.sql.Types.BIGINT)
                    .update();
            case REFUNDED -> jdbc.sql("""
                            update shelf.purchases set status = 'refunded', refunded_at = coalesce(refunded_at, :now)
                             where id = :id and payment_id = :payment and status <> 'refunded'
                            """).param("now", now).param("id", update.saleId()).param("payment", update.paymentId())
                    .update();
            case EXPIRED -> jdbc.sql("""
                            update shelf.purchases set status = 'expired'
                             where id = :id and payment_id = :payment and status = 'pending'
                            """).param("id", update.saleId()).param("payment", update.paymentId()).update();
        };
        log.info("Venda {}: {} ({})", update.saleId(), update.status(), changed > 0 ? "atualizada" : "já estava");
    }

    @Transactional(readOnly = true)
    public List<Purchase> purchases(UUID buyerId) {
        return jdbc.sql(PURCHASE_SELECT + " where p.buyer_id = :buyer and p.status <> 'expired' order by p.created_at desc limit 200")
                .param("buyer", buyerId).query(this::mapPurchase).list();
    }

    /** Reembolso pedido pelo leitor: automático dentro do prazo e com pouca leitura; senão, só pelo suporte. */
    @Transactional
    public Purchase refund(UUID buyerId, UUID purchaseId) {
        Purchase purchase = purchase(purchaseId).filter(p -> buyerOf(purchaseId, buyerId))
                .orElseThrow(() -> ApiException.notFound("shelf_purchase_not_found", "Compra não encontrada."));
        if (!purchase.refundable()) {
            throw ApiException.unprocessable("shelf_refund_needs_support",
                    "O reembolso automático vale até %d dias depois da compra e com até %d%% dos capítulos lidos. Fale com o suporte."
                            .formatted(settings().refundDays(), settings().refundReadPercent()))
                    .withArgs(settings().refundDays(), settings().refundReadPercent());
        }
        return doRefund(purchaseId, "Pedido do leitor (reembolso automático)");
    }

    /** Reembolso pela equipe (backoffice), em qualquer prazo. */
    @Transactional
    public Purchase refundByStaff(UUID purchaseId, String reason) {
        Purchase purchase = purchase(purchaseId)
                .orElseThrow(() -> ApiException.notFound("shelf_purchase_not_found", "Compra não encontrada."));
        if (!"paid".equals(purchase.status())) {
            throw ApiException.unprocessable("shelf_refund_not_paid", "Só compras pagas podem ser reembolsadas.");
        }
        return doRefund(purchaseId, reason == null || reason.isBlank() ? "Reembolso pela equipe" : reason.strip());
    }

    private Purchase doRefund(UUID purchaseId, String reason) {
        String paymentId = jdbc.sql("select payment_id from shelf.purchases where id = :id").param("id", purchaseId)
                .query(String.class).single();
        if (!payments.refund(paymentId)) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "shelf_payment_unavailable",
                    "Não deu para fazer o estorno agora. Tente de novo em alguns minutos.");
        }
        jdbc.sql("""
                        update shelf.purchases set status = 'refunded', refunded_at = :now, refund_reason = :reason
                         where id = :id
                        """)
                .param("now", Timestamp.from(clock.instant())).param("reason", clip(reason)).param("id", purchaseId)
                .update();
        log.info("Venda {} reembolsada: {}", purchaseId, reason);
        return purchase(purchaseId).orElseThrow();
    }

    // ===== Painel do autor e da equipe =====

    /** Uma linha de venda para o autor (sem dados do comprador) e para a equipe. */
    public record SaleLine(UUID id, String workTitle, String chapterTitle, int authorCents, int commissionCents,
                           int feeCents, int totalCents, String status, Instant paidAt, Instant refundedAt,
                           String refundReason) {
    }

    /** Por mês do ano: vendas pagas e o que o autor recebeu (descontados os reembolsos). */
    public record MonthTotal(int month, long sales, long authorCents, long refunds) {
    }

    public record AuthorReport(int year, long sales, long authorCents, long refunds, List<MonthTotal> months,
                               List<SaleLine> recent) {
    }

    @Transactional(readOnly = true)
    public AuthorReport authorReport(UUID authorId, int year) {
        List<MonthTotal> months = jdbc.sql("""
                        select extract(month from paid_at at time zone 'America/Sao_Paulo')::int as month,
                               count(*) filter (where status = 'paid') as sales,
                               coalesce(sum(author_cents) filter (where status = 'paid'), 0) as author_cents,
                               count(*) filter (where status = 'refunded') as refunds
                          from shelf.purchases
                         where author_id = :author and paid_at is not null
                           and extract(year from paid_at at time zone 'America/Sao_Paulo') = :year
                         group by 1 order by 1
                        """)
                .param("author", authorId).param("year", year)
                .query((rs, n) -> new MonthTotal(rs.getInt("month"), rs.getLong("sales"), rs.getLong("author_cents"),
                        rs.getLong("refunds")))
                .list();
        List<SaleLine> recent = jdbc.sql(SALE_LINE_SELECT + " where p.author_id = :author and p.paid_at is not null"
                        + " order by p.paid_at desc limit 50")
                .param("author", authorId).query(ShelfSales::mapSaleLine).list();
        return new AuthorReport(year, months.stream().mapToLong(MonthTotal::sales).sum(),
                months.stream().mapToLong(MonthTotal::authorCents).sum(),
                months.stream().mapToLong(MonthTotal::refunds).sum(), months, recent);
    }

    /** As vendas mais recentes, para a equipe. */
    @Transactional(readOnly = true)
    public List<SaleLine> recentSales() {
        return jdbc.sql(SALE_LINE_SELECT + " where p.status in ('paid', 'refunded') order by coalesce(p.paid_at, p.created_at) desc limit 200")
                .query(ShelfSales::mapSaleLine).list();
    }

    // ===== Regras =====

    public SalePayments.Settings settings() {
        return payments.settings();
    }

    /** O preço que o leitor paga a partir do preço do autor. */
    Price price(int authorCents, int commissionPercent) {
        int commission = (int) Math.round(authorCents * commissionPercent / 100.0);
        int fee = settings().feeCents();
        return new Price(authorCents, commission, fee, authorCents + commission + fee, commissionPercent);
    }

    /** Comissão pelo plano do autor: quem não assina paga mais. */
    static int commissionPercent(Plan plan) {
        return switch (plan) {
            case AUTOR, AUTOR_PLUS -> 12;
            case ESCRITOR -> 20;
            default -> 30;
        };
    }

    /** {@code earlyDays} preenchido sem preço do livro: o capítulo avulso só é pago no antecipado (depois abre). */
    record Sale(Integer bookCents, Integer chapterCents, int freeChapters, Integer earlyDays) {

        boolean paidForGood() {
            return bookCents != null || (chapterCents != null && earlyDays == null);
        }
    }

    record ChapterState(UUID id, int number, String title, Instant earlyUntil) {

        boolean early(Instant now) {
            return earlyUntil != null && earlyUntil.isAfter(now);
        }
    }

    /** Pago pela regra da obra: depois da amostra grátis numa obra à venda, ou antecipado ainda no prazo. */
    boolean lockedByRule(Sale sale, ChapterState chapter) {
        return (sale.paidForGood() && chapter.number() > sale.freeChapters()) || chapter.early(clock.instant());
    }

    private Optional<Sale> sale(UUID workId) {
        return jdbc.sql("""
                        select book_price_cents, chapter_price_cents, free_chapters, early_days
                          from shelf.work_sales where work_id = :work
                        """)
                .param("work", workId)
                .query((rs, n) -> new Sale((Integer) rs.getObject("book_price_cents"),
                        (Integer) rs.getObject("chapter_price_cents"), rs.getInt("free_chapters"),
                        (Integer) rs.getObject("early_days")))
                .optional();
    }

    private List<ChapterState> chapterStates(UUID workId) {
        return jdbc.sql("""
                        select id, title, early_until, row_number() over (order by position) as number
                          from shelf.chapters where work_id = :work order by position
                        """)
                .param("work", workId)
                .query((rs, n) -> new ChapterState(rs.getObject("id", UUID.class), rs.getInt("number"),
                        rs.getString("title"), instant(rs, "early_until")))
                .list();
    }

    private boolean ownsBook(UUID workId, UUID buyerId) {
        return buyerId != null && jdbc.sql("""
                        select exists (select 1 from shelf.purchases
                                        where work_id = :work and buyer_id = :buyer and chapter_id is null and status = 'paid')
                        """)
                .param("work", workId).param("buyer", buyerId).query(Boolean.class).single();
    }

    private boolean ownsChapter(UUID chapterId, UUID buyerId) {
        return buyerId != null && jdbc.sql("""
                        select exists (select 1 from shelf.purchases
                                        where chapter_id = :chapter and buyer_id = :buyer and status = 'paid')
                        """)
                .param("chapter", chapterId).param("buyer", buyerId).query(Boolean.class).single();
    }

    private List<Integer> ownedChapterNumbers(UUID workId, UUID buyerId) {
        if (buyerId == null) {
            return List.of();
        }
        return jdbc.sql("""
                        select n.number::int from (select id, row_number() over (order by position) as number
                                                from shelf.chapters where work_id = :work) n
                          join shelf.purchases p on p.chapter_id = n.id
                         where p.buyer_id = :buyer and p.status = 'paid' order by n.number
                        """)
                .param("work", workId).param("buyer", buyerId).query(Integer.class).list();
    }

    private Optional<Purchase> openPurchase(UUID buyerId, UUID workId, UUID chapterId) {
        return jdbc.sql(PURCHASE_SELECT + """
                         where p.buyer_id = :buyer and p.work_id = :work and p.status = 'pending'
                           and p.chapter_id is not distinct from :chapter and p.created_at > :since
                           and p.payment_id is not null
                         order by p.created_at desc limit 1
                        """)
                .param("buyer", buyerId).param("work", workId).param("chapter", chapterId)
                .param("since", Timestamp.from(clock.instant().minus(Duration.ofHours(20))))
                .query(this::mapPurchase).optional();
    }

    Optional<Purchase> purchase(UUID id) {
        return jdbc.sql(PURCHASE_SELECT + " where p.id = :id").param("id", id).query(this::mapPurchase).optional();
    }

    private boolean buyerOf(UUID purchaseId, UUID buyerId) {
        return jdbc.sql("select exists (select 1 from shelf.purchases where id = :id and buyer_id = :buyer)")
                .param("id", purchaseId).param("buyer", buyerId).query(Boolean.class).single();
    }

    /** Dentro do prazo e com pouca leitura dos capítulos pagos da compra. */
    private boolean refundable(UUID purchaseId, String status, Instant paidAt) {
        SalePayments.Settings s = settings();
        if (!"paid".equals(status) || paidAt == null
                || paidAt.plus(Duration.ofDays(s.refundDays())).isBefore(clock.instant())) {
            return false;
        }
        Map<String, Object> counts = jdbc.sql("""
                        with p as (select * from shelf.purchases where id = :id),
                             paid as (select c.id from shelf.chapters c join p on c.work_id = p.work_id
                                       where p.chapter_id is null or c.id = p.chapter_id)
                        select (select count(*) from paid) as total,
                               (select count(*) from shelf.chapter_reads r join p on r.user_id = p.buyer_id
                                 where r.chapter_id in (select id from paid) and r.read_at >= p.paid_at) as read
                        """)
                .param("id", purchaseId).query().singleRow();
        long total = ((Number) counts.get("total")).longValue();
        long read = ((Number) counts.get("read")).longValue();
        return total == 0 || read * 100 <= total * (long) s.refundReadPercent();
    }

    private static final String PURCHASE_SELECT = """
            select p.id, w.slug, w.title as work_title, p.chapter_id, c.title as chapter_title,
                   (select n.number from (select id, row_number() over (order by position) as number
                                            from shelf.chapters where work_id = p.work_id) n where n.id = p.chapter_id)::int as number,
                   p.total_cents, p.status, p.invoice_url, p.created_at, p.paid_at
              from shelf.purchases p
              join shelf.works w on w.id = p.work_id
              left join shelf.chapters c on c.id = p.chapter_id
            """;

    Purchase mapPurchase(ResultSet rs, int n) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        String status = rs.getString("status");
        Instant paidAt = instant(rs, "paid_at");
        Integer number = rs.getObject("number", Integer.class);
        return new Purchase(id, rs.getString("slug"), rs.getString("work_title"), number,
                rs.getString("chapter_title"), rs.getInt("total_cents"), status,
                "pending".equals(status) ? rs.getString("invoice_url") : null, instant(rs, "created_at"), paidAt,
                refundable(id, status, paidAt));
    }

    private static final String SALE_LINE_SELECT = """
            select p.id, w.title as work_title, c.title as chapter_title, p.author_cents, p.commission_cents,
                   p.fee_cents, p.total_cents, p.status, p.paid_at, p.refunded_at, p.refund_reason
              from shelf.purchases p
              join shelf.works w on w.id = p.work_id
              left join shelf.chapters c on c.id = p.chapter_id
            """;

    static SaleLine mapSaleLine(ResultSet rs, int n) throws SQLException {
        return new SaleLine(rs.getObject("id", UUID.class), rs.getString("work_title"), rs.getString("chapter_title"),
                rs.getInt("author_cents"), rs.getInt("commission_cents"), rs.getInt("fee_cents"),
                rs.getInt("total_cents"), rs.getString("status"), instant(rs, "paid_at"), instant(rs, "refunded_at"),
                rs.getString("refund_reason"));
    }

    private Optional<String> wallet(UUID userId) {
        return jdbc.sql("select wallet_id from shelf.sellers where user_id = :user").param("user", userId)
                .query(String.class).optional();
    }

    private boolean adult(UUID userId) {
        return users.age(userId).map(age -> age >= settings().minAge()).orElse(false);
    }

    private void requireEnabled(UUID userId) {
        if (!payments.enabledFor(userId)) {
            throw ApiException.notFound("shelf_sales_closed", "A venda de livros ainda não abriu.");
        }
    }

    private static void checkPrice(Integer cents, int min, String code, String message) {
        if (cents != null && (cents < min || cents > MAX_PRICE_CENTS)) {
            throw ApiException.unprocessable(code, message);
        }
    }

    private static String clip(String text) {
        return text.length() > 200 ? text.substring(0, 200) : text;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
