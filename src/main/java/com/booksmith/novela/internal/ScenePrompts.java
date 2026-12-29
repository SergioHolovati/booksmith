package com.booksmith.novela.internal;

import com.booksmith.novela.internal.NovelaModel.Line;
import com.booksmith.novela.internal.NovelaModel.Scene;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * O pedido ao gerador de vídeo, em inglês, no formato do guia de prompts do Seedance 2.5: blocos com
 * rótulo, na ordem estilo, cena, primeiro quadro, personagens, lugar e objetos, continuidade, câmera, luz e áudio.
 * Cada bloco trava o que não pode mudar (rosto, roupa, lugar) e diz o que a câmera faz, com lente e movimento
 * definidos: é o que dá o ar de cinema e segura a continuidade entre as cenas.
 */
final class ScenePrompts {

    /** O público da novela infantil, no positivo: o gerador recusa pedidos com palavras negativas de risco. */
    static final String KIDS = "Children's show: wholesome, gentle and playful, everyone fully and modestly dressed, "
            + "soft friendly mood.";

    /** A língua falada no vídeo: a de quem usa o app (inglês para quem usa em inglês). */
    private static String spokenLanguage() {
        return com.booksmith.common.i18n.AppLocale.EN.equals(com.booksmith.common.i18n.AppLocale.current())
                ? "English" : "Brazilian Portuguese";
    }

    private ScenePrompts() {
    }

    /**
     * As vozes fixas da novela: a de cada personagem (pelo id) e a do narrador. A fixa vale mais que a voz escrita na
     * cena, para a voz não mudar de uma cena para outra.
     */
    record Voices(Map<UUID, String> cast, String narrator) {

        static final Voices NONE = new Voices(Map.of(), null);

        Voices {
            cast = cast == null ? Map.of() : Map.copyOf(cast);
        }

        String of(UUID speakerId) {
            String voice = speakerId == null ? narrator : cast.get(speakerId);
            return voice == null || voice.isBlank() ? null : voice.strip();
        }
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
        String camera = camera(scene.cameraShot(), scene.cameraMove());
        String base = scene.description() + " " + (camera.isEmpty() ? "Smooth natural motion, subtle camera movement"
                : camera) + ", consistent characters, cinematic lighting, no text on screen.";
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

    /** O acabamento de cinema de cada estilo: o que separa um filme de um vídeo genérico. */
    static String filmLook(String style) {
        return switch (style == null ? "" : style) {
            case "anime" -> "high-budget anime feature film, cinematic layouts, detailed painted backgrounds, "
                    + "dynamic light with soft bloom, expressive faces, smooth full animation";
            case "render3d" -> "high-end 3D animated feature film, physically based lighting, subsurface scattering on "
                    + "skin, rich textures, natural depth of field";
            case "watercolor" -> "hand-painted watercolor animated film, visible paper texture, soft bleeding edges, "
                    + "gentle light washes, cinematic composition";
            case "comic" -> "animated graphic novel, bold ink lines, halftone shading, strong cinematic angles, "
                    + "high-contrast color";
            default -> "cinematic live-action drama shot on a digital cinema camera with anamorphic lenses, fine "
                    + "organic film grain, natural skin texture with pores, gentle halation on highlights, deep filmic "
                    + "blacks, shallow depth of field";
        };
    }

    /** O plano, com a lente (campo de visão) travada: mudar de enquadramento é mover a câmera, não trocar a lente. */
    static String shotWords(String shot) {
        return switch (shot == null ? "" : shot) {
            case "wide" -> "wide establishing shot, 24mm lens (about 84 degree field of view), the whole place visible";
            case "medium" -> "medium shot from the waist up, 35mm lens (about 63 degree field of view)";
            case "close" -> "close-up on the face, 50mm lens (about 47 degree field of view), shallow depth of field";
            case "extreme" -> "extreme close-up on the detail, 85mm lens (about 29 degree field of view), very shallow "
                    + "depth of field";
            case "over" -> "over-the-shoulder shot, 50mm lens, the near shoulder soft in the foreground";
            default -> "";
        };
    }

    /** O movimento definido da câmera (o vago, como "movimento sutil", faz o gerador flutuar). */
    static String moveWords(String move) {
        return switch (move == null ? "" : move) {
            case "static" -> "locked-off tripod, no camera movement";
            case "push" -> "slow dolly push-in toward the subject";
            case "pull" -> "slow dolly pull-back away from the subject";
            case "track" -> "lateral tracking dolly alongside the action";
            case "handheld" -> "handheld camera with light natural operator shake";
            case "orbit" -> "slow orbit around the subject";
            case "crane" -> "crane up, rising above the scene";
            case "follow" -> "walking follow shot behind the subject";
            default -> "";
        };
    }

