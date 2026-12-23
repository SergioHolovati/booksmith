-- Estatísticas por capítulo (23/12/2026): quantas pessoas abriram cada capítulo publicado, por dia.
-- Cada pessoa conta uma vez por capítulo e por dia (a trava fica no Redis, com prazo de 26 h, sem guardar IP);
-- aqui fica só o total. O autor lendo a própria obra não conta.
create table shelf.chapter_views (
    chapter_id uuid not null references shelf.chapters (id) on delete cascade,
    day        date not null,
    readers    int  not null default 0,
    primary key (chapter_id, day)
);
