-- Novela em vídeo (30/11/2026): o roteiro pode ser escrito por capítulo (os episódios lembram de que capítulo vieram,
-- para reescrever só aquele e para ficar na ordem do livro) e o autor monta filmes com as cenas prontas que escolher
-- (o ffmpeg do contêiner isolado junta as cenas num MP4 só, com a narração em legenda).
alter table novela.episodes
    add column chapter_id       uuid,
    add column chapter_position int,
    add column chapter_title    text;

create table novela.films (
    id         uuid primary key,
    novela_id  uuid        not null references novela.novelas (id) on delete cascade,
    title      text        not null,
    scene_ids  uuid[]      not null,
    status     text        not null check (status in ('rendering', 'ready', 'failed')),
    url        text,
    error      text,
    seconds    numeric(6, 1),
    created_at timestamptz not null,
    updated_at timestamptz not null
);

create index films_novela_created on novela.films (novela_id, created_at desc);
