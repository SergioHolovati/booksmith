-- A direção de cada cena (05/12/2026): o plano (tamanho e lente), o movimento da câmera e a luz, que a IA do roteiro
-- preenche e o autor ajusta. Vão no pedido ao gerador de vídeo e no quadro.
alter table novela.scenes add column camera_shot text
    check (camera_shot in ('wide', 'medium', 'close', 'extreme', 'over'));
alter table novela.scenes add column camera_move text
    check (camera_move in ('static', 'push', 'pull', 'track', 'handheld', 'orbit', 'crane', 'follow'));
alter table novela.scenes add column lighting text;

-- Continuidade no Higgsfield: no episódio inteiro, a cena que continua a anterior (mesmo cenário) espera o vídeo dela
-- ficar pronto para levá-lo como referência. Fica 'queued' sem pedido no fornecedor até lá.
alter table novela.scenes add column video_after uuid;
