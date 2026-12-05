-- O mundo da novela (05/12/2026): os cenários e os objetos que se repetem nas cenas, cada um com uma folha de
-- referência aprovada pelo autor, como a do elenco. A cena marca quais aparecem nela, e o quadro e o vídeo levam as
-- folhas como referência: o mesmo lugar e o mesmo objeto saem iguais de um episódio para outro.
create table novela.world_items (
    id               uuid primary key,
    novela_id        uuid        not null references novela.novelas (id) on delete cascade,
    kind             text        not null check (kind in ('location', 'prop')),
    name             text        not null,
    description      text        not null,
    sheet_image_id   uuid,                      -- a folha (galeria do universo)
    example_image_id uuid,                      -- a imagem de exemplo do autor (opcional)
    approved_at      timestamptz,               -- aprovada: é ela que o quadro e o vídeo usam
    created_at       timestamptz not null default now(),
    updated_at       timestamptz not null default now()
);

create unique index world_items_name on novela.world_items (novela_id, kind, lower(name));

-- Os cenários e objetos que aparecem na cena (ids de novela.world_items; um apagado some na leitura)
alter table novela.scenes add column world_ids uuid[] not null default '{}';
