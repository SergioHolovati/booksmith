-- Venda de livros na Estante (12/12/2026). O autor recebe na carteira Asaas dele (split); o Booksmith fica com a
-- comissão do plano do autor (30/20/12%) e a taxa do pagamento, pagas por quem compra.

-- A carteira Asaas de quem vende (o autor cola o ID da carteira dele; maiores de 18)
create table shelf.sellers (
    user_id    uuid primary key,                    -- referência lógica a identity.users
    wallet_id  text        not null,
    updated_at timestamptz not null default now()
);

-- O que está à venda em cada obra. Sem preço do livro e sem antecipado, tudo é grátis.
create table shelf.work_sales (
    work_id             uuid primary key references shelf.works (id) on delete cascade,
    book_price_cents    int check (book_price_cents is null or book_price_cents >= 500),
    chapter_price_cents int check (chapter_price_cents is null or chapter_price_cents >= 100),
    free_chapters       int         not null default 0 check (free_chapters >= 0),
    early_days          int check (early_days is null or early_days between 1 and 365),
    updated_at          timestamptz not null default now()
);

-- Capítulo antecipado: só quem comprou lê até esta data; depois abre como os outros
alter table shelf.chapters add column early_until timestamptz;

-- Compras: o livro inteiro (chapter_id nulo) ou um capítulo avulso. Valores em centavos, congelados na compra.
create table shelf.purchases (
    id               uuid primary key,
    work_id          uuid        not null references shelf.works (id) on delete cascade,
    chapter_id       uuid references shelf.chapters (id) on delete set null,
    buyer_id         uuid        not null,
    author_id        uuid        not null,
    author_cents     int         not null,
    commission_cents int         not null,
    fee_cents        int         not null,
    total_cents      int         not null,
    commission_pct   int         not null,
    status           text        not null default 'pending'
        check (status in ('pending', 'paid', 'refunded', 'expired')),
    payment_id       text unique,
    invoice_url      text,
    created_at       timestamptz not null default now(),
    paid_at          timestamptz,
    refunded_at      timestamptz,
    refund_reason    text
);

create index purchases_buyer_idx on shelf.purchases (buyer_id, work_id) where status = 'paid';
create index purchases_author_idx on shelf.purchases (author_id, paid_at) where status in ('paid', 'refunded');

-- Capítulos pagos que cada comprador abriu (para o reembolso automático: até 20% lido)
create table shelf.chapter_reads (
    user_id    uuid        not null,
    chapter_id uuid        not null references shelf.chapters (id) on delete cascade,
    read_at    timestamptz not null default now(),
    primary key (user_id, chapter_id)
);
