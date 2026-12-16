package com.booksmith.export.internal;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class StanzasTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void estrofeSaiSemRecuoComAsQuebrasDeVerso() {
        JsonNode doc = json.readTree("""
                {"type":"doc","content":[
                  {"type":"paragraph","attrs":{"id":"b_um01","indent":true},"content":[
                    {"type":"text","text":"Mar de dentro"},{"type":"hardBreak"},{"type":"text","text":"seu barco"}]},
                  {"type":"paragraph","attrs":{"id":"b_dois","align":"center"},"content":[{"type":"text","text":"farol"}]}]}
                """);

        JsonNode marked = Stanzas.mark(doc);
        String html = BookHtml.webBody(marked, id -> null);

        assertThat(html).contains("<p class=\"stanza blk blk-b_um01\">Mar de dentro<br/>seu barco</p>");
        assertThat(html).contains("stanza align-center");
        assertThat(doc.get("content").get(0).get("attrs").get("indent").asBoolean()).isTrue(); // o original não muda
    }

    @Test
    void wordSaiAlinhadoAEsquerdaComEspacoEntreEstrofes() {
        JsonNode doc = Stanzas.mark(json.readTree("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_um01","indent":true},
                  "content":[{"type":"text","text":"verso"}]}]}
                """));

        assertThat(Stanzas.is(doc.get("content").get(0))).isTrue();
        assertThat(doc.get("content").get(0).get("attrs").get("indent").asBoolean()).isFalse();
    }
}
