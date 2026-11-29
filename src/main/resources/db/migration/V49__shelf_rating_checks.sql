-- Estante: conferência automática da classificação indicativa ao publicar. O resultado de cada texto fica guardado
-- pelo hash do HTML publicado: republicar sem mudar o capítulo não chama a IA de novo, e a conferência não se perde
-- quando a publicação é recusada (classificação baixa demais).
create table shelf.rating_checks (
    hash       text primary key,              -- sha-256 do HTML publicado do capítulo
    rating     text        not null check (rating in ('L', '10', '12', '14', '16', '18')),
    warnings   text[]      not null default '{}',
    reason     text        not null default '',
    checked_at timestamptz not null default now()
);

-- A moderação decidiu a classificação da obra: as conferências anteriores deixam de valer para ela (só o que for
-- publicado ou mudado depois é conferido de novo).
alter table shelf.works add column rating_reviewed_at timestamptz;
