package com.booksmith.novela.internal;

import com.booksmith.novela.internal.NovelaModel.Line;
import com.booksmith.novela.internal.NovelaModel.Scene;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** O pedido ao gerador de vídeo, em inglês: o movimento da cena, o estilo, quem aparece e o que cada um diz. */
final class ScenePrompts {

    /** A língua falada no vídeo: a de quem usa o app (inglês para quem usa em inglês). */
    private static String spokenLanguage() {
        return com.booksmith.common.i18n.AppLocale.EN.equals(com.booksmith.common.i18n.AppLocale.current())
                ? "English" : "Brazilian Portuguese";
    }

    private ScenePrompts() {
    }

    /** Quem aparece, na ordem da cena, com a folha aprovada (vira {@code @Image2}, {@code @Image3}…). */
    record Cast(String name, String reference) {
    }

    /** Um cenário ({@code location}) ou objeto ({@code prop}) da cena, com a folha aprovada (vem depois do elenco). */
    record Place(String kind, String name, String reference) {
    }

    /** O que é cada folha de cenário e objeto: o lugar e o objeto saem iguais à folha. */
    static void appendWorld(StringBuilder out, List<Place> world, int firstImage) {
        for (int i = 0; i < world.size(); i++) {
            Place place = world.get(i);
            out.append("prop".equals(place.kind())
                    ? "The " + place.name() + " looks exactly like @Image" + (firstImage + i)
                            + " (same design, shape, materials and colors). "
                    : "The place, " + place.name() + ", looks exactly like @Image" + (firstImage + i)
                            + " (same architecture, layout, furniture, materials and colors). ");
        }
    }

    /** O movimento da cena: a descrição do autor e um pedido de câmera calma, sem texto na tela. */
    static String motionPrompt(Scene scene, String change) {
        String base = scene.description() + " Smooth natural motion, subtle camera movement, consistent characters, "
                + "cinematic lighting, no text on screen.";
        return change == null || change.isBlank() ? base : base + " Important change from the previous attempt: " + change;
    }

    /** O estilo da novela, em palavras para o gerador de vídeo. */
    static String styleWords(String style) {
        return switch (style == null ? "" : style) {
            case "anime" -> "anime style animation";
            case "render3d" -> "3D animated film style";
            case "watercolor" -> "watercolor animation style";
            case "comic" -> "comic book animation style";
            default -> "photorealistic live-action";
        };
    }

    /** As falas da cena; a cena antiga (sem lista) tem uma só, a narração. */
    static List<Line> spoken(Scene scene) {
        if (scene.lines() != null && !scene.lines().isEmpty()) {
            return scene.lines();
        }
        String line = scene.narration() == null ? "" : scene.narration().strip();
        return line.isEmpty() ? List.of() : List.of(new Line(scene.speakerId(), line, scene.voice()));
    }

    /**
     * O pedido com referências (Seedance): o quadro aprovado guia a composição ({@code @Image1}), a folha de cada
     * personagem guia o rosto e o corpo ({@code @Image2}…), e a narração é dita em português por quem fala, com a voz
     * descrita. Sem legenda no vídeo: a legenda entra no app e no filme.
     *
     * @param names o nome de cada personagem do elenco (para dizer quem fala cada fala)
     */
    static String referencePrompt(Scene scene, String change, String style, List<Cast> cast, Map<UUID, String> names) {
        return referencePrompt(scene, change, style, cast, names, List.of());
    }

    /** Idem, com as folhas dos cenários e objetos da cena depois das do elenco. */
    static String referencePrompt(Scene scene, String change, String style, List<Cast> cast, Map<UUID, String> names,
                                  List<Place> world) {
        StringBuilder out = new StringBuilder();
        out.append("Cinematic vertical short drama shot, ").append(styleWords(style)).append(". ");
        out.append("@Image1 is the storyboard frame: keep its composition, setting, lighting and clothing. ");
        for (int i = 0; i < cast.size(); i++) {
            out.append(cast.get(i).name()).append(" looks exactly like @Image").append(i + 2)
                    .append(" (same face, hair and body; clothing as in @Image1). ");
        }
        appendWorld(out, world, cast.size() + 2);
        out.append("Scene: ").append(scene.description()).append(' ');
        List<Line> lines = spoken(scene);
        if (lines.size() > 1) {
            out.append("Dialogue, in this exact order, each line by its own distinct voice: ");
        }
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                out.append("Then ");
            }
            appendLine(out, lines.get(i), names);
        }
        out.append("Natural ambient sound matching the scene. No text, no subtitles on screen.");
        if (change != null && !change.isBlank()) {
            out.append(" Important change from the previous attempt: ").append(change.strip());
        }
        return out.toString();
    }

    /**
     * Ajuste do vídeo pronto: @Video1 é o vídeo atual e só muda o que o autor pediu; as folhas do elenco (@Image1…)
     * seguram os rostos.
     */
    static String editPrompt(String change, List<Cast> cast) {
        return editPrompt(change, cast, List.of());
    }

    static String editPrompt(String change, List<Cast> cast, List<Place> world) {
        StringBuilder out = new StringBuilder();
        out.append("Edit @Video1. Change only this: ").append(change.strip()).append(' ');
        out.append("Keep everything else exactly as in @Video1: characters, faces, clothing, setting, lighting, "
                + "camera movement, timing, dialogue, voices and sound. ");
        for (int i = 0; i < cast.size(); i++) {
            out.append(cast.get(i).name()).append(" looks exactly like @Image").append(i + 1)
                    .append(" (same face, hair and body). ");
        }
        appendWorld(out, world, cast.size() + 1);
        out.append("No text, no subtitles on screen.");
        return out.toString();
    }

    private static void appendLine(StringBuilder out, Line line, Map<UUID, String> names) {
        String speaker = line.speakerId() == null ? null : names.get(line.speakerId());
        String voice = line.voice() == null || line.voice().isBlank() ? "" : ", with " + line.voice().strip();
        if (speaker != null) {
            out.append(speaker).append(" says in ").append(spokenLanguage()).append(", lips moving in sync").append(voice)
                    .append(": \"").append(line.text()).append("\" ");
        } else {
            out.append("Voice-over narration in ").append(spokenLanguage())
                    .append(voice.isEmpty() ? ", calm narrator voice" : voice).append(": \"").append(line.text())
                    .append("\" ");
        }
    }
}
