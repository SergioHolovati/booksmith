-- A fila das imagens da novela vai para o Redis (10/12/2026): o pedido inteiro fica na linha, para qualquer servidor
-- gerar (e retomar a que ficou para trás), e started_at separa a espera na fila da geração em si.
alter table novela.image_jobs
    add column owner_id   uuid,
    add column book_id    uuid,
    add column change     text,
    add column reference  text,
    add column locale     text,
    add column started_at timestamptz;

-- O teto por pessoa conta as que estão na fila ou gerando
create index image_jobs_owner_running on novela.image_jobs (owner_id) where status = 'running';
