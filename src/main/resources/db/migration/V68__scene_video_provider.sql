-- Quem fez o vídeo da cena: null ou 'fal' = o gerador principal; 'higgsfield' = o segundo (API do Higgsfield).
-- O acompanhamento consulta o mesmo gerador que recebeu o pedido.
alter table novela.scenes add column video_provider text;
