package com.booksmith.novela.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.novela.internal.NovelaModel.Line;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** O texto da cena: a descrição, quem aparece e as falas (limpas, em JSON no banco e juntas na legenda). */
final class SceneLines {

    static final int MAX_LINE = 160;
    static final int MAX_CAPTION = 300;
    private static final int MAX_DESCRIPTION = 400;
    private static final int MAX_VOICE = 80;
    private static final int MAX_IN_SCENE = 4;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private SceneLines() {
    }

    static String sceneText(String description) {
        String text = description == null ? "" : description.strip();
        if (text.isEmpty() || text.length() > MAX_DESCRIPTION) {
            throw ApiException.unprocessable("novela_scene_invalid", "Descreva a cena em até 400 caracteres.").withMessageKey("novela_scene_invalid.3");
        }
        return text;
    }

    /** Quem aparece: só do elenco, sem repetir, até 4. */
    static List<UUID> who(NovelaService.Novela novela, List<UUID> characterIds) {
        List<UUID> cast = novela.cast().stream().map(NovelaService.CastMember::characterId).toList();
        return characterIds == null ? List.of()
                : characterIds.stream().distinct().filter(cast::contains).limit(MAX_IN_SCENE).toList();
    }

    /**
     * As falas limpas: sem fala vazia, texto até 160 e voz até 80 caracteres; quem fala precisa estar na cena (senão
     * vira o narrador).
     */
    static List<Line> cleanLines(List<Line> lines, List<UUID> who) {
        if (lines == null) {
            return List.of();
        }
        List<Line> out = new ArrayList<>();
        for (Line line : lines) {
            String text = line == null || line.text() == null ? "" : line.text().strip();
            if (text.isEmpty()) {
                continue;
            }
            if (text.length() > MAX_LINE) {
                throw ApiException.unprocessable("novela_scene_invalid", "Cada fala tem até 160 caracteres.").withMessageKey("novela_scene_invalid.2");
            }
            String voice = line.voice() == null ? "" : line.voice().strip();
            if (voice.length() > MAX_VOICE) {
                throw ApiException.unprocessable("novela_scene_invalid", "Descreva a voz em até 80 caracteres.").withMessageKey("novela_scene_invalid.4");
            }
            UUID speaker = line.speakerId() != null && who.contains(line.speakerId()) ? line.speakerId() : null;
            out.add(new Line(speaker, text, voice.isEmpty() ? null : voice));
        }
        if (out.size() > NovelaModel.MAX_LINES) {
            throw ApiException.unprocessable("novela_scene_invalid",
                    "Uma cena tem no máximo %d falas.".formatted(NovelaModel.MAX_LINES))
                    .withMessageKey("novela_scene_invalid.6").withArgs(NovelaModel.MAX_LINES);
        }
        return out;
    }

    /** A legenda da cena: as falas juntas, na ordem. */
    static String caption(List<Line> lines) {
        String text = String.join(" ", lines.stream().map(Line::text).toList());
        return text.length() > MAX_CAPTION ? text.substring(0, MAX_CAPTION) : text;
    }

    static String json(List<Line> lines) {
        return JSON.writeValueAsString(lines);
    }

    static List<Line> parse(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return List.of(JSON.readValue(json, Line[].class));
    }

    static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
