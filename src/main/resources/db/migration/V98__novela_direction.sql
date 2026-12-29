-- Direção e acabamento da novela (29/12/2026). A voz fixa de cada personagem e a do narrador: a mesma em todas as
-- cenas (antes cada cena dizia a sua e a voz mudava de uma para outra). A IA das cenas preenche a primeira que ela
-- descrever; o autor troca quando quiser. E o acabamento de cinema do filme montado (cor igualada entre as cenas,
-- tratamento de cor, granulação e volume igualado), ligado por padrão.
alter table novela.cast_members add column voice text check (char_length(voice) <= 80);
alter table novela.novelas add column narrator_voice text check (char_length(narrator_voice) <= 80);
alter table novela.novelas add column film_finish boolean not null default true;
