-- Novela em vídeo, partes 2 e 3 (30/11/2026): o roteiro (episódios e cenas de 5 segundos, que o autor edita e
-- aprova), o quadro de storyboard de cada cena (imagem que o autor aprova antes de gastar com vídeo) e o vídeo da cena.
create table novela.episodes (
    id          uuid primary key,
    novela_id   uuid        not null references novela.novelas (id) on delete cascade,
    number      int         not null,
    title       text        not null,
    synopsis    text,
    approved_at timestamptz,
    created_at  timestamptz not null,
    updated_at  timestamptz not null,
    unique (novela_id, number)
);

create table novela.scenes (
    id                 uuid primary key,
    episode_id         uuid        not null references novela.episodes (id) on delete cascade,
    position           int         not null,
    description        text        not null,
    narration          text,
    character_ids      uuid[]      not null default '{}',
    frame_image_id     uuid,
    frame_approved_at  timestamptz,
    video_status       text check (video_status in ('queued', 'ready', 'failed', 'moderated')),
    video_status_url   text,
    video_response_url text,
    video_url          text,
    video_error        text,
    video_seconds      int,
    video_requested_at timestamptz,
    updated_at         timestamptz not null,
    unique (episode_id, position)
);

create index scenes_video_pending on novela.scenes (video_requested_at) where video_status = 'queued';

-- O quadro do storyboard é uma geração de imagem (conta na cota, ou não, para quem é ilimitado)
alter table assist.image_generations drop constraint image_generations_kind_ck;
alter table assist.image_generations
    add constraint image_generations_kind_ck check (kind in ('portrait', 'scene', 'cover', 'sheet', 'frame'));
