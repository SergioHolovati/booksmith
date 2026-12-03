package com.booksmith.media.internal;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * As chaves do bucket: uma pasta por pessoa, {@code <id da conta>/<tipo>/<arquivo>} (ex.:
 * {@code 3f2c…/gallery/9a1b….jpg}). Até 01/12/2026 a ordem era {@code <tipo>/<id da conta>/<arquivo>}; o
 * {@link MediaLayoutMigration} move o que ainda estiver assim.
 */
public final class MediaKeys {

    static final String AVATARS = "avatars";
    static final String COVERS = "covers";
    static final String MAPS = "maps";
    static final String GALLERY = "gallery";
    static final String VIDEOS = "videos";
    static final String DOCUMENTS = "documents";
    /** O que a moderação recusou: só a equipe abre (nem o dono), por 30 dias. */
    public static final String QUARANTINE = "quarantine";

    private static final String ID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
    private static final String TYPES = "avatars|covers|maps|gallery|videos|documents|quarantine";
    /** Só o que nós mesmos gravamos: o nome do arquivo é um UUID e a extensão, uma das conhecidas. */
    private static final Pattern KEY = Pattern.compile("^(" + ID + ")/(" + TYPES + ")/" + ID + "\\.(png|jpg|webp|pdf|mp4)$");
    private static final Pattern LEGACY = Pattern.compile("^(" + TYPES + ")/(" + ID + ")/(" + ID + "\\.(png|jpg|webp|pdf|mp4))$");

    private MediaKeys() {
    }

    /** A chave de um arquivo novo: na pasta da pessoa, com nome aleatório. */
    static String of(UUID ownerId, String type, String extension) {
        return "%s/%s/%s.%s".formatted(ownerId, type, UUID.randomUUID(), extension);
    }

    /** Dono e tipo de uma chave nossa; vazio para qualquer outra coisa (inclusive {@code ..}, barras extras, etc.). */
    public static Optional<Parsed> parse(String key) {
        if (key == null) {
            return Optional.empty();
        }
        Matcher m = KEY.matcher(key);
        return m.matches() ? Optional.of(new Parsed(UUID.fromString(m.group(1)), m.group(2))) : Optional.empty();
    }

    /** {@code true} se a chave é nossa e do tipo pedido. */
    static boolean isType(String key, String type) {
        return parse(key).map(p -> p.type().equals(type)).orElse(false);
    }

    /** A chave no formato novo para uma chave no formato antigo; vazio se não é do formato antigo. */
    static Optional<String> fromLegacy(String key) {
        Matcher m = LEGACY.matcher(key);
        return m.matches() ? Optional.of(m.group(2) + "/" + m.group(1) + "/" + m.group(3)) : Optional.empty();
    }

    public record Parsed(UUID ownerId, String type) {
    }
}
