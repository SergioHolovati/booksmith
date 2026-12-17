-- Forma do poema por capítulo (16/12/2026): soneto, haicai, sextilha… O id vem do catálogo do tipo do livro
-- (src/main/resources/book-types/POETRY.json e CORDEL.json); null = sem forma escolhida (verso livre).
alter table manuscript.chapters add column form varchar(40);
