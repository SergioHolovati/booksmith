package com.booksmith.assist.internal.illustration;

import com.booksmith.common.error.ApiException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Monta o pedido ao gerador. Princípios (o FLUX obedece melhor assim, e o texto do pedido não custa nada; a
 * cobrança é por imagem):
 * <ul>
 *   <li><b>Curto e na ordem de importância:</b> primeiro o que a imagem mostra, depois quem, onde, luz e clima,
 *       composição, estilo e, por último, o que não pode ter. Cada parte é uma frase curta separada por ponto.</li>
 *   <li><b>Só o que se vê:</b> da ficha entram os traços visuais (espécie, idade, pele, olhos, cabelo, corpo, roupa,
 *       marcas), em ordem fixa e com teto de tamanho; personalidade, voz e valores ficam de fora.</li>
 *   <li><b>Opções fechadas:</b> cada escolha do formulário vira uma frase testada; valor desconhecido é recusado.
 *       Texto livre só na cena, no tema da capa e no "mais algum detalhe", com limite.</li>
 *   <li><b>Referências fazem o resto:</b> o retrato do personagem vai como imagem; o texto só reforça.</li>
 * </ul>
 */
final class IllustrationPrompt {

    static final int MAX_SCENE = 600;
    static final int MAX_SUBJECT = 300;
    static final int MAX_EXTRA = 300;
    static final int MAX_CHARACTERS = 4;
    static final int MAX_PLACE_CHARS = 180;

    /**
     * O "como um filme" da novela: foto de cinema, não desenho realista. "realistic illustration" fazia o gerador
     * pintar; dizer câmera, lente e pele de verdade (e o que não é) é o que dá cara de foto.
     */
    static final String PHOTO = "photo";
    static final String PHOTO_LOOK = "photorealistic live-action film still, real photograph shot on a 35mm cinema "
            + "camera, natural skin texture, realistic lighting and depth of field; not a drawing, not a painting, "
            + "not an illustration, not 3D animation";

    static final Map<String, String> STYLES = Map.ofEntries(
            Map.entry("lineart", "clean fine-line ink illustration"),
            Map.entry("watercolor", "watercolor painting, soft washes, paper texture"),
            Map.entry("ink", "ink and brush drawing, bold blacks, cross-hatching"),
            Map.entry("pencil", "graphite pencil drawing, soft shading"),
            Map.entry("anime", "anime illustration, expressive eyes, cel shading"),
            Map.entry("render3d", "3D animated film style render, soft cinematic lighting"),
            Map.entry("cartoon", "cartoon illustration, simple shapes"),
            Map.entry("comic", "western comic book art, inked outlines"),
            Map.entry("childrens", "children's picture book illustration, warm and whimsical"),
            Map.entry("realistic", "realistic illustration, natural lighting, detailed"),
            Map.entry("oil", "oil painting, rich brushstrokes"),
            Map.entry("digital", "digital painting, painterly, cinematic lighting"),
            Map.entry("celshading", "cel-shaded illustration, flat colors, hard shadows"),
            Map.entry("pixel", "pixel art, limited palette"),
            Map.entry("woodcut", "woodcut print, linocut texture, high contrast"),
            Map.entry(PHOTO, PHOTO_LOOK));

    /** O público da novela infantil, dito no positivo (palavras negativas fazem o filtro do gerador recusar). */
    static final String KIDS = "Wholesome, gentle, family-friendly scene for a children's show, everyone fully and "
            + "modestly dressed.";

    /** O estilo da novela → o do gerador: "realistic" (como um filme) vira foto; os outros ficam. */
    static String novelaArt(String style) {
        return "realistic".equals(style) ? PHOTO : style;
    }

    static final Map<String, String> PALETTES = Map.of(
            "warm", "warm palette", "cool", "cool palette", "neutral", "muted palette",
            "vibrant", "vibrant saturated palette", "pastel", "soft pastel palette");

    static final Map<String, String> DETAILS = Map.of(
            "simple", "minimal detail", "medium", "moderate detail", "rich", "highly detailed");

    static final Map<String, String> BACKGROUNDS = Map.of(
            "scene", "with a fitting background", "plain", "plain solid background",
            "white", "clean white background, isolated subject");

    static final Map<String, String> FRAMINGS = Map.of(
            "face", "head-and-shoulders portrait", "half", "half-body portrait", "full", "full-body portrait");

