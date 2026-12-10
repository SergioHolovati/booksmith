-- A folha de cenário e objeto da novela (05/12/2026) grava a geração com o tipo "world", que a regra não aceitava:
-- a imagem saía (e era paga ao gerador), mas a gravação falhava e a folha ficava como "não deu para gerar".
alter table assist.image_generations drop constraint image_generations_kind_ck;
alter table assist.image_generations
    add constraint image_generations_kind_ck check (kind in ('portrait', 'scene', 'cover', 'sheet', 'frame', 'world'));
