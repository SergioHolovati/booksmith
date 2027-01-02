-- Dicas ao abrir o app ("Você sabia que...") e newsletter quinzenal (01/01/2027).
create schema if not exists engagement;

-- Escolhas de cada conta. Sem linha: dicas ligadas e newsletter desligada (a newsletter só com consentimento).
create table engagement.preferences (
    user_id           uuid primary key,              -- referência lógica a identity.users
    tips              boolean     not null default true,
    newsletter        boolean     not null default false,
    newsletter_at     timestamptz,                   -- quando aceitou (consentimento)
    newsletter_source text check (newsletter_source in ('popup', 'profile')),
    unsubscribe_token uuid        not null unique default gen_random_uuid(),
    updated_at        timestamptz not null default now()
);

-- Cada edição: montada sozinha a cada 14 dias como rascunho; a equipe revisa e envia.
create table engagement.newsletter_issues (
    id          uuid primary key,
    number      int         not null unique,
    subject_pt  text        not null check (length(subject_pt) between 1 and 150),
    intro_pt    text        not null default '' check (length(intro_pt) <= 3000),
    news_pt     text        not null default '' check (length(news_pt) <= 5000),
    subject_en  text        not null check (length(subject_en) between 1 and 150),
    intro_en    text        not null default '' check (length(intro_en) <= 3000),
    news_en     text        not null default '' check (length(news_en) <= 5000),
    tips        jsonb       not null default '[]'::jsonb,   -- ids das dicas da edição
    status      text        not null default 'draft' check (status in ('draft', 'sending', 'sent')),
    created_at  timestamptz not null default now(),
    sent_at     timestamptz,
    sent_by     text
);

-- Quem recebeu cada edição: o envio pode ser retomado sem mandar duas vezes.
create table engagement.newsletter_deliveries (
    issue_id uuid        not null references engagement.newsletter_issues (id) on delete cascade,
    user_id  uuid        not null,
    sent_at  timestamptz not null default now(),
    error    text,
    primary key (issue_id, user_id)
);
