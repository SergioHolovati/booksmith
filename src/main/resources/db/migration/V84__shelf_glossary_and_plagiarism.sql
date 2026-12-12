-- Estante (12/12/2026): glossário sem spoilers e checagem de plágio ao publicar.

-- Personagens e lugares do universo que aparecem no texto publicado, com o capítulo e a frase da primeira aparição.
-- O leitor vê só os que já apareceram até o capítulo em que está; o autor esconde o que quiser.
create table shelf.glossary (
    work_id        uuid    not null references shelf.works (id) on delete cascade,
    entity_id      uuid    not null,                 -- referência lógica a universe.entities
    kind           text    not null,                 -- character ou place
    name           text    not null,
    first_position int     not null,                 -- shelf.chapters.position da primeira aparição
    excerpt        text    not null,
    hidden         boolean not null default false,
    primary key (work_id, entity_id)
);

-- Impressões digitais dos capítulos publicados (trechos de 8 palavras, amostra de 1 em 4) para comparar ao publicar.
create table shelf.chapter_prints (
    work_id           uuid   not null,
    source_chapter_id uuid   not null,
    hash              bigint not null,
    primary key (work_id, source_chapter_id, hash),
    foreign key (work_id, source_chapter_id) references shelf.chapters (work_id, source_chapter_id) on delete cascade
);

create index chapter_prints_hash_idx on shelf.chapter_prints (hash);
