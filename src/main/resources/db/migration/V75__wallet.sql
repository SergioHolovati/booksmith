-- Saldo pré-pago (05/12/2026): o vídeo da novela (e, depois, outros usos pagos) sai do saldo da conta, em reais.
-- Nunca negativo: o valor é reservado antes de pedir ao fornecedor e só vira cobrança quando o vídeo fica pronto;
-- falha ou recusa da moderação devolve a reserva.
create table billing.wallets (
    user_id        uuid primary key,            -- referência lógica a identity.users
    balance_cents  bigint      not null default 0 check (balance_cents >= 0),
    updated_at     timestamptz not null default now()
);

-- O extrato: cada entrada e saída. amount_cents positivo entra no saldo, negativo sai.
--   topup   recarga paga (Pix)             grant   crédito dado pela equipe (cortesia, compensação)
--   hold    reserva de um uso (status held -> captured, ou released com a devolução)
create table billing.wallet_entries (
    id            uuid primary key,
    user_id       uuid        not null,
    kind          text        not null check (kind in ('topup', 'grant', 'hold')),
    status        text        not null check (status in ('posted', 'held', 'captured', 'released')),
    amount_cents  bigint      not null,
    reason        text        not null,         -- novela_video, pix, cortesia…
    ref_id        uuid,                         -- a cena, a recarga…
    note          text,
    created_by    uuid,                         -- funcionário, no grant
    created_at    timestamptz not null default now(),
    settled_at    timestamptz
);
create index wallet_entries_user on billing.wallet_entries (user_id, created_at desc);
create index wallet_entries_held on billing.wallet_entries (created_at) where status = 'held';

-- Recargas por Pix (Asaas). A confirmação chega pelo webhook; o crédito entra uma vez só (status paid).
create table billing.wallet_topups (
    id                  uuid primary key,
    user_id             uuid        not null,
    amount_cents        bigint      not null check (amount_cents > 0),
    bonus_cents         bigint      not null default 0,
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

-- A reserva do vídeo da cena, para cobrar quando ficar pronto ou devolver.
alter table novela.scenes add column video_hold_id uuid;
-- Rascunho em 480p (mais barato) ou null = a resolução configurada do gerador
alter table novela.scenes add column video_resolution text;
