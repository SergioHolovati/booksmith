package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Documento ProseMirror de um capítulo, validado contra o esquema do Booksmith (§8 da arquitetura).
 * O mesmo esquema existe no editor do frontend ({@code booksmith-web/src/app/features/editor/schema}).
 * Qualquer mudança aqui exige a mesma mudança lá, e vice-versa.
 */
public final class ManuscriptDocument {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    /** ~2 milhões de caracteres serializados: muito acima de um capítulo real, abaixo de um abuso. */
    static final int MAX_SERIALIZED_LENGTH = 2_000_000;

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+(?:['’-][\\p{L}\\p{N}]+)*");


    /** Trecho com nota do autor: {@code threadId} é o id da nota ({@code manuscript.chapter_notes}). */
    public static final String COMMENT_ANCHOR = "commentAnchor";

    /**
     * Menção a algo do universo, digitada com "@" (§4.1 do produto): {@code id} (UUID), {@code kind} (character,
     * place ou lore) e {@code label} (o nome, que vale como texto: conta palavra e sai na exportação).
     */
    public static final String MENTION = "mention";
    /** Nota de rodapé: dentro do parágrafo, com o texto da nota; não conta no texto do capítulo. */
    public static final String FOOTNOTE = "footnote";
    static final int MAX_FOOTNOTE = 2_000;

    /**
     * Bloco de destaque (versículo-chave, para refletir, oração, exercício, resumo, objetivos, importante, citação em
     * destaque): um quadro com o tipo e parágrafos ou listas dentro.
     */
    public static final Set<String> CALLOUT_KINDS =
            Set.of("verse", "reflect", "prayer", "exercise", "summary", "objectives", "important", "quote");

    private final String json;
    private final String plainText;
    private final int wordCount;
    private final String hash;
    private final int schemaVersion;

    private ManuscriptDocument(String json, String canonicalJson, String plainText, int wordCount, int schemaVersion) {
        this.json = json;
        this.plainText = plainText;
        this.wordCount = wordCount;
        this.hash = sha256(canonicalJson);
        this.schemaVersion = schemaVersion;
    }

    /** Valida e deriva texto puro, contagem de palavras e hash. */
    public static ManuscriptDocument parse(JsonNode root, JsonMapper mapper) {
        if (root == null || !root.isObject()) {
            throw invalid("o documento precisa ser um objeto JSON");
        }

        String json = mapper.writeValueAsString(root);
        if (json.length() > MAX_SERIALIZED_LENGTH) {
            throw ApiException.unprocessable("document_too_large",
                    "O capítulo ficou grande demais. Divida-o em dois capítulos.");
        }

        DocumentValidator validator = new DocumentValidator();
        int schemaVersion = validator.validateRoot(root);
        String text = validator.text().strip();
        String canonicalJson = mapper.writeValueAsString(canonical(root, mapper));
        return new ManuscriptDocument(json, canonicalJson, text, countWords(text), schemaVersion);
    }

    /**
     * Cópia com as chaves dos objetos em ordem alfabética. O jsonb do Postgres não preserva a ordem das chaves,
     * então o hash precisa ignorá-la: o mesmo conteúdo relido e reenviado não deve gerar versão nova.
     */
    private static JsonNode canonical(JsonNode node, JsonMapper mapper) {
        if (node.isObject()) {
            ObjectNode sorted = mapper.createObjectNode();
            node.properties().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> sorted.set(entry.getKey(), canonical(entry.getValue(), mapper)));
            return sorted;
        }
        if (node.isArray()) {
            var array = mapper.createArrayNode();
            for (int i = 0; i < node.size(); i++) {
                array.add(canonical(node.get(i), mapper));
            }
            return array;
        }
        return node;
    }

    /** Documento inicial de um capítulo novo: um parágrafo vazio. */
    public static ManuscriptDocument empty(JsonMapper mapper) {
        ObjectNode root = mapper.createObjectNode();
        root.put("type", "doc");
        root.putObject("attrs").put("schemaVersion", CURRENT_SCHEMA_VERSION);
        ObjectNode paragraph = root.putArray("content").addObject();
        paragraph.put("type", "paragraph");
        paragraph.putObject("attrs").put("id", newBlockId());
        return parse(root, mapper);
    }

    static String newBlockId() {
        return "b_" + UUID.randomUUID().toString().replace("-", "");
    }

    static int countWords(String text) {
        Matcher matcher = WORD.matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    public String json() {
        return json;
    }

    public String plainText() {
        return plainText;
    }

    public int wordCount() {
        return wordCount;
    }

    public String hash() {
        return hash;
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    private static ApiException invalid(String reason) {
        return DocumentValidator.invalid(reason);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
