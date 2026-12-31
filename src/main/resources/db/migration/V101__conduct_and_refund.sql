-- Conduta (31/12/2026): strikes por violação (moderação, política de uso, abuso de IA, reembolso abusivo) e
-- banimento com 3 strikes ativos. O sistema só sugere; o strike vale quando a equipe confirma. Cada strike vale 12
-- meses. A conta banida fica congelada (nada é apagado) e a equipe pode desbanir.
create schema if not exists conduct;

create table conduct.strikes (
    id           uuid        primary key,
    user_id      uuid        not null,             -- referência lógica a identity.users
    kind         text        not null check (kind in ('moderation', 'policy', 'ai_abuse', 'refund_abuse', 'other')),
    reason       text        not null,             -- o que a pessoa vai ler no aviso
    ref          text,                             -- de onde veio (a imagem, a denúncia, o reembolso…)
    status       text        not null check (status in ('suggested', 'active', 'dismissed', 'removed')),
    suggested_by text        not null default 'system', -- system | staff
    created_at   timestamptz not null default now(),
    decided_at   timestamptz,
    decided_by   uuid,                             -- identity.staff_members
    expires_at   timestamptz,                      -- 12 meses depois de confirmado
    note         text                              -- anotação interna da equipe (a pessoa não vê)
);

-- O mesmo sinal (mesma origem) não vira duas sugestões
create unique index strikes_signal_once on conduct.strikes (kind, ref) where ref is not null;
create index strikes_user_idx on conduct.strikes (user_id, status);
create index strikes_suggested_idx on conduct.strikes (created_at) where status = 'suggested';

-- Banimento: login bloqueado e sessões encerradas; nada é apagado
alter table identity.users add column banned_at timestamptz;
alter table identity.users add column ban_reason text;

-- Reembolso por arrependimento (7 dias do 1º pagamento): o pagamento que dá para estornar
alter table billing.recurring add column first_payment_id text;
alter table billing.recurring add column first_paid_at timestamptz;
