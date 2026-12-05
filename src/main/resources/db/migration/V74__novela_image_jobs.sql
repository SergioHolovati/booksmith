-- Fila das imagens da novela (05/12/2026): rostos, folhas e quadros saem em segundo plano. O pedido volta na hora e a
-- tela consulta até a imagem sair; in_review diz que a moderação mandou a imagem para a revisão da equipe.
create table novela.image_jobs (
    id          uuid primary key,
    novela_id   uuid        not null references novela.novelas (id) on delete cascade,
    kind        text        not null check (kind in ('sheet', 'faces', 'world', 'frame')),
    target_id   uuid        not null,               -- o personagem, o cenário/objeto ou a cena
    status      text        not null check (status in ('running', 'done', 'failed')),
    error       text,
    image_id    uuid,
    in_review   boolean     not null default false,
    created_at  timestamptz not null default now(),
    finished_at timestamptz
);

create index image_jobs_novela on novela.image_jobs (novela_id, created_at desc);
-- A mesma imagem não é pedida duas vezes ao mesmo tempo
create unique index image_jobs_one_running on novela.image_jobs (novela_id, kind, target_id) where status = 'running';
