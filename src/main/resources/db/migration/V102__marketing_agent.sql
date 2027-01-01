-- Agente de marketing (01/01/2027): a conversa do autor com o agente sobre a divulgação de cada livro, as ações que
-- o agente propõe (o autor aceita ou dispensa) e os contatos que ele encontra (clubes, podcasts, eventos, livrarias).

-- Falas da conversa. role: author (o autor), agent (a resposta), digest (o resumo semanal automático).
-- searches: quantas buscas na internet a resposta fez (para o limite do dia). stats: no resumo, os números da página
-- naquele momento (visitas e cliques), para comparar com a semana seguinte.
create table marketing.agent_messages (
    id         uuid        primary key,
    book_id    uuid        not null references manuscript.books (id) on delete cascade,
    owner_id   uuid        not null,
    role       text        not null check (role in ('author', 'agent', 'digest')),
    text       text        not null check (char_length(text) <= 20000),
    sources    jsonb       not null default '[]' check (octet_length(sources::text) <= 10000),
    searches   int         not null default 0 check (searches >= 0),
    stats      jsonb,
    created_at timestamptz not null default now()
);
create index agent_messages_book_idx on marketing.agent_messages (book_id, created_at desc);
create index agent_messages_owner_idx on marketing.agent_messages (owner_id, created_at desc);

-- Ações propostas: posts para o calendário, ajuste do kit, contatos, data do lançamento.
create table marketing.agent_actions (
    id         uuid        primary key,
    message_id uuid        not null references marketing.agent_messages (id) on delete cascade,
    book_id    uuid        not null references manuscript.books (id) on delete cascade,
    owner_id   uuid        not null,
    kind       text        not null check (kind in ('posts', 'kit', 'contacts', 'launch_date')),
    payload    jsonb       not null check (octet_length(payload::text) <= 30000),
    status     text        not null default 'proposed' check (status in ('proposed', 'applied', 'dismissed')),
    created_at timestamptz not null default now(),
    decided_at timestamptz
);
create index agent_actions_message_idx on marketing.agent_actions (message_id);

-- Contatos para divulgar o livro. status: todo (a procurar), contacted (procurado), done (deu certo ou encerrado).
create table marketing.contacts (
    id         uuid        primary key,
    book_id    uuid        not null references manuscript.books (id) on delete cascade,
    owner_id   uuid        not null,
    kind       text        not null check (kind in ('club', 'podcast', 'event', 'bookstore', 'press', 'influencer',
                                                    'other')),
    name       text        not null check (char_length(name) between 1 and 120),
    url        text        check (url ~ '^https://' and char_length(url) <= 500),
    city       text        check (char_length(city) <= 80),
    note       text        check (char_length(note) <= 500),
    status     text        not null default 'todo' check (status in ('todo', 'contacted', 'done')),
    created_at timestamptz not null default now()
);
create index contacts_book_idx on marketing.contacts (book_id, created_at);