    static final Map<String, String> EXPRESSIONS = Map.ofEntries(
            Map.entry("neutral", "neutral expression"), Map.entry("smile", "gentle smile"),
            Map.entry("laugh", "laughing"), Map.entry("serious", "serious, determined"),
            Map.entry("angry", "angry"), Map.entry("sad", "sad"),
            Map.entry("fear", "frightened"), Map.entry("surprise", "surprised"),
            Map.entry("smirk", "confident smirk"), Map.entry("thoughtful", "pensive"));

    static final Map<String, String> TIMES = Map.of(
            "dawn", "dawn light", "day", "daylight", "dusk", "golden hour, warm low sun",
            "night", "night, moonlight", "storm", "stormy, dramatic light", "indoor", "soft interior light");

    static final Map<String, String> MOODS = Map.of(
            "calm", "calm, serene mood", "tense", "tense, suspenseful mood", "joyful", "joyful, bright mood",
            "melancholic", "melancholic mood", "mysterious", "mysterious, shadowy mood", "epic", "epic, grand mood",
            "romantic", "romantic, intimate mood", "eerie", "eerie, unsettling mood");

    static final Map<String, String> SHOTS = Map.of(
            "wide", "wide establishing shot", "medium", "medium shot", "close", "close-up",
            "low", "low-angle shot", "high", "high-angle shot");

    /** Formato → largura × altura (≈1 MP, o que o fornecedor cobra como 1; múltiplos de 32). */
    static final Map<String, int[]> FORMATS = Map.of(
            "page", new int[] {896, 1152},
            "opening", new int[] {1216, 832},
            "vignette", new int[] {1024, 1024});
    static final int[] PORTRAIT_SIZE = {896, 1152};
    /** Folha de referência: horizontal, ~1 MP (o preço do gerador sobe por megapixel). */
    static final int[] SHEET_SIZE = {1344, 768};
    /** Quadro da novela: em pé, perto de 9:16 (o vídeo sai vertical a partir dele). */
    static final int[] FRAME_SIZE = {768, 1344};
    /** Capa 1:1,6 (1600 × 2560 do editor), abaixo de 1 MP. */
    static final int[] COVER_SIZE = {800, 1280};

    private IllustrationPrompt() {
    }

    record Style(String art, boolean color, String palette, String detail, String background) {
    }

    /**
     * Um personagem: nome e os traços da ficha, campo → código da opção ({@code green}, {@code wings,tail}) ou o
     * texto livre do autor; {@code age} é a idade escrita na ficha ("6 meses").
     */
    record Person(String name, Map<String, String> traits) {
    }

    /** O lugar da cena: nome, tipo ("cidade", "casa"…) e a descrição curta da ficha. */
    record Place(String name, String type, String description) {
    }

    record ScenePlan(String text, String placeHint, List<Person> people, String time, String mood, String shot,
                     String format) {
    }

    static String portrait(Style style, Person person, String framing, String expression, String extra) {
        return portrait(style, person, framing, expression, extra, false);
    }

    /**
     * @param example a última imagem de referência é o exemplo que o autor enviou para o visual do personagem (como na
     *                folha): segue o desenho dele, redesenhado no estilo escolhido
     */
    static String portrait(Style style, Person person, String framing, String expression, String extra,
                           boolean example) {
        List<String> parts = new ArrayList<>();
        parts.add(require(FRAMINGS, framing, "framing") + " of " + describe(person) + ", " + require(EXPRESSIONS, expression, "expression"));
        parts.add(styleLine(style));
        if (example) {
            parts.add("the LAST reference image is the author's visual example for this character: follow its design "
                    + "closely (face, hair, body shape, colors, outfit and any creature features), redrawn in the art "
                    + "style above; ignore its background, framing and any text in it");
        }
        addExtra(parts, extra);
        parts.add("single character, no text, no watermark");
        return join(parts);
    }

    /** Quatro opções de rosto: o que muda entre elas (para não sair a mesma foto quatro vezes), por tipo. */
    static final int FACE_OPTIONS = 4;
    private static final List<String> HUMAN_FACES = List.of("an oval face", "a square jawline", "a round face",
            "a long, angular face");
    private static final List<String> BABY_FACES = List.of("chubby round cheeks", "big curious eyes",
            "a small button nose", "a wide gummy smile");
    private static final List<String> CREATURE_FACES = List.of("a broad, heavy head", "a narrow, elegant head",
            "a rugged head with distinctive markings", "a young-looking head with large eyes");

