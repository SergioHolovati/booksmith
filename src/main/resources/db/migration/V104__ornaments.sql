-- Ornamentos de canto criados com IA a partir do livro (01/01/2027): cada um é a metade de cima de um canto, em
-- traços conferidos (nunca SVG cru); o desenho sai em PNG no servidor. "Meus ornamentos" = os da conta; a biblioteca
-- da casa = os que a equipe escolheu (house), para todos. Apagar só esconde (deleted_at): o PDF e a Estante de quem
-- já usa continuam com o desenho.
create table manuscript.ornaments (
    id         uuid primary key,
    owner_id   uuid        not null,
    book_id    uuid,
    name       text        not null check (char_length(name) between 1 and 60),
    motif      text        not null default '' check (char_length(motif) <= 300),
    strokes    jsonb       not null,
    house      boolean     not null default false,
    created_at timestamptz not null default now(),
    deleted_at timestamptz
);

create index ornaments_owner_idx on manuscript.ornaments (owner_id, created_at desc) where deleted_at is null;
create index ornaments_house_idx on manuscript.ornaments (created_at desc) where house and deleted_at is null;
