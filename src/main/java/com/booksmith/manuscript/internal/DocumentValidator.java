package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static com.booksmith.manuscript.internal.ManuscriptDocument.CALLOUT_KINDS;
import static com.booksmith.manuscript.internal.ManuscriptDocument.COMMENT_ANCHOR;
import static com.booksmith.manuscript.internal.ManuscriptDocument.CURRENT_SCHEMA_VERSION;
import static com.booksmith.manuscript.internal.ManuscriptDocument.FOOTNOTE;
import static com.booksmith.manuscript.internal.ManuscriptDocument.MAX_FOOTNOTE;
import static com.booksmith.manuscript.internal.ManuscriptDocument.MENTION;

/**
 * Percorre o documento de um capítulo conferindo o esquema do Booksmith (§8 da arquitetura) e juntando o texto puro.
 * O mesmo esquema existe no editor do frontend ({@code booksmith-web/src/app/features/editor/schema}): mudança aqui
 * exige a mesma mudança lá. Uma instância por documento.
 */
final class DocumentValidator {

    private static final int MAX_DEPTH = 12;
    private static final int MAX_HEADING_LEVEL = 3;
    private static final Pattern BLOCK_ID = Pattern.compile("[A-Za-z0-9_-]{4,64}");
    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /**
     * {@code proofreadOff}: trecho que o corretor não revisa (a fala de um personagem que "fala errado"). Sem
     * atributos; os exportadores o ignoram.
     */
    private static final Set<String> MARKS = Set.of("bold", "italic", "underline", "strike", COMMENT_ANCHOR,
            "proofreadOff");
    private static final Set<String> MENTION_KINDS = Set.of("character", "place", "lore");
    private static final Set<String> MENTION_ATTRS = Set.of("id", "kind", "label", "first");
    private static final int MAX_MENTION_LABEL = 120;

    /** Atributos permitidos por tipo de bloco. Todo bloco tem {@code id}. */
    private static final Map<String, Set<String>> BLOCK_ATTRS = Map.of(
            "paragraph", Set.of("id", "indent", "align"),
            "heading", Set.of("id", "level", "align", "pov", "povName"),
            "blockquote", Set.of("id"),
            "callout", Set.of("id", "kind"),
            "sceneBreak", Set.of("id"),
            "illustration", Set.of("id", "imageId", "caption", "size", "align"),
            "bulletList", Set.of("id"),
            "orderedList", Set.of("id", "start", "type"),
            "listItem", Set.of("id"));

    private static final Set<String> TOP_LEVEL_BLOCKS =
            Set.of("paragraph", "heading", "blockquote", "sceneBreak", "illustration", "bulletList", "orderedList",
                    "callout");
    private static final Set<String> CALLOUT_BLOCKS = Set.of("paragraph", "bulletList", "orderedList");
    private static final Set<String> LIST_BLOCKS = Set.of("listItem");
    private static final Set<String> LIST_ITEM_BLOCKS =
            Set.of("paragraph", "bulletList", "orderedList", "blockquote");
    static final int MAX_CAPTION = 300;
    /** Onde a ilustração fica: pequena, média, largura do texto, página só dela, até a borda, página dupla. */
    static final Set<String> ILLUSTRATION_SIZES = Set.of("small", "medium", "wide", "page", "bleed", "spread");
    static final Set<String> ILLUSTRATION_ALIGNS = Set.of("center", "left", "right");
    /** Alinhamento do parágrafo ou do título; sem ele, o padrão da diagramação (justificado no corpo). */
    static final Set<String> TEXT_ALIGNS = Set.of("left", "center", "right");


    private final Set<String> blockIds = new HashSet<>();
    private final StringBuilder text = new StringBuilder();

    /** O texto puro juntado durante a validação. */
    String text() {
        return text.toString();
    }

    int validateRoot(JsonNode root) {
        if (!"doc".equals(type(root))) {
            throw invalid("a raiz precisa ser do tipo \"doc\"");
        }

        int schemaVersion = CURRENT_SCHEMA_VERSION;
        JsonNode attrs = root.get("attrs");
        if (attrs != null && !attrs.isNull()) {
            JsonNode version = attrs.get("schemaVersion");
            if (version != null && (!version.isInt() || version.intValue() != CURRENT_SCHEMA_VERSION)) {
                throw invalid("versão de esquema não suportada");
            }
        }

        JsonNode content = root.get("content");
        if (content == null || !content.isArray() || content.isEmpty()) {
            throw invalid("o documento precisa ter ao menos um bloco");
        }
        blocks(content, TOP_LEVEL_BLOCKS, 1);
        return schemaVersion;
    }

    private void blocks(JsonNode content, Set<String> allowed, int depth) {
        if (depth > MAX_DEPTH) {
            throw invalid("aninhamento profundo demais");
        }
        for (int i = 0; i < content.size(); i++) {
            block(content.get(i), allowed, depth);
        }
    }

