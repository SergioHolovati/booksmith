package com.booksmith;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cada bloco do application.yaml com as chaves dele: em 30/11/2026 o bloco da novela foi inserido no meio do das
 * ilustrações e levou a chave do gerador junto (a produção subiu com as ilustrações desligadas).
 */
class ApplicationYamlTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> booksmith() throws Exception {
        try (InputStream in = ApplicationYamlTest.class.getResourceAsStream("/application.yaml")) {
            Map<String, Object> first = new Yaml().loadAll(in).iterator().next() instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();
            return (Map<String, Object>) first.get("booksmith");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void illustrationsKeepTheGeneratorKeyAndNovelaHasOnlyItsOwnKeys() throws Exception {
        Map<String, Object> booksmith = booksmith();
        Map<String, Object> illustrations = (Map<String, Object>) booksmith.get("illustrations");
        assertThat(illustrations).containsKeys("provider", "weekly-limit", "only-users", "unlimited-users",
                "concurrency", "timeout", "flux");
        assertThat((Map<String, Object>) illustrations.get("flux")).containsKey("api-key");
        assertThat((Map<String, Object>) booksmith.get("novela")).containsOnlyKeys("only-users", "illustration-users", "unlimited-users", "video");
        assertThat((Map<String, Object>) booksmith.get("ai")).containsKeys("anthropic", "unlimited-users");
    }
}
