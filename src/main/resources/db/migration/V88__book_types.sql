-- Catálogo de tipos de livro (16/12/2026, levantamento-tipos-de-literatura.md): entram contos e crônicas, cordel,
-- vida real (biografia, autobiografia, memórias, diário, reportagem), ensaio, acadêmico, manual e receitas. O que
-- cada tipo mostra e o que a IA confere fica em src/main/resources/book-types/.
alter table manuscript.books drop constraint books_genre_ck;
alter table manuscript.books add constraint books_genre_ck
    check (genre in ('FICTION', 'SHORT_STORIES', 'CHILDREN', 'POETRY', 'CORDEL', 'BIOGRAPHY', 'AUTOBIOGRAPHY',
                     'MEMOIR', 'DIARY', 'REPORTAGE', 'SELF_HELP', 'ESSAY', 'CHRISTIAN', 'SPIRITUAL', 'EDUCATIONAL',
                     'ACADEMIC', 'MANUAL', 'RECIPES', 'OTHER'));
