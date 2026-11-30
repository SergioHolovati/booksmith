-- Ficha do personagem e classificação do livro (30/11/2026).

-- 1. Classificação indicativa do livro (L, 10, 12, 14, 16 ou 18). Obrigatória ao criar; os livros que já existem
--    ficam sem ela até o autor escolher (o app pede ao abrir o livro).
alter table manuscript.books add column age_rating text;
alter table manuscript.books
    add constraint books_age_rating_ck check (age_rating is null or age_rating in ('L', '10', '12', '14', '16', '18'));

-- 2. Altura em metros ("1.78m") no lugar da escala de 1 a 5. A escala era relativa ("Alta"): só vira metros para
--    adulto humano (ou sem espécie), numa altura média de cada faixa; para criança, adolescente, outras espécies
--    ou idade não informada, um número inventado seria pior que nada: o campo fica vazio para o autor preencher.
update universe.entities
   set appearance = case
           when coalesce(appearance ->> 'species', 'human') = 'human'
                and appearance ->> 'apparentAge' in ('young_adult', 'adult', 'middle_aged', 'elderly')
               then jsonb_set(appearance, '{height}', to_jsonb(case (appearance ->> 'height')::int
                                                                   when 1 then '1.52m'
                                                                   when 2 then '1.62m'
                                                                   when 3 then '1.70m'
                                                                   when 4 then '1.80m'
                                                                   else '1.90m' end))
           else appearance - 'height'
       end
 where jsonb_typeof(appearance -> 'height') = 'number';
