-- Novela em vídeo (30/11/2026): mais precisão nas cenas.
-- 1. O quadro de cada cena usa a folha de referência (padrão) ou o retrato de cada personagem.
alter table novela.scenes add column frame_reference text not null default 'sheets'
    check (frame_reference in ('sheets', 'portraits'));

-- 2. Momentos do livro: a IA separa os momentos que rendem cena (de um capítulo ou do livro inteiro) e o autor
--    escolhe quais viram roteiro; cada momento escolhido vira um episódio, escrito a partir do trecho dele.
create table novela.moments (
    id            uuid primary key,
    novela_id     uuid        not null references novela.novelas (id) on delete cascade,
    chapter_id    uuid,
    chapter_position int,
    chapter_title text,
    position      int         not null,
    title         text        not null,
    summary       text        not null,
    excerpt       text,
    character_ids uuid[]      not null default '{}',
    created_at    timestamptz not null
);

create index moments_novela on novela.moments (novela_id, chapter_position nulls first, position);

-- O episódio escrito a partir de um momento lembra qual (escrever de novo o mesmo momento troca só ele) e fica, no
-- capítulo, na ordem dos momentos
alter table novela.episodes
    add column moment_id       uuid,
    add column moment_position int;
