package com.booksmith.universe.internal;

import com.booksmith.common.i18n.AppLocale;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Os textos das fichas (aparência, mundo, construtor do universo) em inglês: {@code universe/forms/translations_en.json}
 * leva cada texto em português ao inglês. As chaves e os valores gravados ({@code key}, {@code value}) não mudam; só
 * rótulos, dicas e exemplos. Sem tradução, fica o português.
 */
public final class FormTexts {

    private static final String RESOURCE = "universe/forms/translations_en.json";
    /** Os campos da definição que são texto para a pessoa. */
    private static final Set<String> TEXT_KEYS = Set.of("label", "summary", "placeholder", "help", "group", "plural", "add");
    private static final Map<String, String> EN = load();
    private static final Map<JsonNode, JsonNode> TRANSLATED = new IdentityHashMap<>();

    private FormTexts() {
    }

    /** O pedido em andamento é em inglês. */
    public static boolean english() {
        return AppLocale.EN.equals(AppLocale.current());
    }

    /** O texto em inglês, ou o próprio texto se não há tradução. */
    public static String en(String portuguese) {
        return EN.getOrDefault(portuguese, portuguese);
    }

    /** A definição no idioma do pedido: em inglês, uma cópia traduzida (feita uma vez por definição). */
    public static JsonNode localized(JsonNode definition) {
        if (!english()) {
            return definition;
        }
        synchronized (TRANSLATED) {
            return TRANSLATED.computeIfAbsent(definition, d -> translate(d.deepCopy()));
        }
    }

    private static JsonNode translate(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (String name : Set.copyOf(object.propertyNames())) {
                JsonNode child = object.get(name);
                if (TEXT_KEYS.contains(name) && child.isString()) {
                    object.put(name, en(child.stringValue()));
                } else {
                    translate(child);
                }
            }
        } else if (node instanceof ArrayNode array) {
            array.forEach(FormTexts::translate);
        }
        return node;
    }

    private static Map<String, String> load() {
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            return JsonMapper.builder().build().readValue(in, new TypeReference<Map<String, String>>() { });
        } catch (IOException e) {
            throw new UncheckedIOException("Traduções das fichas ausentes: " + RESOURCE, e);
        }
    }
}
