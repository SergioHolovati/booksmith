-- Etapa 2b (12/12/2026): revisões com o modelo mais preciso (Sonnet) nos planos pagos e "Reescrever o capítulo
-- inteiro", cada uma com limite semanal próprio.
alter table assist.review_runs add column precise boolean not null default false;
alter table assist.review_runs add column kind text not null default 'review';

-- Palavras que não foram escritas pelo autor (coladas ou aceitas da IA), contadas a partir de agora. Reescrever o
-- capítulo inteiro exige 1000 palavras escritas por ele; o texto antigo conta como escrito.
alter table manuscript.chapters add column foreign_words integer not null default 0;
