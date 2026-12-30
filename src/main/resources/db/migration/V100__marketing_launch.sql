-- Marketing do livro, parte 2 (30/12/2026): imagem pronta dos posts, página que forma leitores e plano de lançamento.

-- A frase que vai escrita na imagem do post (o app desenha a imagem no aparelho com as cores do kit).
alter table marketing.posts add column card_text text check (char_length(card_text) <= 160);

-- Na página: o primeiro capítulo para ler ali (cópia do momento em que publicou, a mesma que passou na conferência),
-- o que os leitores disseram (até 3, o autor escreve) e o "me avise do lançamento".
alter table marketing.pages
    add column sample_on    boolean not null default false,
    add column sample_title text check (char_length(sample_title) <= 200),
    add column sample_text  text check (char_length(sample_text) <= 30000),
    add column praise       jsonb   not null default '[]' check (octet_length(praise::text) <= 3000),
    add column leads_open   boolean not null default false;

-- Quem pediu aviso do lançamento: só o e-mail, com o aceite, para o autor avisar. Sai junto com o livro.
create table marketing.leads (
    id         uuid        primary key,
    book_id    uuid        not null references manuscript.books (id) on delete cascade,
    email      text        not null check (char_length(email) <= 254),
    created_at timestamptz not null default now()
);

create unique index leads_book_email_idx on marketing.leads (book_id, lower(email));

-- O plano de lançamento: a data, os textos que a IA monta (descrição da loja, palavras-chave, release…) e as
-- tarefas que o autor já fez (a lista vem do app; aqui só os códigos marcados).
create table marketing.launches (
    book_id     uuid        primary key references manuscript.books (id) on delete cascade,
    owner_id    uuid        not null,
    launch_date date,
    texts       jsonb       check (octet_length(texts::text) <= 30000),
    done        jsonb       not null default '[]' check (octet_length(done::text) <= 3000),
    updated_at  timestamptz not null default now()
);
