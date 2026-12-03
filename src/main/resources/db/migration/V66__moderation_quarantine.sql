-- Quarentena da moderação: a imagem (ou o vídeo da novela) recusada na hora passa a ficar guardada numa pasta que só a
-- equipe abre (<dono>/quarantine/...), por 30 dias, para o moderador conferir. "released" = o moderador liberou: o
-- mesmo arquivo passa a entrar para aquela pessoa (media.moderation_allowed) e o vídeo da novela vira o vídeo da cena.
alter table media.image_reviews drop constraint image_reviews_status_check;
alter table media.image_reviews add constraint image_reviews_status_check
    check (status in ('pending', 'blocked', 'kept', 'removed', 'released'));
alter table media.image_reviews add column content_hash text;
-- A que a imagem pertence, quando se sabe (a cena da novela, no vídeo)
alter table media.image_reviews add column subject_id uuid;

create table media.moderation_allowed (
    owner_id     uuid not null,
    content_hash text not null,
    review_id    uuid,
    created_at   timestamptz not null default now(),
    primary key (owner_id, content_hash)
);
