-- Novela em vídeo (30/11/2026): o vídeo de cada cena tem som e fala (Seedance). A narração da cena é dita por quem
-- fala (um personagem do elenco; null = o narrador, em off), com o tipo de voz que o autor descrever
-- (ex.: "voz de menina de 8 anos").
alter table novela.scenes
    add column speaker_id uuid,
    add column voice      text;
