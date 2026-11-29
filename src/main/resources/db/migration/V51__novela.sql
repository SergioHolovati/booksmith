-- Novela em vídeo (29/11/2026, parte 1: elenco). Uma novela por livro (só obra original): o estilo visual e, para
-- cada personagem do universo do livro, a folha de referência aprovada pelo autor. O roteiro e os vídeos vêm nas
-- próximas partes.
create schema if not exists novela;

create table novela.novelas (
    id         uuid primary key,
    book_id    uuid        not null unique,     -- referência lógica a manuscript.books
    owner_id   uuid        not null,            -- referência lógica a identity.users
    style      text        not null check (style in ('anime', 'realistic', 'render3d', 'watercolor', 'comic')),
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now()
);

create table novela.cast_members (
    novela_id      uuid        not null references novela.novelas (id) on delete cascade,
    character_id   uuid        not null,        -- referência lógica a universe.entities
    sheet_image_id uuid,                        -- a folha de referência (galeria do universo)
    approved_at    timestamptz,                 -- o autor aprovou: é ela que o vídeo vai usar
    updated_at     timestamptz not null default now(),
    primary key (novela_id, character_id)
);