    private void block(JsonNode node, Set<String> allowed, int depth) {
        String type = type(node);
        if (type == null || !allowed.contains(type)) {
            throw invalid("bloco \"%s\" não permitido aqui".formatted(type));
        }
        attrs(node, type);

        JsonNode content = node.get("content");
        switch (type) {
            case "paragraph", "heading" -> {
                if (content != null && !content.isNull()) {
                    inline(content);
                }
                text.append('\n');
            }
            case "sceneBreak" -> {
                if (content != null && !content.isNull() && !content.isEmpty()) {
                    throw invalid("quebra de cena não tem conteúdo");
                }
                text.append("* * *\n");
            }
            case "illustration" -> illustration(node, content);
            case "blockquote" -> blocks(requireNonEmpty(content, type), TOP_LEVEL_BLOCKS, depth + 1);
            case "callout" -> {
                calloutKind(node);
                blocks(requireNonEmpty(content, type), CALLOUT_BLOCKS, depth + 1);
            }
            case "bulletList", "orderedList" -> blocks(requireNonEmpty(content, type), LIST_BLOCKS, depth + 1);
            case "listItem" -> blocks(requireNonEmpty(content, type), LIST_ITEM_BLOCKS, depth + 1);
            default -> throw invalid("bloco desconhecido \"%s\"".formatted(type));
        }
    }

    /** Imagem da biblioteca do universo (§4.4): não é texto, não conta palavra. */
    private static void illustration(JsonNode node, JsonNode content) {
        if (content != null && !content.isNull() && !content.isEmpty()) {
            throw invalid("ilustração não tem conteúdo");
        }
        JsonNode attrs = node.get("attrs");
        JsonNode image = attrs.get("imageId");
        if (image == null || !image.isString() || !UUID_TEXT.matcher(image.stringValue()).matches()) {
            throw invalid("ilustração sem imagem");
        }
        JsonNode caption = attrs.get("caption");
        if (caption != null && !caption.isNull()
                && (!caption.isString() || caption.stringValue().length() > MAX_CAPTION)) {
            throw invalid("legenda da ilustração inválida (até %d caracteres)".formatted(MAX_CAPTION));
        }
        option(attrs.get("size"), ILLUSTRATION_SIZES, "tamanho da ilustração inválido");
        option(attrs.get("align"), ILLUSTRATION_ALIGNS, "alinhamento da ilustração inválido");
    }

    private static void calloutKind(JsonNode node) {
        JsonNode kind = node.get("attrs") == null ? null : node.get("attrs").get("kind");
        if (kind == null || !kind.isString() || !CALLOUT_KINDS.contains(kind.stringValue())) {
            throw invalid("bloco de destaque com tipo desconhecido");
        }
    }

    /** Atributo opcional com valores fixos: ausente ou null passa. */
    private static void option(JsonNode value, Set<String> allowed, String message) {
        if (value != null && !value.isNull() && (!value.isString() || !allowed.contains(value.stringValue()))) {
            throw invalid(message);
        }
    }

    private void attrs(JsonNode node, String type) {
        JsonNode attrs = node.get("attrs");
        if (attrs == null || !attrs.isObject()) {
            throw invalid("bloco \"%s\" sem atributos (id obrigatório)".formatted(type));
        }

        Set<String> allowedAttrs = BLOCK_ATTRS.get(type);
        for (var property : attrs.properties()) {
            if (!allowedAttrs.contains(property.getKey())) {
                throw invalid("atributo \"%s\" não permitido em \"%s\"".formatted(property.getKey(), type));
            }
        }

        JsonNode id = attrs.get("id");
        if (id == null || !id.isString() || !BLOCK_ID.matcher(id.stringValue()).matches()) {
            throw invalid("bloco \"%s\" com id ausente ou inválido".formatted(type));
        }
        if (!blockIds.add(id.stringValue())) {
            throw invalid("id de bloco repetido \"%s\"".formatted(id.stringValue()));
        }

        // Recuo da primeira linha (Tab no editor): atributo tipográfico, não caractere de tabulação
        JsonNode indent = attrs.get("indent");
        if (indent != null && !indent.isNull() && !indent.isBoolean()) {
            throw invalid("recuo de parágrafo inválido (use true ou false)");
        }

        if ("heading".equals(type)) {
            JsonNode level = attrs.get("level");
            if (level == null || !level.isInt() || level.intValue() < 1 || level.intValue() > MAX_HEADING_LEVEL) {
                throw invalid("título com nível inválido (use 1 a 3)");
            }
            // Subcapítulo: o personagem do ponto de vista (id do personagem do universo)
            JsonNode pov = attrs.get("pov");
            if (pov != null && !pov.isNull() && (!pov.isString() || !UUID_TEXT.matcher(pov.stringValue()).matches())) {
                throw invalid("personagem do subcapítulo inválido");
            }
            JsonNode povName = attrs.get("povName");
            if (povName != null && !povName.isNull()
                    && (!povName.isString() || povName.stringValue().length() > MAX_MENTION_LABEL)) {
                throw invalid("nome do personagem do subcapítulo inválido");
            }
        }
        if ("paragraph".equals(type) || "heading".equals(type)) {
            JsonNode align = attrs.get("align");
            if (align != null && !align.isNull() && (!align.isString() || !TEXT_ALIGNS.contains(align.stringValue()))) {
                throw invalid("alinhamento inválido (use left, center ou right)");
            }
        }
    }

