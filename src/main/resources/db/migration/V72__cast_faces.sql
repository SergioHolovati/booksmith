-- Elenco da novela (05/12/2026): opções de rosto. O autor gera quatro rostos (foto de teste de elenco) e escolhe um;
-- o escolhido vira a imagem de exemplo do personagem e guia a folha de referência. As opções ficam na galeria do
-- universo; aqui só a lista da última leva.
alter table novela.cast_members add column face_image_ids uuid[] not null default '{}';
