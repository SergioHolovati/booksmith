package com.booksmith.universe.internal;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

class FormTextsTest {

    /** Textos que são iguais nos dois idiomas (nomes próprios, códigos de grupo). */
    private static final Set<String> SAME = Set.of("Animal", "Base", "Brutal", "Cyberpunk", "Formal", "Medieval", "Normal", "Orc", "Oval", "Piercings", "Romance", "Steampunk", "Vitiligo", "appearance", "personality", "{label}");
    private static final Set<String> TEXT_KEYS = Set.of("label", "summary", "placeholder", "help", "group", "plural", "add");

    @Test
    void everyTextInTheFormsHasAnEnglishVersion() throws Exception {
        Set<String> missing = new TreeSet<>();
        try (var files = Files.list(Path.of("src/main/resources/universe/forms"))) {
            for (Path file : files.filter(f -> f.toString().endsWith("-v1.json") || f.toString().endsWith("-v2.json")).toList()) {
                collect(JsonMapper.builder().build().readTree(Files.readString(file)), missing);
            }
        }
        assertThat(missing).as("textos das fichas sem tradução em translations_en.json").isEmpty();
    }

    @Test
    void theSummaryUsesTheTranslatedLabels() {
        assertThat(FormTexts.en("olhos {label}")).isEqualTo("{label} eyes");
        assertThat(FormTexts.en("Verdes")).isEqualTo("Green");
        assertThat(FormTexts.en("texto que não existe")).isEqualTo("texto que não existe");
    }

    private static void collect(JsonNode node, Set<String> missing) {
        if (node.isObject()) {
            for (String name : node.propertyNames()) {
                JsonNode child = node.get(name);
                if (TEXT_KEYS.contains(name) && child.isString()) {
                    String text = child.stringValue();
                    if (!SAME.contains(text) && FormTexts.en(text).equals(text)) {
                        missing.add(text);
                    }
                } else {
                    collect(child, missing);
                }
            }
        } else if (node.isArray()) {
            node.forEach(child -> collect(child, missing));
        }
    }
}
