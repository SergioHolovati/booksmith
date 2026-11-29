-- Verificação de idade pelo CPF (29/11/2026): o CPF passa a ser obrigatório (users.document, só dígitos, único) e é
-- conferido na Receita (Serpro, Consulta CPF v3: CPF + data de nascimento). document_verified_at = conferido e a data
-- de nascimento bate; nulo = ainda não conferido (fornecedor fora do ar ou sem contrato). document_status = a
-- situação na Receita (0 Regular, 2 Suspensa, 4 Pendente…); document_name = o nome na Receita.
alter table identity.users add column document_verified_at timestamptz;
alter table identity.users add column document_status text;
alter table identity.users add column document_name text;

-- Estante: a faixa 18 passa a existir (violência e temas adultos), só para quem tem 18+ com a idade conferida.
-- Pornografia (explícita ou implícita) e sexualização de menores continuam proibidas em qualquer faixa: a revisão
-- automática marca BLOCKED e a obra não é publicada.
alter table shelf.works drop constraint works_rating_check;
alter table shelf.works add constraint works_rating_check check (rating in ('L', '10', '12', '14', '16', '18'));
alter table shelf.rating_checks drop constraint rating_checks_rating_check;
alter table shelf.rating_checks add constraint rating_checks_rating_check
    check (rating in ('L', '10', '12', '14', '16', '18', 'BLOCKED'));
