-- Gêneros literários do livro (até 3, da lista fixa em LiteraryGenres), além do tipo de livro (genre).
-- A Estante copia na publicação e filtra por eles; o fandom vira filtro clicável.
alter table manuscript.books add column literary_genres text[] not null default '{}';
alter table shelf.works add column literary_genres text[] not null default '{}';
create index works_literary_genres_idx on shelf.works using gin (literary_genres);
create index works_fandom_lower_idx on shelf.works (lower(fandom)) where fandom is not null;
