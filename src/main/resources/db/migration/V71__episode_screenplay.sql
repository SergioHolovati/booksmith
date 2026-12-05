-- O roteiro em duas etapas (05/12/2026): a IA escreve primeiro o roteiro de cada episódio, em texto, que o autor lê,
-- ajusta e aprova; só depois as cenas saem desse roteiro.
alter table novela.episodes add column screenplay text;

-- Cada cena tem a própria duração (5, 10 ou 15 segundos); vazio = a duração padrão do gerador.
alter table novela.scenes add column seconds int check (seconds in (5, 10, 15));
