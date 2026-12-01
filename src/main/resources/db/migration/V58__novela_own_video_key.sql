-- Chave da fal.ai do próprio autor (30/11/2026): o vídeo da novela sai da conta dele, que controla o saldo. A chave
-- fica criptografada (SecretBox, AES-256-GCM, a chave de criptografia fora do banco); só os 4 últimos caracteres
-- aparecem na tela. Excluir a conta apaga a chave junto.
create table novela.video_keys (
    owner_id   uuid primary key references identity.users (id) on delete cascade,
    sealed     text        not null,
    hint       text        not null,
    created_at timestamptz not null,
    updated_at timestamptz not null
);

-- O vídeo da cena foi pedido com a chave do autor: o acompanhamento consulta com a mesma chave
alter table novela.scenes add column video_own_key boolean not null default false;
