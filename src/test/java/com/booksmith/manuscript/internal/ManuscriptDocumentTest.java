package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManuscriptDocumentTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void derivesPlainTextAndWordCount() {
        var document = ManuscriptDocument.parse(json("""
                {"type":"doc","attrs":{"schemaVersion":1},"content":[
                  {"type":"heading","attrs":{"id":"b_head","level":2},"content":[{"type":"text","text":"Capítulo um"}]},
                  {"type":"paragraph","attrs":{"id":"b_p1"},"content":[
                    {"type":"text","text":"Lia ajeitou o cabelo "},
                    {"type":"text","marks":[{"type":"italic"}],"text":"ruivo"},
                    {"type":"hardBreak"},
                    {"type":"text","text":"e saiu-se bem."}]},
                  {"type":"sceneBreak","attrs":{"id":"b_sb"}},
                  {"type":"paragraph","attrs":{"id":"b_p2"}}
                ]}"""), mapper);

        assertThat(document.plainText()).isEqualTo("Capítulo um\nLia ajeitou o cabelo ruivo\ne saiu-se bem.\n* * *");
        // "saiu-se" conta como uma palavra; a quebra de cena não conta
        assertThat(document.wordCount()).isEqualTo(10);
        assertThat(document.hash()).hasSize(64);
    }

    @Test
    void mentionCountsAsTheNameInTextAndWords() {
        var document = ManuscriptDocument.parse(json("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_p1"},"content":[
                  {"type":"mention","attrs":{"id":"0196f000-0000-7000-8000-00003f9a2c71","kind":"character","label":"Lia Moreau"}},
                  {"type":"text","text":" chegou ao porto."}]}]}"""), mapper);

        assertThat(document.plainText()).isEqualTo("Lia Moreau chegou ao porto.");
        assertThat(document.wordCount()).isEqualTo(5);
    }

    @Test
    void mentionByFirstNameKeepsWhatTheAuthorWrote() {
        var document = ManuscriptDocument.parse(json("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_p1"},"content":[
                  {"type":"mention","attrs":{"id":"0196f000-0000-7000-8000-00003f9a2c71","kind":"character","label":"Lia","first":true}},
                  {"type":"text","text":" chegou."}]}]}"""), mapper);

        assertThat(document.plainText()).isEqualTo("Lia chegou.");
    }

    @Test
    void noteAnchorNeedsOnlyAThreadIdThatIsAUuid() {
        String ok = """
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_p1"},"content":[
                  {"type":"text","marks":[{"type":"commentAnchor","attrs":{"threadId":"0196f000-0000-7000-8000-00003f9a2c71"}}],"text":"a guerra"}]}]}""";
        assertThat(ManuscriptDocument.parse(json(ok), mapper).plainText()).isEqualTo("a guerra");

        String noId = ok.replace("\"attrs\":{\"threadId\":\"0196f000-0000-7000-8000-00003f9a2c71\"}", "\"attrs\":{}");
        String extra = ok.replace("\"threadId\"", "\"color\":\"red\",\"threadId\"");
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(noId), mapper)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(extra), mapper)).isInstanceOf(ApiException.class);
    }

    @Test
    void illustrationNeedsAnImageAndIsNotText() {
        String ok = """
                {"type":"doc","content":[
                  {"type":"paragraph","attrs":{"id":"b_p1"},"content":[{"type":"text","text":"Antes."}]},
                  {"type":"illustration","attrs":{"id":"b_il","imageId":"0196f000-0000-7000-8000-00003f9a2c71","caption":"O mapa"}}]}""";
        var document = ManuscriptDocument.parse(json(ok), mapper);
        assertThat(document.plainText()).isEqualTo("Antes.");
        assertThat(document.wordCount()).isEqualTo(1);

        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("0196f000-0000-7000-8000-00003f9a2c71", "x")), mapper))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("\"O mapa\"", "\"" + "x".repeat(301) + "\"")), mapper))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void footnoteKeepsOnlyItsTextAndDoesNotCountAsWords() {
        String ok = """
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_p1"},"content":[
                  {"type":"text","text":"Ele orou."},
                  {"type":"footnote","attrs":{"text":"Mateus 6:9, na versão Almeida."}}]}]}""";
        var document = ManuscriptDocument.parse(json(ok), mapper);
        assertThat(document.plainText()).isEqualTo("Ele orou.");
        assertThat(document.wordCount()).isEqualTo(2);

        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("\"text\":\"Mateus", "\"extra\":1,\"text\":\"Mateus")), mapper))
                .isInstanceOf(ApiException.class).hasMessageContaining("nota de rodapé");
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("Mateus 6:9, na versão Almeida.", "  ")), mapper))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("Mateus 6:9, na versão Almeida.", "x".repeat(2001))), mapper))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void calloutHasAKnownKindAndParagraphsInside() {
        String ok = """
                {"type":"doc","content":[{"type":"callout","attrs":{"id":"b_c1","kind":"verse"},"content":[
                  {"type":"paragraph","attrs":{"id":"b_p1"},"content":[{"type":"text","text":"Ore sem cessar."}]}]}]}""";
        assertThat(ManuscriptDocument.parse(json(ok), mapper).wordCount()).isEqualTo(3);
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("\"verse\"", "\"poster\"")), mapper))
                .isInstanceOf(ApiException.class).hasMessageContaining("destaque");
        // Dentro do quadro, só parágrafos e listas (nada de título ou outro quadro)
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("\"type\":\"paragraph\"", "\"type\":\"heading\"")), mapper))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void illustrationSizeAndAlignAreFixedOptions() {
        String ok = """
                {"type":"doc","content":[
                  {"type":"illustration","attrs":{"id":"b_il","imageId":"0196f000-0000-7000-8000-00003f9a2c71","size":"small","align":"left"}},
                  {"type":"illustration","attrs":{"id":"b_i2","imageId":"0196f000-0000-7000-8000-00003f9a2c71","size":"spread","align":null}}]}""";
        assertThat(ManuscriptDocument.parse(json(ok), mapper).wordCount()).isZero();

        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("\"small\"", "\"enorme\"")), mapper))
                .isInstanceOf(ApiException.class).hasMessageContaining("tamanho da ilustração");
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(ok.replace("\"left\"", "\"diagonal\"")), mapper))
                .isInstanceOf(ApiException.class).hasMessageContaining("alinhamento da ilustração");
    }

    @Test
    void proofreadOffIsAcceptedAndKeepsTheText() {
        String doc = """
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_p1"},"content":[
                  {"type":"text","marks":[{"type":"proofreadOff"}],"text":"Nóis vai amanhã"}]}]}""";
        assertThat(ManuscriptDocument.parse(json(doc), mapper).plainText()).isEqualTo("Nóis vai amanhã");
    }

    @Test
    void invalidMentionIsRefused() {
        for (String attrs : new String[]{
                "{\"id\":\"nao-e-uuid\",\"kind\":\"character\",\"label\":\"Lia\"}",
                "{\"id\":\"0196f000-0000-7000-8000-00003f9a2c71\",\"kind\":\"book\",\"label\":\"Lia\"}",
                "{\"id\":\"0196f000-0000-7000-8000-00003f9a2c71\",\"kind\":\"place\",\"label\":\" \"}",
                "{\"id\":\"0196f000-0000-7000-8000-00003f9a2c71\",\"kind\":\"place\",\"label\":\"Porto\",\"href\":\"x\"}",
                "{\"id\":\"0196f000-0000-7000-8000-00003f9a2c71\",\"kind\":\"character\",\"label\":\"Lia\",\"first\":\"sim\"}"}) {
            String doc = "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"attrs\":{\"id\":\"b_p1\"},"
                    + "\"content\":[{\"type\":\"mention\",\"attrs\":" + attrs + "}]}]}";
            assertThatThrownBy(() -> ManuscriptDocument.parse(json(doc), mapper)).isInstanceOf(ApiException.class);
        }
    }

    @Test
    void sameContentProducesSameHash() {
        String doc = """
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_1234"},"content":[{"type":"text","text":"oi"}]}]}""";
        assertThat(ManuscriptDocument.parse(json(doc), mapper).hash())
                .isEqualTo(ManuscriptDocument.parse(json(doc), mapper).hash());
    }

    @Test
    void hashIgnoresKeyOrderBecauseJsonbReordersKeys() {
        var asSent = ManuscriptDocument.parse(json("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_1234"},
                  "content":[{"type":"text","text":"oi","marks":[{"type":"bold"}]}]}]}"""), mapper);
        var asReadFromPostgres = ManuscriptDocument.parse(json("""
                {"content":[{"attrs":{"id":"b_1234"},"content":[{"marks":[{"type":"bold"}],"text":"oi","type":"text"}],
                  "type":"paragraph"}],"type":"doc"}"""), mapper);

        assertThat(asReadFromPostgres.hash()).isEqualTo(asSent.hash());
    }

    @Test
    void emptyDocumentIsValid() {
        var empty = ManuscriptDocument.empty(mapper);

        assertThat(empty.wordCount()).isZero();
        assertThat(ManuscriptDocument.parse(json(empty.json()), mapper).hash()).isEqualTo(empty.hash());
    }

    @Test
    void rejectsBlockWithoutId() {
        assertInvalid("""
                {"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"oi"}]}]}""");
    }

    @Test
    void rejectsDuplicatedBlockIds() {
        assertInvalid("""
                {"type":"doc","content":[
                  {"type":"paragraph","attrs":{"id":"b_same"}},
                  {"type":"paragraph","attrs":{"id":"b_same"}}]}""");
    }

    @Test
    void rejectsUnknownNodesAndMarks() {
        assertInvalid("""
                {"type":"doc","content":[{"type":"codeBlock","attrs":{"id":"b_1234"}}]}""");
        assertInvalid("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_1234"},
                  "content":[{"type":"text","text":"x","marks":[{"type":"link"}]}]}]}""");
        assertInvalid("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_1234","onclick":"x"}}]}""");
    }

    @Test
    void rejectsUnsupportedSchemaVersionAndEmptyDocument() {
        assertInvalid("""
                {"type":"doc","attrs":{"schemaVersion":99},"content":[{"type":"paragraph","attrs":{"id":"b_1234"}}]}""");
        assertInvalid("""
                {"type":"doc","content":[]}""");
    }

    @Test
    void acceptsParagraphIndentAsBooleanOnly() {
        var document = ManuscriptDocument.parse(json("""
                {"type":"doc","content":[
                  {"type":"paragraph","attrs":{"id":"b_rec1","indent":true},"content":[{"type":"text","text":"Com recuo"}]},
                  {"type":"paragraph","attrs":{"id":"b_rec2","indent":false},"content":[{"type":"text","text":"Sem"}]}]}"""),
                mapper);
        assertThat(document.wordCount()).isEqualTo(3);

        assertInvalid("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_rec3","indent":"sim"}}]}""");
        // Recuo é só de parágrafo
        assertInvalid("""
                {"type":"doc","content":[{"type":"heading","attrs":{"id":"b_rec4","level":2,"indent":true}}]}""");
    }

    @Test
    void acceptsTextAlignAndTheSubchapterPointOfView() {
        var document = ManuscriptDocument.parse(json("""
                {"type":"doc","content":[
                  {"type":"heading","attrs":{"id":"b_sub1","level":2,"align":"center",
                    "pov":"0a2b3c4d-1111-4222-8333-444455556666","povName":"Ana"},"content":[{"type":"text","text":"Ana"}]},
                  {"type":"heading","attrs":{"id":"b_sub2","level":2,"align":null,"pov":null,"povName":null}},
                  {"type":"paragraph","attrs":{"id":"b_al1","indent":false,"align":"right"},"content":[{"type":"text","text":"Fim"}]},
                  {"type":"paragraph","attrs":{"id":"b_al2","align":null},"content":[{"type":"text","text":"Meio"}]}]}"""),
                mapper);
        assertThat(document.wordCount()).isEqualTo(3);

        assertInvalid("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_al3","align":"justify"}}]}""");
        assertInvalid("""
                {"type":"doc","content":[{"type":"heading","attrs":{"id":"b_al4","level":2,"pov":"ana"}}]}""");
        assertInvalid("""
                {"type":"doc","content":[{"type":"heading","attrs":{"id":"b_al5","level":2,"povName":7}}]}""");
        // Ponto de vista é só de título (subcapítulo)
        assertInvalid("""
                {"type":"doc","content":[{"type":"paragraph","attrs":{"id":"b_al6",
                  "pov":"0a2b3c4d-1111-4222-8333-444455556666"}}]}""");
    }

    @Test
    void validatesNestedLists() {
        var document = ManuscriptDocument.parse(json("""
                {"type":"doc","content":[{"type":"bulletList","attrs":{"id":"b_list"},"content":[
                  {"type":"listItem","attrs":{"id":"b_li1"},"content":[
                    {"type":"paragraph","attrs":{"id":"b_p1"},"content":[{"type":"text","text":"um item"}]}]}]}]}"""),
                mapper);

        assertThat(document.wordCount()).isEqualTo(2);
    }

    private void assertInvalid(String doc) {
        assertThatThrownBy(() -> ManuscriptDocument.parse(json(doc), mapper))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo("invalid_document");
    }

    private JsonNode json(String value) {
        return mapper.readTree(value);
    }
}