    /**
     * Uma opção de rosto para o elenco da novela (o autor vê quatro e escolhe uma, que vira o exemplo da folha). Foto
     * de teste de elenco: cabeça e ombros, de frente, fundo neutro. A idade vai no sujeito ("a 6-month-old baby
     * boy"), dita no positivo, sem palavras que o filtro do gerador lê como suspeitas.
     *
     * @param variant 0 a 3: o que muda entre as opções
     */
    static String face(Style style, Person person, int variant) {
        CharacterLook.Kind kind = CharacterLook.kind(person.traits());
        int pick = Math.floorMod(variant, FACE_OPTIONS);
        List<String> parts = new ArrayList<>();
        switch (kind) {
            case CREATURE -> {
                parts.add("Close-up portrait of the head of " + describe(person) + ", facing the camera, calm");
                parts.add("a unique individual with " + CREATURE_FACES.get(pick));
            }
            case BABY -> {
                parts.add("Close-up portrait of " + describe(person) + ", face and shoulders, looking at the camera, "
                        + "calm and content");
                parts.add("a unique real baby with " + BABY_FACES.get(pick));
            }
            default -> {
                parts.add("Casting headshot: head-and-shoulders portrait of " + describe(person)
                        + ", facing the camera, neutral relaxed expression");
                parts.add("a unique individual with " + HUMAN_FACES.get(pick)
                        + " and natural, distinctive features, like a real person cast for a film, not a fashion model");
            }
        }
        parts.add(styleLine(new Style(style.art(), style.color(), style.palette(), style.detail(), "white")));
        parts.add(kind == CharacterLook.Kind.CREATURE ? "soft even studio light" : "soft even studio light, dressed");
        parts.add("single character, no text, no watermark");
        return join(parts);
    }

    /**
     * A folha de referência. Sem palavras negativas ("sem nudez", "menor de idade"): o filtro do gerador lê essa
     * combinação como pedido suspeito e recusa a folha de criança e adolescente. A roupa vem descrita no positivo; a
     * proteção fica na checagem da ficha, no filtro mais rígido quando há menor e na moderação da imagem pronta.
     */
    static String sheet(Style style, Person person) {
        return sheet(style, person, false);
    }

    /**
     * Frente, três quartos, perfil e costas de corpo inteiro e três closes do rosto, no fundo branco. Bebê aparece
     * sentado (não fica em pé); criatura na postura dela (quatro patas), sem roupa de gente.
     *
     * @param example a última imagem de referência é o exemplo (o rosto) que o autor escolheu
     */
    static String sheet(Style style, Person person, boolean example) {
        CharacterLook.Kind kind = CharacterLook.kind(person.traits());
        List<String> parts = new ArrayList<>();
        switch (kind) {
            case CREATURE -> {
                parts.add("Creature reference sheet (model sheet) of " + describe(person));
                parts.add("turnaround in one row: front view, three-quarter view, side view and back view, full body "
                        + "in its natural stance, same proportions and markings in every view");
                parts.add("a second row with three head close-ups: calm, curious, alert");
            }
            case BABY -> {
                parts.add("Character reference sheet (model sheet) of " + describe(person));
                parts.add("one row with the whole baby sitting on the floor: front view, three-quarter view, side view "
                        + "and back view, same outfit and proportions in every view");
                parts.add("a second row with three face close-ups: calm, smiling, curious");
            }
            default -> {
                parts.add("Character reference sheet (model sheet) of " + describe(person));
                parts.add("turnaround in one row: front view, three-quarter view, side view and back view, full body, "
                        + "same outfit and proportions in every view, standing neutral pose, arms relaxed");
                parts.add("a second row with three head close-ups: neutral, smiling, serious");
            }
        }
        parts.add(styleLine(new Style(style.art(), style.color(), style.palette(), style.detail(), "white")));
        if (kind == CharacterLook.Kind.HUMAN) {
            parts.add("dressed as described, relaxed friendly posture");
        }
        if (example) {
            parts.add("the LAST reference image is the face the author chose for this character: keep exactly that "
                    + "face, " + (kind == CharacterLook.Kind.CREATURE ? "head, colors and markings" : "hair and skin")
                    + " in every view, in the style above; ignore its background, framing and any text in it");
        }
        parts.add("no text, no labels, no watermark");
        return join(parts);
    }

