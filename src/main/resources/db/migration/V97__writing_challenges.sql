-- Desafio de escrita do mês (24/12/2026): a pessoa entra no desafio do mês com uma meta de palavras; o progresso é
-- só o que ela escreveu no editor (own_words: sem texto colado, aceito da IA ou importado). Sem prêmio: quem completa
-- ganha o selo do mês, que aparece no perfil de autor da Estante.
create table manuscript.challenge_entries (
    owner_id     uuid        not null,
    challenge    text        not null check (challenge ~ '^[0-9]{4}-[0-9]{2}$'), -- o mês: 2027-01
    goal_words   int         not null check (goal_words between 1000 and 200000),
    joined_at    timestamptz not null default now(),
    completed_at timestamptz,
    primary key (owner_id, challenge)
);

create index challenge_entries_month_idx on manuscript.challenge_entries (challenge);
