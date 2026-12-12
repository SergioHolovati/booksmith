-- O ornamento de canto da diagramação do livro (none, classic, floral, deco, leaves), copiado ao publicar: a ficha
-- da obra e a leitura na Estante usam o mesmo desenho do PDF. Nulo = obra publicada antes (a tela usa o clássico).
alter table shelf.works add column ornament text;
