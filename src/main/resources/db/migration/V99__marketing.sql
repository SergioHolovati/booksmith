-- Marketing do livro (29/12/2026), nível 1: o autor faz o próprio marketing e o app guia.
-- O kit da marca (o que diz quem é o livro), a página pública do livro (/l/<endereço>) e o calendário de posts.
create schema if not exists marketing;

-- O kit em JSON (logline, sinopses, slogan, ganchos, público, referências, tom, cores): o app confere os tamanhos.
create table marketing.kits (
    book_id    uuid        primary key references manuscript.books (id) on delete cascade,
    owner_id   uuid        not null,
    kit        jsonb       not null check (octet_length(kit::text) <= 20000),
    updated_at timestamptz not null default now()
);

-- A página pública: publicada ou não, o endereço (único: minúsculas, números e hífen), os links das lojas e a capa
-- no momento da publicação (só ela abre sem conta). Visitas e cliques por loja, sem dado de quem visitou.
create table marketing.pages (
    book_id    uuid        primary key references manuscript.books (id) on delete cascade,
    owner_id   uuid        not null,
    slug       text        not null unique check (slug ~ '^[a-z0-9][a-z0-9-]{1,58}[a-z0-9]$'),
    published  boolean     not null default false,
    cover_url  text,
    links      jsonb       not null default '[]' check (octet_length(links::text) <= 5000),
    views      bigint      not null default 0,
    clicks     jsonb       not null default '{}',
    updated_at timestamptz not null default now()
);

create table marketing.posts (
    id         uuid        primary key,
    book_id    uuid        not null references manuscript.books (id) on delete cascade,
    owner_id   uuid        not null,
    day        int         not null check (day between 1 and 30),
    kind       text        not null check (kind in ('image', 'carousel', 'video', 'quote', 'behind')),
    idea       text        check (char_length(idea) <= 300),
    caption    text        not null check (char_length(caption) <= 1500),
    hashtags   jsonb       not null default '[]',
    post_time  text        check (post_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'),
    posted_at  timestamptz,
    created_at timestamptz not null default now(),
    unique (book_id, day)
);

create index posts_owner_idx on marketing.posts (owner_id);