    static String camera(String shot, String move) {
        String s = shotWords(shot);
        String m = moveWords(move);
        return s.isEmpty() ? m : m.isEmpty() ? s : s + ", " + m;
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
     * Quando cada fala começa, em segundos: espalhadas pela cena, a primeira logo no começo. Dizer o tempo segura a
     * ordem e não deixa duas falas se atropelarem.
     */
    static List<Double> lineStarts(int count, int seconds) {
        double span = Math.max(1.0, seconds - 1.0);
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(i -> Math.round((0.5 + i * span / Math.max(1, count)) * 10) / 10.0).toList();
    }

    static String referencePrompt(Scene scene, String change, String style, List<Cast> cast, Map<UUID, String> names) {
        return referencePrompt(scene, change, style, cast, names, List.of());
    }

    static String referencePrompt(Scene scene, String change, String style, List<Cast> cast, Map<UUID, String> names,
                                  List<Place> world) {
        return referencePrompt(scene, change, style, cast, names, world, 5, false);
    }

    /**
     * O pedido com referências (Seedance): o quadro aprovado é o primeiro quadro ({@code @Image1}), a folha de cada
     * personagem trava o rosto ({@code @Image2}…), depois as folhas do lugar e dos objetos. Com {@code continuing}, o
     * vídeo da cena anterior vai como {@code @Video1} e a cena continua dele (só nos geradores que aceitam).
     *
     * @param names   o nome de cada personagem do elenco (para dizer quem fala cada fala)
     * @param seconds a duração do vídeo (para marcar o tempo das falas)
     */
    static String referencePrompt(Scene scene, String change, String style, List<Cast> cast, Map<UUID, String> names,
                                  List<Place> world, int seconds, boolean continuing) {
        return referencePrompt(scene, change, style, cast, names, world, seconds, continuing, Voices.NONE, 0);
    }

    /**
     * Idem, com as vozes fixas e, quando a cena continua a anterior no mesmo lugar, o último quadro da anterior como
     * referência de continuidade ({@code continuityImage} = o número da {@code @Image} dele; 0 = sem).
     */
    static String referencePrompt(Scene scene, String change, String style, List<Cast> cast, Map<UUID, String> names,
                                  List<Place> world, int seconds, boolean continuing, Voices voices,
                                  int continuityImage) {
        StringBuilder out = new StringBuilder();
        out.append("GLOBAL STYLE: ").append(styleWords(style)).append(", ").append(filmLook(style))
                .append(". Vertical 9:16 cinematic short drama, 24 fps, 180 degree shutter, motivated light only. ")
                .append("No text, no subtitles, no captions, no watermark. ");
        out.append("SCENE: ").append(scene.description().strip()).append(' ');
        out.append("FIRST FRAME: @Image1 is the storyboard frame and the first frame: keep its composition, blocking, ")
                .append("setting, lighting and clothing. ");
        if (!cast.isEmpty()) {
            out.append("CHARACTERS: ");
            for (int i = 0; i < cast.size(); i++) {
                out.append(cast.get(i).name()).append(" looks exactly like @Image").append(i + 2)
                        .append(" (same face, hair and body; clothing as in @Image1). ");
            }
            out.append("Identity and wardrobe locked to the references; nobody else appears. ");
        }
        if (!world.isEmpty()) {
            out.append("LOCATION AND PROPS: ");
            appendWorld(out, world, cast.size() + 2);
        }
        if (continuityImage > 0) {
            out.append("CONTINUITY: @Image").append(continuityImage).append(" is the last moment of the previous ")
                    .append("shot, right before this cut. Keep the same place, light, time of day, weather, clothing, ")
                    .append("hair and props as in it, and where everyone is in the room; this is a new camera angle ")
                    .append("after the cut, so do not copy its framing. ");
        }
        if (continuing) {
            out.append("CONTINUITY: @Video1 is the previous shot. The scene continues right after it ends, from a new ")
                    .append("camera angle: same place, light, time of day, clothing and characters. Do not repeat ")
                    .append("@Video1. ");
        }
        String camera = camera(scene.cameraShot(), scene.cameraMove());
        out.append("CAMERA: ").append(camera.isEmpty() ? "framing as in @Image1, slow subtle motivated camera move"
                        : camera)
                .append(". Physical cine lens, rectilinear, keep screen direction, no drone float, no speed ramps. ");
        String light = scene.lighting() == null ? "" : scene.lighting().strip();
        out.append("LIGHTING: ").append(light.isEmpty() ? "as in @Image1, from its visible light sources" : light)
                .append("; consistent across the shot. ");
        out.append("PERFORMANCE: natural, subtle acting, real weight and physics, eyes alive. ");
        appendAudio(out, scene, names, seconds, voices);
        if (change != null && !change.isBlank()) {
            out.append(" Important change from the previous attempt: ").append(change.strip());
        }
        return out.toString();
    }

    /** Quem aparece, pela ficha (Grátis: sem folha): o nome, a idade aparente e os traços. */
    record Described(String name, String apparentAge, String look) {
    }

    /**
     * O pedido só com texto (Grátis, sem quadro nem folha): o mesmo formato em blocos, com cada personagem descrito
     * pela ficha, para o rosto e a roupa não variarem entre as cenas.
     *
     * @param names o nome de cada personagem do elenco (para dizer quem fala cada fala)
     */
    static String textPrompt(Scene scene, String change, String style, List<Described> cast, Map<UUID, String> names,
                             int seconds) {
        return textPrompt(scene, change, style, cast, names, seconds, Voices.NONE);
    }

    /** Idem, com as vozes fixas da novela. */
    static String textPrompt(Scene scene, String change, String style, List<Described> cast, Map<UUID, String> names,
                             int seconds, Voices voices) {
        StringBuilder out = new StringBuilder();
        out.append("GLOBAL STYLE: ").append(styleWords(style)).append(", ").append(filmLook(style))
                .append(". Vertical 9:16 cinematic short drama, 24 fps, 180 degree shutter, motivated light only. ")
                .append("No text, no subtitles, no captions, no watermark. ");
        out.append("SCENE: ").append(scene.description().strip()).append(' ');
        if (!cast.isEmpty()) {
            out.append("CHARACTERS: ");
            for (Described member : cast) {
                out.append(member.name());
                String age = member.apparentAge() == null ? "" : member.apparentAge().strip();
                String look = member.look() == null ? "" : member.look().strip();
                if (!age.isEmpty() || !look.isEmpty()) {
                    out.append(" (").append(age).append(!age.isEmpty() && !look.isEmpty() ? ", " : "").append(look)
                            .append(')');
                }
                out.append(". ");
            }
            out.append("Same faces, hair and clothing all through the shot; nobody else appears. ");
        }
        String camera = camera(scene.cameraShot(), scene.cameraMove());
        out.append("CAMERA: ").append(camera.isEmpty() ? "slow subtle motivated camera move" : camera)
                .append(". Physical cine lens, rectilinear, keep screen direction, no drone float, no speed ramps. ");
        String light = scene.lighting() == null ? "" : scene.lighting().strip();
        out.append("LIGHTING: ").append(light.isEmpty() ? "natural, from the visible light sources" : light)
                .append("; consistent across the shot. ");
        out.append("PERFORMANCE: natural, subtle acting, real weight and physics, eyes alive. ");
        appendAudio(out, scene, names, seconds, voices);
        if (change != null && !change.isBlank()) {
            out.append(" Important change from the previous attempt: ").append(change.strip());
        }
        return out.toString();
    }

    /** O bloco do áudio: as falas na ordem, com o tempo de cada uma, o som do lugar e nada de música. */
    private static void appendAudio(StringBuilder out, Scene scene, Map<UUID, String> names, int seconds,
                                    Voices voices) {
        out.append("AUDIO: ");
        List<Line> lines = spoken(scene);
        List<Double> starts = lineStarts(lines.size(), seconds);
        if (lines.size() > 1) {
            out.append("Dialogue, in this exact order, each line by its own distinct voice: ");
        }
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                out.append("Then ");
            }
            out.append("at ").append(String.format(Locale.ROOT, "%.1f", starts.get(i))).append("s ");
            appendLine(out, lines.get(i), names, voices);
        }
        out.append(lines.isEmpty() ? "Nobody speaks. " : "Nothing else is spoken; every line is a complete sentence. ");
        out.append("Natural ambient sound and foley matching the place. No music.");
    }

    static String editPrompt(String change, List<Cast> cast) {
        return editPrompt(change, cast, List.of());
    }

    /**
     * Ajuste do vídeo pronto: @Video1 é o vídeo atual e só muda o que o autor pediu; as folhas do elenco (@Image1…)
     * seguram os rostos.
     */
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

    private static void appendLine(StringBuilder out, Line line, Map<UUID, String> names, Voices voices) {
        String speaker = line.speakerId() == null ? null : names.get(line.speakerId());
        // A voz fixa (do personagem ou do narrador) vale mais que a da cena: é a mesma em todas as cenas
        String fixed = voices.of(speaker == null ? null : line.speakerId());
        String voice = fixed != null ? ", with " + fixed + " (the same voice in every scene)"
                : line.voice() == null || line.voice().isBlank() ? "" : ", with " + line.voice().strip();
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
