-- Custo da operação em tempo real (backoffice > Custos): cada uso pago de um fornecedor vira um lançamento na hora
-- (Claude por tokens, FLUX por créditos, fal.ai por segundo de vídeo), mais os custos fixos do mês.
create schema if not exists ops;

create table ops.cost_events (
    id              uuid          primary key default gen_random_uuid(),
    provider        text          not null,            -- anthropic, bfl, fal
    item            text          not null,            -- o modelo (claude-opus-5-5, flux-2-pro, seedance…)
    kind            text,                              -- o uso (script, sheet, video…)
    user_id         uuid,                              -- quem gerou (null: tarefa do sistema)
    quantity        numeric(14,4) not null default 0,  -- tokens, créditos ou segundos
    unit            text          not null,            -- tokens, credits, seconds
    usd             numeric(12,6) not null,
    paid_by_author  boolean       not null default false, -- vídeo pela chave da fal.ai do autor: não é custo nosso
    created_at      timestamptz   not null default now()
);
create index cost_events_created on ops.cost_events (created_at);

-- Servidor, domínio, e-mail, contabilidade…: o valor do mês, em reais ou dólares
create table ops.fixed_costs (
    id          uuid          primary key default gen_random_uuid(),
    name        text          not null,
    amount      numeric(12,2) not null check (amount >= 0),
    currency    text          not null check (currency in ('BRL', 'USD')),
    active      boolean       not null default true,
    created_at  timestamptz   not null default now(),
    updated_at  timestamptz   not null default now()
);

-- A cotação usada para mostrar tudo em reais (uma linha só)
create table ops.cost_settings (
    id          int           primary key default 1 check (id = 1),
    usd_brl     numeric(8,4)  not null default 5.40,
    updated_at  timestamptz   not null default now()
);
insert into ops.cost_settings (id) values (1);

-- O histórico das ilustrações já tem o custo (1 crédito da BFL = US$ 0,01)
insert into ops.cost_events (provider, item, kind, user_id, quantity, unit, usd, created_at)
select 'bfl', model, kind, user_id, cost_credits, 'credits', cost_credits * 0.01, created_at
  from assist.image_generations
 where cost_credits is not null and cost_credits > 0;
