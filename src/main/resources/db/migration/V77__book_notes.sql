-- Notas do livro (06/12/2026): as do autor e as respostas da IA sobre o texto (pergunta ao livro, revisão, ideias),
-- salvas na hora para não se perderem. Diferente das notas de capítulo (V17), não ficam presas a um trecho.
create table manuscript.book_notes (
    id          uuid primary key,
    book_id     uuid        not null references manuscript.books (id) on delete cascade,
    owner_id    uuid        not null,
    source      text        not null check (source in ('author', 'ask', 'review', 'ideas')),
    title       text,
    body        text        not null,
    chapter_id  uuid        references manuscript.chapters (id) on delete set null,
    pinned      boolean     not null default false,
    created_at  timestamptz not null default now(),
    updated_at  timestamptz not null default now()
);

create index book_notes_book_idx on manuscript.book_notes (book_id, pinned desc, created_at desc);
