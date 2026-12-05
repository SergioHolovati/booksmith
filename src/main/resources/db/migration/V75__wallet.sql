-- Créditos pré-pagos (05/12/2026): o vídeo da novela (e, depois, outros usos pagos) usa créditos da conta, comprados
-- em pacotes. O crédito é uma unidade de uso do serviço, não dinheiro: a tela nunca mostra valor em reais do que a
-- pessoa tem, só quantos créditos. Nunca negativo: os créditos são reservados antes de pedir ao fornecedor e só são
-- usados quando o vídeo fica pronto; falha ou recusa da moderação devolve a reserva.
create table billing.wallets (
    user_id        uuid primary key,            -- referência lógica a identity.users
    balance        bigint      not null default 0 check (balance >= 0),   -- créditos
    updated_at     timestamptz not null default now()
);

-- O extrato: cada entrada e saída de créditos. credits positivo entra, negativo sai.
--   topup   pacote pago (Pix)              grant   bônus do pacote ou créditos dados pela equipe (cortesia, compensação)
--   hold    reserva de um uso (status held -> captured, ou released com a devolução)
create table billing.wallet_entries (
    id            uuid primary key,
    user_id       uuid        not null,
    kind          text        not null check (kind in ('topup', 'grant', 'hold')),
    status        text        not null check (status in ('posted', 'held', 'captured', 'released')),
    credits       bigint      not null,
    reason        text        not null,         -- novela_video, pix, cortesia…
    ref_id        uuid,                         -- a cena, a recarga…
    note          text,
    created_by    uuid,                         -- funcionário, no grant
    created_at    timestamptz not null default now(),
    settled_at    timestamptz
);
create index wallet_entries_user on billing.wallet_entries (user_id, created_at desc);
create index wallet_entries_held on billing.wallet_entries (created_at) where status = 'held';

-- Compras de pacote por Pix (Asaas). A confirmação chega pelo webhook; os créditos entram uma vez só (status paid).
-- amount_cents é o preço pago (para a contabilidade e o backoffice), não aparece para o cliente como saldo.
create table billing.wallet_topups (
    id                  uuid primary key,
    user_id             uuid        not null,
    amount_cents        bigint      not null check (amount_cents > 0),
    credits             bigint      not null check (credits > 0),
    bonus_credits       bigint      not null default 0,
    status              text        not null check (status in ('pending', 'paid', 'expired', 'failed')),
    provider            text        not null,   -- asaas | fake
    provider_payment_id text unique,
    pix_payload         text,                   -- copia e cola
    pix_image           text,                   -- QR code em base64 (PNG)
    expires_at          timestamptz,
    created_at          timestamptz not null default now(),
    paid_at             timestamptz
);
create index wallet_topups_user on billing.wallet_topups (user_id, created_at desc);

-- O cliente no Asaas de cada conta (criado na primeira recarga).
create table billing.payment_customers (
    user_id      uuid primary key,
    provider     text not null,
    customer_id  text not null,
    created_at   timestamptz not null default now()
);

-- A reserva de créditos do vídeo da cena, para usar quando ficar pronto ou devolver.
alter table novela.scenes add column video_hold_id uuid;
-- Rascunho em 480p (mais barato) ou null = a resolução configurada do gerador
alter table novela.scenes add column video_resolution text;
