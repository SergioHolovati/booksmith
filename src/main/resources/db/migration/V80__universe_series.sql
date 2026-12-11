-- Série: o mesmo universo, para livros que não são ficção (cristão, espiritual, autoajuda, educativo, outro).
-- Muda o nome e as ferramentas na tela (sem personagens, lugares nem linha do tempo); os dados ficam guardados e
-- voltam se a série virar universo de novo.
alter table universe.universes
    add column kind         text not null default 'universe',
    add column series_genre text;

alter table universe.universes
    add constraint universes_kind_ck check (kind in ('universe', 'series')),
    add constraint universes_series_genre_ck check (
        (kind = 'universe' and series_genre is null)
        or (kind = 'series' and series_genre in ('CHRISTIAN', 'SPIRITUAL', 'SELF_HELP', 'EDUCATIONAL', 'OTHER')));
