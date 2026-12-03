-- Idioma da conta (02/12/2026, versão em inglês): pt-BR ou en. Nulo = ainda não escolhido; o app manda o idioma em
-- uso no aparelho e as contas antigas continuam em português.
alter table identity.users add column locale text check (locale in ('pt-BR', 'en'));
