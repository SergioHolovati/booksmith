/**
 * Dicas e newsletter (01/01/2027): o popup "Você sabia que..." ao abrir o app, por plano, que a pessoa pode desligar,
 * e a newsletter quinzenal por e-mail, só para quem aceitou, montada sozinha como rascunho e enviada pela equipe no
 * backoffice. As dicas vêm de um catálogo único ({@code TipCatalog}), o mesmo do popup e da newsletter.
 */
@ApplicationModule(displayName = "Dicas e newsletter",
        allowedDependencies = {"common", "identity :: api", "notification :: api", "billing :: api"})
package com.booksmith.engagement;

import org.springframework.modulith.ApplicationModule;
