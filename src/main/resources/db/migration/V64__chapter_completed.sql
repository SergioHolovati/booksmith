-- Capítulo marcado como concluído pelo autor (null = em escrita). Libera a capa com IA e entra na lista do livro.
alter table manuscript.chapters add column completed_at timestamptz;
