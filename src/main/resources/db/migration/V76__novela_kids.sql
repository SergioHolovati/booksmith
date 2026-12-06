-- Novela infantil (06/12/2026): roteiro com regras de público infantil, imagens no filtro mais rígido e vídeo
-- moderado como se houvesse criança na cena, com qualquer elenco.
alter table novela.novelas add column kids boolean not null default false;
