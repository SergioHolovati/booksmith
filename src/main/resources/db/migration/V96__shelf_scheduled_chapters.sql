-- Agendamento de capítulos (24/12/2026): o autor marca a data e a hora; na hora, a API publica o capítulo como ele
-- estiver no editor, com as mesmas conferências da publicação (moderação, plágio, classificação) e o aviso aos
-- seguidores. Até lá o capítulo não existe em shelf.chapters: nenhuma leitura o encontra.
create table shelf.scheduled_chapters (
    work_id           uuid        not null references shelf.works (id) on delete cascade,
    source_chapter_id uuid        not null,          -- referência lógica a manuscript.chapters
    release_at        timestamptz not null,
    created_at        timestamptz not null default now(),
    -- Falha passageira (IA da classificação fora do ar…): tenta de novo no minuto seguinte, até 5 vezes
    attempts          int         not null default 0,
    -- A publicação na hora marcada foi recusada: o motivo fica para o autor ver e corrigir (e vai por e-mail)
    failed_code       text,
    failed_detail     text,
    failed_at         timestamptz,
    primary key (work_id, source_chapter_id)
);

create index scheduled_chapters_due_idx on shelf.scheduled_chapters (release_at) where failed_at is null;
