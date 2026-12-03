-- Episódio inteiro: o autor pediu os vídeos de todas as cenas de uma vez; quando a última ficar pronta, o filme do
-- episódio é montado sozinho e a marca volta a null.
alter table novela.episodes add column film_wanted_at timestamptz;
