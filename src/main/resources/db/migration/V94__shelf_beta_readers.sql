-- Leitura beta (23/12/2026): a obra "private" só abre para o autor e para quem aceitou o convite dele. Fica fora da
-- vitrine, do sitemap, da página do autor, dos avisos a seguidores e da prévia de link (como a não listada), e o
-- endereço sozinho não basta: sem estar na lista, a leitura responde 403 shelf_private.
alter table shelf.works drop constraint works_visibility_check;
alter table shelf.works add constraint works_visibility_check check (visibility in ('public', 'unlisted', 'private'));

-- O link de convite da obra (um por vez; gerar outro desliga o anterior). O token é o segredo do link, como o
-- endereço da obra não listada.
create table shelf.beta_links (
    work_id    uuid primary key references shelf.works (id) on delete cascade,
    token      text        not null unique,
    created_at timestamptz not null default now()
);

-- Quem aceitou o convite. O autor vê o nome e pode tirar a pessoa.
create table shelf.beta_readers (
    work_id   uuid        not null references shelf.works (id) on delete cascade,
    user_id   uuid        not null,                -- referência lógica a identity.users
    joined_at timestamptz not null default now(),
    primary key (work_id, user_id)
);
create index beta_readers_user_idx on shelf.beta_readers (user_id);
