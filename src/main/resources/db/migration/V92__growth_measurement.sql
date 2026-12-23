-- Medição do começo (22/12/2026): cadastro com a origem do link, primeiro capítulo e retorno na semana 2, medidos no
-- próprio banco, sem pixel nem rastreador de anúncio.

-- Contas da equipe e de teste ficam fora da conta (marcadas na subida pela lista BOOKSMITH_INTERNAL_USERS)
alter table identity.users add column internal boolean not null default false;

-- De onde veio o cadastro: os parâmetros utm do link (convite, WhatsApp, anúncio). Sem link, nada.
create table identity.signup_origins (
    user_id      uuid primary key references identity.users (id) on delete cascade,
    utm_source   text,
    utm_campaign text,
    utm_content  text,
    created_at   timestamptz not null default now()
);

-- Palavras escritas pelo próprio autor no dia: só o que aumentou no salvamento, sem o texto colado, aceito da IA ou
-- importado. A coluna words (meta diária) continua sendo o saldo de escritas menos apagadas.
alter table manuscript.writing_days add column own_words int not null default 0;

-- Marcos que contam uma vez: primeiro capítulo = 300 palavras escritas pelo autor ou um capítulo importado
create table manuscript.milestones (
    owner_id   uuid        not null,
    kind       text        not null check (kind in ('first_chapter')),
    reached_at timestamptz not null default now(),
    primary key (owner_id, kind)
);
