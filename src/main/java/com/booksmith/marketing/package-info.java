/**
 * Marketing do livro (29/12/2026), nível 1: o autor faz o próprio marketing e o app guia. O kit da marca (a IA lê o
 * livro e diz quem ele é em poucas palavras), a página pública do livro ({@code /l/<endereço>}, com os links das
 * lojas) e o calendário de posts para as redes. O autor posta pela conta dele; nada sai automático daqui.
 * Aberto às contas de {@code MARKETING_ONLY_USERS} (ou à do dono) e ao plano Autor+ (01/01/2027), que inclui o
 * Divulgar e o agente de marketing (conversa com o autor, pesquisa e propõe ações que o autor aceita).
 */
@ApplicationModule(
        displayName = "Marketing",
        allowedDependencies = {"common", "identity :: api", "manuscript :: api", "assist :: api", "media :: api",
                "billing :: api"}
)
package com.booksmith.marketing;

import org.springframework.modulith.ApplicationModule;