    /**
     * A folha de um cenário ({@code location}) ou de um objeto ({@code prop}) da novela: o mesmo lugar ou objeto visto
     * de vários lados, sem gente, para o quadro e o vídeo saírem iguais em todas as cenas.
     *
     * @param example a última imagem de referência é o exemplo que o autor escolheu
     */
    static String world(Style style, String kind, String name, String description, boolean example) {
        String what = required(description, MAX_SCENE, "Descreva o cenário ou o objeto.", "A descrição");
        String title = clip(name == null ? "" : name.strip(), 80);
        List<String> parts = new ArrayList<>();
        if ("prop".equals(kind)) {
            parts.add("Prop reference sheet (object design sheet) of " + title + ": " + what);
            parts.add("turnaround in one row: front view, three-quarter view, side view and back view, plus one "
                    + "close-up of its details; the same object with the same shape, proportions, materials and colors "
                    + "in every view");
            parts.add(styleLine(new Style(style.art(), style.color(), style.palette(), style.detail(), "white")));
            parts.add("no people, no hands");
        } else {
            parts.add("Environment reference sheet (location design sheet) of " + title + ": " + what);
            parts.add("three panels side by side: a wide establishing view, a medium view from the opposite side and "
                    + "a close view of a characteristic corner; the same place with the same architecture, layout, "
                    + "furniture, materials and colors in every panel, soft neutral light");
            parts.add(styleLine(new Style(style.art(), style.color(), style.palette(), style.detail(), "scene")));
            parts.add("empty place, no people, no characters");
        }
        if (example) {
            parts.add("the LAST reference image is the author's visual example: follow its design closely (shapes, "
                    + "materials, colors), redrawn in the art style above; ignore any text in it");
        }
        parts.add("no text, no labels, no watermark");
        return join(parts);
    }

