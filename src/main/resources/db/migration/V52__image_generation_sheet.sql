-- Novela: a folha de referência do personagem também é uma geração de imagem (conta na cota semanal).
alter table assist.image_generations drop constraint image_generations_kind_ck;
alter table assist.image_generations
    add constraint image_generations_kind_ck check (kind in ('portrait', 'scene', 'cover', 'sheet'));
