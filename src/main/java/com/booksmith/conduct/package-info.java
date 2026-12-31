/**
 * Conduta (31/12/2026): strikes por violação das regras (moderação, política de uso, abuso de IA, reembolso abusivo)
 * e banimento com 3 strikes ativos. Os outros módulos só publicam sinais
 * ({@link com.booksmith.common.conduct.ConductSignal}); aqui eles viram sugestões, que só valem quando a equipe
 * confirma no backoffice. Cada strike vale 12 meses. O banimento em si fica na identidade
 * ({@link com.booksmith.identity.api.AccountBans}).
 */
@ApplicationModule(displayName = "Conduta", allowedDependencies = {"common", "identity :: api", "notification :: api"})
package com.booksmith.conduct;

import org.springframework.modulith.ApplicationModule;
