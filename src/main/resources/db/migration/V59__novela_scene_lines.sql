-- Falas da cena em ordem (01/12/2026): o autor escreve o diálogo como num roteiro (Narrador:, Monstro:, Lia:), cada
-- fala com quem diz (do elenco e presente na cena; null = o narrador), o texto e a voz. A narração da cena vira a
-- legenda (as falas juntas); speaker_id e voice ficam iguais aos da primeira fala.
alter table novela.scenes add column lines jsonb not null default '[]';

update novela.scenes
   set lines = jsonb_build_array(jsonb_build_object('speakerId', speaker_id, 'text', narration, 'voice', voice))
 where narration is not null and btrim(narration) <> '';