    private void inline(JsonNode content) {
        if (!content.isArray()) {
            throw invalid("conteúdo de parágrafo precisa ser uma lista");
        }
        for (int i = 0; i < content.size(); i++) {
            JsonNode node = content.get(i);
            String type = type(node);
            if ("hardBreak".equals(type)) {
                text.append('\n');
            } else if ("text".equals(type)) {
                JsonNode value = node.get("text");
                if (value == null || !value.isString() || value.stringValue().isEmpty()) {
                    throw invalid("nó de texto vazio");
                }
                marks(node.get("marks"));
                text.append(value.stringValue());
            } else if (MENTION.equals(type)) {
                text.append(mention(node));
            } else if (FOOTNOTE.equals(type)) {
                footnote(node);
            } else {
                throw invalid("elemento \"%s\" não permitido dentro do texto".formatted(type));
            }
        }
    }

    /** A nota de rodapé: só o texto, de 1 a {@value #MAX_FOOTNOTE} caracteres. */
    private static void footnote(JsonNode node) {
        JsonNode attrs = node.get("attrs");
        JsonNode value = attrs == null ? null : attrs.get("text");
        if (attrs == null || !attrs.isObject() || attrs.size() != 1 || value == null || !value.isString()
                || value.stringValue().isBlank() || value.stringValue().length() > MAX_FOOTNOTE) {
            throw invalid("nota de rodapé inválida (o texto, até %d caracteres)".formatted(MAX_FOOTNOTE));
        }
    }

    /** Valida a menção e devolve o nome, que entra no texto do capítulo. */
    private static String mention(JsonNode node) {
        JsonNode attrs = node.get("attrs");
        if (attrs == null || !attrs.isObject()) {
            throw invalid("menção sem dados");
        }
        for (String name : attrs.propertyNames()) {
            if (!MENTION_ATTRS.contains(name)) {
                throw invalid("atributo \"%s\" não permitido na menção".formatted(name));
            }
        }
        JsonNode id = attrs.get("id");
        JsonNode kind = attrs.get("kind");
        JsonNode label = attrs.get("label");
        // first: a menção está pelo primeiro nome ("Lia" ligada a "Lia Moreira"; 23/12/2026)
        JsonNode first = attrs.get("first");
        if (first != null && !first.isNull() && !first.isBoolean()) {
            throw invalid("menção com marcação de primeiro nome inválida");
        }
        if (id == null || !id.isString() || !UUID_TEXT.matcher(id.stringValue()).matches()) {
            throw invalid("menção com id inválido");
        }
        if (kind == null || !kind.isString() || !MENTION_KINDS.contains(kind.stringValue())) {
            throw invalid("menção com tipo inválido");
        }
        if (label == null || !label.isString() || label.stringValue().isBlank()
                || label.stringValue().length() > MAX_MENTION_LABEL) {
            throw invalid("menção sem nome");
        }
        return label.stringValue();
    }

    private void marks(JsonNode marks) {
        if (marks == null || marks.isNull()) {
            return;
        }
        if (!marks.isArray()) {
            throw invalid("formatação inválida");
        }
        for (int i = 0; i < marks.size(); i++) {
            String mark = type(marks.get(i));
            if (mark == null || !MARKS.contains(mark)) {
                throw invalid("formatação \"%s\" não permitida".formatted(mark));
            }
            if (COMMENT_ANCHOR.equals(mark)) {
                JsonNode attrs = marks.get(i).get("attrs");
                JsonNode thread = attrs == null ? null : attrs.get("threadId");
                if (thread == null || !thread.isString() || !UUID_TEXT.matcher(thread.stringValue()).matches()
                        || attrs.size() != 1) {
                    throw invalid("nota com marca inválida");
                }
            }
        }
    }

    private static JsonNode requireNonEmpty(JsonNode content, String type) {
        if (content == null || !content.isArray() || content.isEmpty()) {
            throw invalid("\"%s\" precisa ter conteúdo".formatted(type));
        }
        return content;
    }

    private static String type(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        JsonNode type = node.get("type");
        return type != null && type.isString() ? type.stringValue() : null;
    }

    static ApiException invalid(String reason) {
        return ApiException.unprocessable("invalid_document", "Documento inválido: " + reason + ".");
    }
}
