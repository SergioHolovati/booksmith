-- Assinatura automática pelo Asaas (11/12/2026). Cada linha é uma assinatura no fornecedor; o plano que vale continua em
-- billing.subscriptions (o pagamento confirmado concede ou estende o prazo, com source = 'asaas').
create table billing.recurring (
    id           uuid primary key,
    user_id      uuid        not null,             -- referência lógica a identity.users
    provider     text        not null,             -- asaas | fake
    provider_id  text unique,                      -- sub_... no Asaas (null enquanto a criação não voltou)
    offer_key    text        not null,             -- escritor-mensal, autor-fundador...
    plan         text        not null,             -- ESCRITOR | AUTOR
    founder      boolean     not null default false,
    cycle        text        not null,             -- MONTHLY | YEARLY
    cents        integer     not null,
    status       text        not null,             -- pending (esperando o 1º pagamento) | active | canceled
    checkout_url text,                             -- a fatura do 1º pagamento (para voltar a ela)
    paid_until   timestamptz,                      -- fim do período pago (sem a tolerância)
    created_at   timestamptz not null default now(),
    canceled_at  timestamptz,
    cancel_reason text                             -- user | refund | unpaid | provider
);

-- No máximo uma assinatura aberta por pessoa
create unique index recurring_one_open on billing.recurring (user_id) where status in ('pending', 'active');