    /**
     * O que é cada folha de cenário e de objeto no quadro e no vídeo: o lugar e o objeto ficam iguais aos da folha.
     *
     * @param firstRef o número da primeira dessas referências
     */
    static String worldRefs(List<String> kinds, List<String> names, int firstRef) {
        List<String> map = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            map.add("prop".equals(kinds.get(i))
                    ? "reference image " + (firstRef + i) + " is the object " + names.get(i)
                            + " (same design, shape, materials and colors)"
                    : "reference image " + (firstRef + i) + " is the place " + names.get(i)
                            + " (same architecture, layout, furniture, materials and colors; it holds no people)");
        }
        return String.join("; ", map);
    }

    static String scene(Style style, String scene, Place place, List<Person> people, String time, String mood,
                        String shot, String extra) {
        String text = required(scene, MAX_SCENE, "Descreva a cena que a ilustração deve mostrar.", "A descrição da cena");
        List<String> parts = new ArrayList<>();
        parts.add((PHOTO.equals(style.art()) ? "Film still: " : "Book illustration: ") + text);
        if (!people.isEmpty()) {
            List<String> who = new ArrayList<>();
            for (Person person : people) {
                who.add(describe(person));
            }
            parts.add("Characters: " + String.join("; ", who) + " (match the reference images)");
        }
        if (place != null) {
            parts.add("Setting: " + describe(place));
        }
        addOptional(parts, TIMES, time, "time");
        addOptional(parts, MOODS, mood, "mood");
        addOptional(parts, SHOTS, shot, "shot");
        parts.add(styleLine(style));
        addExtra(parts, extra);
        parts.add("no text, no watermark");
        return join(parts);
    }

    /**
     * O quadro da novela ajustado: a primeira referência é o quadro anterior e só muda o que o autor pediu. O resto
     * (enquadramento, personagens, roupa, luz, estilo) fica como está: é o que dá precisão ao refazer.
     */
    static String frameEdit(Style style, String scene, String change, List<Person> people, String look) {
        String text = required(scene, MAX_SCENE, "Descreva a cena que a ilustração deve mostrar.", "A descrição da cena");
        String what = required(change, MAX_EXTRA, "Diga o que mudar no quadro.", "O que mudar");
        List<String> parts = new ArrayList<>();
        parts.add("Edit the first reference image (the current film frame). Change only this: " + what);
        parts.add("Keep everything else exactly the same: composition, camera angle, framing, background, lighting, "
                + "clothing and art style");
        parts.add("Scene: " + text);
        if (!people.isEmpty()) {
            List<String> who = new ArrayList<>();
            for (Person person : people) {
                who.add(describe(person));
            }
            parts.add("Characters: " + String.join("; ", who) + " (" + look + ", from the other reference images)");
        }
        parts.add(styleLine(style));
        parts.add("vertical cinematic film still, no text, no watermark");
        return join(parts);
    }

    /**
     * Quem é quem no quadro: quantas pessoas aparecem (nem mais, nem menos) e qual imagem de referência é de cada uma.
     * Sem isso, com dois personagens o gerador às vezes troca os rostos ou põe gente a mais.
     *
     * @param people    os nomes de quem aparece, na ordem da cena
     * @param refNames  o nome de cada imagem de referência, na ordem em que vão (null = não se sabe; só conta)
     * @param firstRef  o número da primeira referência de personagem (2 quando a 1 é o quadro anterior)
     */
    static String whoIsWho(List<String> people, List<String> refNames, int firstRef) {
        if (people.isEmpty()) {
            return "No people in the frame";
        }
        StringBuilder out = new StringBuilder();
        out.append(people.size() == 1 ? "Exactly one person in the frame: " + people.getFirst()
                : "Exactly " + people.size() + " people in the frame: " + String.join(", ", people));
        out.append("; no other people, no extras, no crowd");
        if (refNames != null && !refNames.isEmpty()) {
            List<String> map = new ArrayList<>();
            for (int i = 0; i < refNames.size(); i++) {
                map.add("reference image " + (firstRef + i) + " is " + refNames.get(i));
            }
            out.append(". ").append(String.join(", ", map))
                    .append("; each person keeps the face, hair and body of their own reference, never swapped");
        }
        return out.toString();
    }

    /**
     * Ajuste de uma imagem já gerada (retrato, cena, capa, folha): a primeira referência é a imagem atual e só muda o
     * que o autor pediu; o pedido original vem depois, como contexto.
     */
    static String adjust(String change, String original) {
        return "Edit the first reference image. Change only this: " + change + ". Keep everything else exactly the "
                + "same: composition, pose, framing, faces, clothing, colors, lighting and art style. "
                + "Original request, for context: " + original;
    }

    /** A arte da capa, sem letras: o título e o autor entram depois, no editor de capa. */
    static String cover(Style style, String title, boolean fanfic, String subject, List<Person> people, String mood,
                        String extra) {
        return cover(style, title, fanfic, subject, null, null, people, mood, extra);
    }

    /**
     * A arte da capa a partir do universo: o tema escrito pelo autor ou, em branco, a história (a sinopse) com quem
     * e onde ele escolheu. Sem tema, sem sinopse, sem personagem e sem lugar, não há do que fazer a capa.
     *
     * @param story a sinopse do livro (já conferida), usada só quando o tema fica em branco
     * @param place o lugar do universo onde a capa se passa (ou null)
     */
    static String cover(Style style, String title, boolean fanfic, String subject, String story, Place place,
                        List<Person> people, String mood, String extra) {
        String text = subject == null ? "" : subject.strip().replaceAll("\\s+", " ");
        if (text.length() > MAX_SUBJECT) {
            throw ApiException.unprocessable("illustration_invalid",
                    "O tema da capa passa de %d caracteres.".formatted(MAX_SUBJECT))
                    .withMessageKey("illustration_invalid.12").withArgs(MAX_SUBJECT);
        }
        String plot = story == null ? "" : story.strip().replaceAll("\\s+", " ").replaceAll("[.\\s]+$", "");
        if (text.isEmpty() && plot.isEmpty() && place == null && people.isEmpty()) {
            throw ApiException.unprocessable("illustration_invalid",
                    "Diga o que a capa deve mostrar ou escolha quem e onde aparece.")
                    .withMessageKey("illustration_invalid.13");
        }
        List<String> parts = new ArrayList<>();
        String kind = "Book cover artwork" + (fanfic ? " for a fan fiction" : "");
        if (!text.isEmpty()) {
            parts.add(kind + ": " + text);
        } else {
            parts.add(kind + ": one striking, iconic image that captures the story and its world");
            if (!plot.isEmpty()) {
                parts.add("Story: " + clip(plot, MAX_SUBJECT));
            }
        }
        if (!people.isEmpty()) {
            List<String> who = new ArrayList<>();
            for (Person person : people) {
                who.add(describe(person));
            }
            parts.add("Characters: " + String.join("; ", who) + " (match the reference images)");
        }
        if (place != null) {
            parts.add("Setting: " + describe(place));
        }
        addOptional(parts, MOODS, mood, "mood");
        parts.add("vertical composition, main subject in the middle and lower part, calm empty area in the top third for the title");
        parts.add(styleLine(style));
        addExtra(parts, extra);
        parts.add("no text, no letters, no title, no watermark");
        return join(parts);
    }

    static int[] size(String format) {
        int[] size = FORMATS.get(format);
        if (size == null) {
            throw invalid("format");
        }
        return size;
    }

    /** "Lia, a young adult woman (light brown skin, green eyes, long curly red hair, wearing a leather jacket)". */
    static String describe(Person person) {
        return CharacterLook.describe(person);
    }

    static String describe(Place place) {
        StringBuilder text = new StringBuilder(place.name());
        if (place.type() != null && !place.type().isBlank()) {
            text.append(", a ").append(place.type().strip().toLowerCase(Locale.ROOT));
        }
        if (place.description() != null && !place.description().isBlank()) {
            String description = place.description().strip().replaceAll("\\s+", " ");
            if (description.length() > MAX_PLACE_CHARS) {
                int cut = description.lastIndexOf(' ', MAX_PLACE_CHARS);
                description = description.substring(0, cut > 60 ? cut : MAX_PLACE_CHARS) + "…";
            }
            text.append(": ").append(description);
        }
        return text.toString();
    }

    private static String styleLine(Style style) {
        if (PHOTO.equals(style.art())) {
            // Foto: paleta "vibrante" e "muito detalhada" puxam para ilustração; aqui vale a cor natural do filme
            return PHOTO_LOOK + ", " + (style.color() ? "natural cinematic color grading" : "black and white film photo")
                    + ", " + require(BACKGROUNDS, style.background(), "background").replace("clean white background",
                    "plain white studio backdrop");
        }
        return require(STYLES, style.art(), "art") + ", "
                + (style.color() ? require(PALETTES, style.palette(), "palette")
                        : "black and white, grayscale, for black-ink printing") + ", "
                + require(DETAILS, style.detail(), "detail") + ", "
                + require(BACKGROUNDS, style.background(), "background");
    }

    private static void addOptional(List<String> parts, Map<String, String> options, String value, String field) {
        if (value == null || value.isBlank()) {
            return;
        }
        parts.add(require(options, value, field));
    }

    private static void addExtra(List<String> parts, String extra) {
        if (extra == null || extra.isBlank()) {
            return;
        }
        if (extra.strip().length() > MAX_EXTRA) {
            throw ApiException.unprocessable("illustration_invalid",
                    "O pedido extra passa de %d caracteres.".formatted(MAX_EXTRA)).withMessageKey("illustration_invalid.9").withArgs(MAX_EXTRA);
        }
        parts.add(extra.strip());
    }

    /** Corta no último espaço antes do limite, com reticências. */
    private static String clip(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int cut = text.lastIndexOf(' ', max);
        return text.substring(0, cut > max / 3 ? cut : max) + "…";
    }

    private static String required(String value, int max, String missing, String what) {
        String text = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (text.isEmpty()) {
            throw ApiException.unprocessable("illustration_invalid", missing);
        }
        if (text.length() > max) {
            throw ApiException.unprocessable("illustration_invalid", what + " passa de %d caracteres.".formatted(max));
        }
        return text;
    }

    private static String join(List<String> parts) {
        return String.join(". ", parts) + ".";
    }

    private static String require(Map<String, String> options, String value, String field) {
        String text = value == null ? null : options.get(value);
        if (text == null) {
            throw invalid(field);
        }
        return text;
    }

    private static ApiException invalid(String field) {
        return ApiException.unprocessable("illustration_invalid", "Opção inválida no formulário (" + field + ").").withMessageKey("illustration_invalid.10");
    }
}
