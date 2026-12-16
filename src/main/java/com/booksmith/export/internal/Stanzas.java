package com.booksmith.export.internal;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Livro de poesia: cada parágrafo do poema é uma estrofe e cada quebra de linha, um verso. Na exportação, os
 * parágrafos do documento ganham {@code attrs.stanza}: sem recuo da primeira linha, alinhados à esquerda (o verso não
 * pode ser esticado como prosa justificada) e com um espaço entre as estrofes. O alinhamento escolhido pelo autor
 * (centro, direita) continua valendo.
 */
final class Stanzas {

    static final String ATTR = "stanza";

    private Stanzas() {
    }

    /** Uma cópia do documento com os parágrafos do primeiro nível marcados como estrofes. */
    static JsonNode mark(JsonNode document) {
        if (document == null || document.get("content") == null) {
            return document;
        }
        JsonNode copy = document.deepCopy();
        for (JsonNode child : copy.get("content")) {
            if ("paragraph".equals(child.path("type").asString("")) && child instanceof ObjectNode paragraph) {
                ObjectNode attrs = paragraph.get("attrs") instanceof ObjectNode existing
                        ? existing : paragraph.putObject("attrs");
                attrs.put(ATTR, true);
                attrs.put("indent", false);
            }
        }
        return copy;
    }

    /** O parágrafo é uma estrofe (livro de poesia). */
    static boolean is(JsonNode paragraph) {
        JsonNode attrs = paragraph.get("attrs");
        return attrs != null && attrs.get(ATTR) != null && attrs.get(ATTR).asBoolean(false);
    }
}
