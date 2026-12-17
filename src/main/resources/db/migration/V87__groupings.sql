-- Agrupamentos (16/12/2026). O livro nasce avulso: o "universo" que ele ganha ao nascer passa a ser o caderno do
-- livro (kind 'book'), onde moram as fichas, as notas e as imagens, e não aparece como universo. Juntar livros é
-- opcional e de três jeitos: universo (mundo inventado), série (sequência com as mesmas pessoas) e coleção (mesmo
-- tema, sem enredo em comum: Matemática 1, 2 e 3). Trocar de um para o outro não apaga nada.
alter table universe.universes
    drop constraint universes_series_genre_ck,
    drop constraint universes_kind_ck;

alter table universe.universes
    add constraint universes_kind_ck check (kind in ('book', 'universe', 'series', 'collection'));

-- As séries de antes (livros que não são ficção, sem personagens) são o que agora se chama coleção. O gênero da
-- série deixa de ser obrigatório (o tipo vem dos livros).
update universe.universes set kind = 'collection', series_genre = null where kind = 'series';

-- Os universos que nasceram com um livro e nunca foram usados como mundo (construtor vazio, sem mapa) viram o
-- caderno desse livro. Os que têm mais de um livro, os criados à parte (sem livro) e as séries ficam como estão.
update universe.universes u
set kind = 'book'
where u.kind = 'universe'
  and u.details = '{}'::jsonb
  and u.map_url is null
  and (select count(*) from manuscript.books b where b.universe_id = u.id) = 1;
