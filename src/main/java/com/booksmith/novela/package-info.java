/**
 * Novela em vídeo: a história do livro vira uma série de vídeos curtos e verticais (anime, realista, 3D…), para quem
 * produz conteúdo nas redes. Só obra original (fanfic não: personagens de outros donos). Parte 1 (29/11/2026): o
 * elenco, com o estilo da novela e a folha de referência de cada personagem, que o autor aprova e que trava a
 * aparência nas cenas. Depois: roteiro a partir do livro (o autor aprova) e os vídeos (pacotes de minutos). Nada de
 * nudez nem sexo (nem insinuado) em nenhuma etapa; sensualidade só entre adultos (05/12/2026), nunca com menor.
 */
@ApplicationModule(
        displayName = "Novela",
        allowedDependencies = {"common", "identity :: api", "manuscript :: api", "universe :: api", "assist :: api",
                "media :: api", "billing :: api", "notification :: api"}
)
package com.booksmith.novela;

import org.springframework.modulith.ApplicationModule;
