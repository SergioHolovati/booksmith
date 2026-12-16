-- Livro de poesia (16/12/2026): cada capítulo é um poema, cada parágrafo uma estrofe e cada quebra de linha um verso.
alter table manuscript.books drop constraint books_genre_ck;
alter table manuscript.books add constraint books_genre_ck
    check (genre in ('FICTION', 'CHRISTIAN', 'SELF_HELP', 'SPIRITUAL', 'EDUCATIONAL', 'CHILDREN', 'POETRY', 'OTHER'));
