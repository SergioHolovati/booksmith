package com.booksmith.assist.internal.illustration;

import com.booksmith.universe.api.CharacterAge;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A descrição do personagem para o gerador, em inglês e na ordem que ele obedece (06/12/2026):
 * <ol>
 *   <li><b>Quem é, primeiro:</b> idade + gênero + espécie numa expressão só ("a 6-month-old baby boy", "a baby
 *       dragon"). A idade escrita na ficha ("6 meses") vale mais que a aparente; é o que o gerador mais respeita.</li>
 *   <li><b>Só o que distingue:</b> pele, olhos, cabelo, barba, porte, traços fantásticos (asas, cauda), marcas,
 *       óculos, roupa e acessórios. Formato de rosto e de olhos, ombros, tórax e postura saíram: brigavam com as
 *       imagens de referência e embaralhavam a descrição.</li>
 *   <li><b>Códigos do formulário viram frases em inglês testadas</b>; texto livre do autor vai como escrito,
 *       cortado.</li>
 *   <li><b>Criatura não é gente:</b> dragão, animal e criatura não ganham cabelo, roupa nem corpo humano; ganham a
 *       anatomia do bicho ("non-humanoid, four legs").</li>
 * </ol>
 */
final class CharacterLook {

    /** Teto da parte dos traços (o sujeito nunca é cortado). */
    static final int MAX_TRAITS_CHARS = 380;
    private static final int MAX_FREE_TEXT = 80;

    enum Kind { HUMAN, BABY, CREATURE }

    private static final Set<String> CREATURE_CODES = Set.of("dragon", "animal", "creature");

    /** Espécie escrita pelo autor → inglês (só as comuns; o resto vai como escrito). */
    private static final Map<String, String> SPECIES_WORDS = Map.ofEntries(
            Map.entry("dragao", "dragon"), Map.entry("dragon", "dragon"), Map.entry("dinossauro", "dinosaur"),
            Map.entry("cachorro", "dog"), Map.entry("cao", "dog"), Map.entry("cachorrinho", "puppy"),
            Map.entry("gato", "cat"), Map.entry("gata", "cat"), Map.entry("gatinho", "kitten"),
            Map.entry("cavalo", "horse"), Map.entry("lobo", "wolf"), Map.entry("raposa", "fox"),
            Map.entry("urso", "bear"), Map.entry("coelho", "rabbit"), Map.entry("passaro", "bird"),
            Map.entry("leao", "lion"), Map.entry("tigre", "tiger"), Map.entry("unicornio", "unicorn"),
            Map.entry("grifo", "griffin"), Map.entry("fenix", "phoenix"), Map.entry("serpente", "snake"),
            Map.entry("cobra", "snake"), Map.entry("monstro", "monster"), Map.entry("coruja", "owl"),
            Map.entry("macaco", "monkey"), Map.entry("elefante", "elephant"), Map.entry("tartaruga", "turtle"),
            Map.entry("dog", "dog"), Map.entry("cat", "cat"), Map.entry("horse", "horse"), Map.entry("wolf", "wolf"),
            Map.entry("fox", "fox"), Map.entry("bear", "bear"), Map.entry("rabbit", "rabbit"),
            Map.entry("bird", "bird"), Map.entry("unicorn", "unicorn"), Map.entry("griffin", "griffin"),
            Map.entry("phoenix", "phoenix"), Map.entry("dinosaur", "dinosaur"), Map.entry("monster", "monster"));

    private static final Pattern CREATURE_WORDS = Pattern.compile("\\b(?:" + String.join("|", SPECIES_WORDS.keySet())
            + "|animal|bicho|criatura|creature|fera|beast)\\b");

    /** Espécies que andam em quatro patas por natureza (as outras: "its natural stance"). */
    private static final Set<String> FOUR_LEGGED = Set.of("dragon", "dog", "puppy", "cat", "kitten", "horse", "wolf",
            "fox", "bear", "rabbit", "lion", "tiger", "unicorn", "griffin", "dinosaur", "elephant", "turtle", "animal");

    private static final Map<String, String> HUMANOID_SPECIES = Map.of(
            "elf", "elf", "dwarf", "dwarf", "orc", "orc", "fairy", "fairy", "vampire", "vampire",
            "werewolf", "werewolf", "android", "android", "alien", "alien");

    private static final Map<String, String> COLORS = Map.ofEntries(
            Map.entry("very_fair", "very fair"), Map.entry("fair", "fair"), Map.entry("light_olive", "light olive"),
            Map.entry("medium", "medium-toned"), Map.entry("tan", "tan"), Map.entry("brown", "brown"),
            Map.entry("dark", "dark brown"), Map.entry("very_dark", "deep dark brown"), Map.entry("blue", "blue"),
            Map.entry("green", "green"), Map.entry("gray", "gray"), Map.entry("lilac", "lilac"),
            Map.entry("golden", "golden"));

    private static final Map<String, String> TEXTURES = Map.of(
            "scales", "scales", "fur", "fur", "feathers", "feathers", "metallic", "metallic skin",
            "translucent", "translucent skin");

    private static final Map<String, String> EYES = Map.ofEntries(
            Map.entry("dark_brown", "dark brown eyes"), Map.entry("brown", "brown eyes"),
            Map.entry("hazel", "hazel eyes"), Map.entry("green", "green eyes"), Map.entry("blue", "blue eyes"),
            Map.entry("gray", "gray eyes"), Map.entry("black", "black eyes"), Map.entry("violet", "violet eyes"),
            Map.entry("red", "red eyes"), Map.entry("golden", "golden eyes"),
            Map.entry("heterochromia", "heterochromatic eyes, one of each color"));

    private static final Map<String, String> EYE_DETAILS = Map.of(
            "heterochromia", "heterochromatic eyes", "glowing", "glowing eyes", "scar_over_eye",
            "a scar over one eye", "blind_eye", "one clouded blind eye", "long_lashes", "long eyelashes");

    private static final Map<String, String> HAIR_COLORS = Map.ofEntries(
            Map.entry("black", "black"), Map.entry("dark_brown", "dark brown"), Map.entry("brown", "brown"),
            Map.entry("light_brown", "light brown"), Map.entry("dark_blond", "dark blond"),
            Map.entry("blond", "blond"), Map.entry("platinum", "platinum blond"), Map.entry("red", "red"),
            Map.entry("copper", "copper"), Map.entry("gray", "gray"), Map.entry("white", "white"),
            Map.entry("blue", "blue"), Map.entry("pink", "pink"), Map.entry("green", "green"),
            Map.entry("purple", "purple"));

    private static final Map<String, String> HAIR_TEXTURES = Map.of(
            "straight", "straight", "wavy", "wavy", "curly", "curly", "coily", "coily");

    private static final Map<String, String> HAIR_LENGTHS = Map.of(
            "very_short", "very short", "short", "short", "chin", "chin-length", "shoulder", "shoulder-length",
            "long", "long", "very_long", "very long");

    private static final Map<String, String> FACIAL_HAIR = Map.of(
            "stubble", "light stubble", "goatee", "a goatee", "mustache", "a mustache",
            "short_beard", "a short beard", "full_beard", "a full beard", "long_beard", "a long beard");

    private static final Map<String, String> EARS = Map.of(
            "pointed", "pointed ears", "long_pointed", "long pointed ears", "animal", "animal ears");

    private static final Map<String, String> BUILDS = Map.of(
            "thin", "thin build", "slender", "slender build", "average", "average build",
            "athletic", "athletic build", "muscular", "muscular build", "stocky", "stocky build",
            "fat", "heavyset build", "curvy", "curvy build");

    private static final Map<String, String> CREATURE_BUILDS = Map.of(
            "thin", "lean body", "slender", "slender body", "average", "sturdy body", "athletic", "agile body",
            "muscular", "powerful muscular body", "stocky", "stocky body", "fat", "round heavy body");

    private static final Map<String, String> FANTASY = Map.of(
            "wings", "wings", "tail", "a tail", "horns", "horns", "claws", "claws", "fangs", "fangs",
            "glow", "a soft glowing aura");

    private static final Map<String, String> MARKS = Map.of(
            "freckles", "freckles", "moles", "beauty marks", "scars", "scars", "tattoos", "tattoos",
            "vitiligo", "vitiligo patches", "wrinkles", "wrinkles", "birthmark", "a birthmark",
            "piercings", "piercings");

    private static final Map<String, String> PHYSICAL = Map.of(
            "glasses", "glasses", "wheelchair", "uses a wheelchair", "cane", "walks with a cane",
            "prosthesis", "a prosthetic limb", "missing_limb", "a missing limb", "hearing_aid", "a hearing aid",
            "blind", "visually impaired", "dwarfism", "dwarfism");

    private static final Map<String, String> GLASSES = Map.of(
            "round", "round glasses", "square", "square glasses", "sunglasses", "sunglasses",
            "monocle", "a monocle", "goggles", "goggles");

    private static final Map<String, String> CLOTHING = Map.ofEntries(
            Map.entry("casual", "casual modern clothes"), Map.entry("formal", "formal clothes"),
            Map.entry("sporty", "sportswear"), Map.entry("medieval", "medieval clothing"),
            Map.entry("victorian", "Victorian-era clothing"), Map.entry("steampunk", "steampunk clothing"),
            Map.entry("cyberpunk", "cyberpunk clothing"), Map.entry("futuristic", "futuristic clothing"),
            Map.entry("school_uniform", "a school uniform"), Map.entry("military", "a military uniform"),
            Map.entry("traditional", "traditional ethnic clothing"), Map.entry("gothic", "gothic clothing"));

    private static final Map<String, String> ACCESSORIES = Map.of(
            "earrings", "earrings", "necklace", "a necklace", "rings", "rings", "hat", "a hat", "scarf", "a scarf",
            "backpack", "a backpack", "watch", "a wristwatch", "weapon", "a weapon", "staff", "a staff");

    private CharacterLook() {
    }

    /** Bebê e criança pequena têm corpo de bebê; criatura tem o corpo do bicho; o resto é gente. */
    static Kind kind(Map<String, String> traits) {
        if (creatureNoun(traits) != null) {
            return Kind.CREATURE;
        }
        String band = band(traits);
        return "baby".equals(band) || "toddler".equals(band) ? Kind.BABY : Kind.HUMAN;
    }

    /** A faixa de idade (idade escrita antes da aparente), ou null. */
    static String band(Map<String, String> traits) {
        return CharacterAge.of(traits.get(CharacterAge.AGE), traits.get(CharacterAge.APPARENT_AGE)).band();
    }

    static boolean minor(Map<String, String> traits) {
        String band = band(traits);
        return band == null || CharacterAge.MINOR_BANDS.contains(band);
    }

    /** "Ben, a 6-month-old baby boy (fair skin, blue eyes, …)". */
    static String describe(IllustrationPrompt.Person person) {
        String traits = traits(person.traits());
        String subject = subject(person.traits());
        // Sem idade, gênero nem espécie na ficha, "a person" não acrescenta nada
        return person.name() + ("a person".equals(subject) ? "" : ", " + subject)
                + (traits.isEmpty() ? "" : " (" + traits + ")");
    }

    /** Quem é, com artigo: "a 6-month-old baby boy", "an elderly dwarf woman", "a baby dragon". */
    static String subject(Map<String, String> traits) {
        String creature = creatureNoun(traits);
        CharacterAge age = CharacterAge.of(traits.get(CharacterAge.AGE), traits.get(CharacterAge.APPARENT_AGE));
        String text;
        if (creature != null) {
            text = join(creatureAge(age.band()), creature) + ", " + anatomy(creature, traits);
        } else {
            String species = species(traits);
            text = join(agePrefix(age), species, noun(age.band(), code(traits, "gender")));
            if ("baby".equals(age.band())) {
                text += ", a real infant with baby proportions: big head, chubby cheeks, tiny soft body";
            } else if ("toddler".equals(age.band())) {
                text += ", a real toddler with small-child proportions";
            }
        }
        return article(text) + " " + text;
    }

    /** Os traços que distinguem, na ordem de importância, até o teto (o que não cabe fica de fora, não corta). */
    static String traits(Map<String, String> traits) {
        Kind kind = kind(traits);
        List<String> pieces = kind == Kind.CREATURE ? creatureTraits(traits) : personTraits(traits, kind);
        StringBuilder out = new StringBuilder();
        for (String piece : pieces) {
            if (piece == null || piece.isBlank()) {
                continue;
            }
            if (out.length() + piece.length() + 2 > MAX_TRAITS_CHARS) {
                continue;
            }
            out.append(out.isEmpty() ? "" : ", ").append(piece);
        }
        return out.toString();
    }

    private static List<String> personTraits(Map<String, String> t, Kind kind) {
        String band = band(t);
        boolean minor = minor(t);
        boolean grownUp = !minor && !"ageless".equals(band);
        List<String> out = new ArrayList<>();
        out.add(free(t.get("heritage"), " heritage"));
        String skin = phrase(COLORS, t.get("skinTone"));
        out.add(skin == null ? null : skin + " skin");
        out.add(phrase(TEXTURES, t.get("skinTexture")));
        out.add(phrase(EYES, t.get("eyeColor")));
        out.add(phrase(EYE_DETAILS, t.get("eyeDetail")));
        out.add(hair(t, kind));
        if (grownUp) {
            out.add(phrase(FACIAL_HAIR, t.get("facialHair")));
        }
        out.add(phrase(EARS, t.get("ears")));
        if (kind == Kind.HUMAN && !"child".equals(band)) {
            String build = t.get("build");
            if (!(minor && ("curvy".equals(build) || "fat".equals(build) || "muscular".equals(build)))) {
                out.add(phrase(BUILDS, build));
            }
        }
        out.add(list(FANTASY, t.get("fantasy")));
        out.add(list(MARKS, t.get("marks")));
        out.add(free(t.get("marksDetail"), ""));
        out.add(list(PHYSICAL, t.get("physical")));
        out.add(phrase(GLASSES, t.get("glasses")));
        out.add(clothes(t, kind, band));
        out.add(list(ACCESSORIES, t.get("accessories")));
        out.add(free(t.get("signatureItem"), ""));
        return out;
    }

    private static List<String> creatureTraits(Map<String, String> t) {
        String noun = creatureNoun(t);
        List<String> out = new ArrayList<>();
        String color = phrase(COLORS, t.get("skinTone"));
        String texture = phrase(TEXTURES, t.get("skinTexture"));
        if (texture == null) {
            texture = "dragon".equals(noun) || "snake".equals(noun) ? "scales"
                    : "bird".equals(noun) || "phoenix".equals(noun) || "owl".equals(noun) ? "feathers" : null;
        }
        if (color != null || texture != null) {
            out.add(join(color, texture == null ? "body" : texture));
        }
        out.add(free(t.get("colors"), " coloring"));
        out.add(phrase(EYES, t.get("eyeColor")));
        out.add(phrase(EYE_DETAILS, t.get("eyeDetail")));
        out.add(list(FANTASY, t.get("fantasy")));
        out.add(phrase(CREATURE_BUILDS, t.get("build")));
        String band = band(t);
        String height = t.get("height");
        if (height != null && !height.isBlank() && !"baby".equals(band) && !"toddler".equals(band)) {
            out.add("about " + height.strip().replace(',', '.') + " m tall");
        }
        out.add(list(MARKS, t.get("marks")));
        out.add(free(t.get("marksDetail"), ""));
        out.add(list(ACCESSORIES, t.get("accessories")));
        out.add(free(t.get("signatureItem"), ""));
        return out;
    }

    /** Dragão, animal ou criatura (pelo código ou pela espécie escrita); null = gente (ou humanoide). */
    static String creatureNoun(Map<String, String> traits) {
        String species = traits.get("species");
        if (species == null || species.isBlank()) {
            return null;
        }
        String code = species.strip();
        if (CREATURE_CODES.contains(code)) {
            return "creature".equals(code) ? "fantasy creature" : code;
        }
        if (HUMANOID_SPECIES.containsKey(code) || "human".equals(code)) {
            return null;
        }
        String folded = fold(code);
        if (!CREATURE_WORDS.matcher(folded).find()) {
            return null;
        }
        for (String word : folded.split("[^a-z]+")) {
            String english = SPECIES_WORDS.get(word);
            if (english != null) {
                return english;
            }
        }
        return clip(code, 40);
    }

    /** A anatomia do bicho, dita no positivo: é o que impede o gerador de fazer uma pessoa fantasiada. */
    private static String anatomy(String noun, Map<String, String> traits) {
        boolean wings = has(traits.get("fantasy"), "wings");
        if ("dragon".equals(noun)) {
            return "a true dragon, not humanoid: reptilian body on four legs, long neck, horned reptilian head with a "
                    + "snout, long tail" + (wings ? ", large membranous wings" : "");
        }
        if ("fantasy creature".equals(noun)) {
            return "a non-humanoid creature with its own natural anatomy, not a person in a costume";
        }
        return "a real " + noun + " with natural animal anatomy"
                + (FOUR_LEGGED.contains(noun) ? " on four legs" : "") + ", not anthropomorphic, no human clothes";
    }

    private static String creatureAge(String band) {
        if (band == null) {
            return null;
        }
        return switch (band) {
            case "baby", "toddler" -> "baby";
            case "child", "teen" -> "young";
            case "elderly" -> "old";
            default -> null;
        };
    }

    /** "6-month-old", "newborn", "32-year-old", ou a faixa ("young", "middle-aged"…). */
    private static String agePrefix(CharacterAge age) {
        Integer months = age.months();
        if (months != null) {
            if (months == 0) {
                return "newborn";
            }
            return months < 24 ? months + "-month-old" : (months / 12) + "-year-old";
        }
        if (age.band() == null) {
            return null;
        }
        return switch (age.band()) {
            case "child" -> "young";
            case "young_adult" -> "young adult";
            case "adult" -> "adult";
            case "middle_aged" -> "middle-aged";
            case "elderly" -> "elderly";
            case "ageless" -> "ageless";
            default -> null;
        };
    }

    private static String noun(String band, String gender) {
        boolean male = "masculine".equals(gender);
        boolean female = "feminine".equals(gender);
        String b = band == null ? "" : band;
        return switch (b) {
            case "baby" -> male ? "baby boy" : female ? "baby girl" : "baby";
            case "toddler" -> male ? "toddler boy" : female ? "toddler girl" : "toddler";
            case "child" -> male ? "boy" : female ? "girl" : "child";
            case "teen" -> male ? "teenage boy" : female ? "teenage girl" : "teenager";
            default -> male ? "man" : female ? "woman" : "androgynous".equals(gender) ? "androgynous person" : "person";
        };
    }

    private static String species(Map<String, String> traits) {
        String species = traits.get("species");
        if (species == null || species.isBlank() || "human".equals(species.strip())) {
            return null;
        }
        String code = species.strip();
        return HUMANOID_SPECIES.getOrDefault(code, clip(code, 40));
    }

    private static String hair(Map<String, String> t, Kind kind) {
        String length = t.get("hairLength");
        if ("bald".equals(length)) {
            return kind == Kind.BABY ? "almost no hair" : "bald";
        }
        if ("shaved".equals(length)) {
            return "shaved head";
        }
        String color = phrase(HAIR_COLORS, t.get("hairColor"));
        String style = free(t.get("hairStyle"), "");
        if (kind == Kind.BABY) {
            return color == null ? null : "soft wispy " + color + " baby hair";
        }
        String hair = join(phrase(HAIR_LENGTHS, length), phrase(HAIR_TEXTURES, t.get("hairTexture")), color);
        if (hair.isEmpty() && style == null) {
            return null;
        }
        return (hair.isEmpty() ? "" : hair + " hair") + (style == null ? "" : (hair.isEmpty() ? "" : ", ") + style);
    }

    /** A roupa da ficha; bebê e criança sem roupa na ficha ganham uma roupa comum da idade (sempre vestidos). */
    private static String clothes(Map<String, String> t, Kind kind, String band) {
        String outfit = free(t.get("outfit"), "");
        String style = phrase(CLOTHING, t.get("clothingStyle"));
        String colors = free(t.get("colors"), "");
        String what = outfit != null ? outfit : style;
        if (what == null) {
            if (kind == Kind.BABY) {
                what = "a soft cotton baby onesie";
            } else if ("child".equals(band) || "teen".equals(band)) {
                what = "simple everyday clothes";
            } else {
                return null;
            }
        }
        return "wearing " + what + (colors == null ? "" : ", colors " + colors);
    }

    private static String phrase(Map<String, String> options, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String code = value.strip();
        String english = options.get(code);
        if (english != null) {
            return english;
        }
        // Texto livre do autor ("verde-água") ou "none": o primeiro vai como escrito; "none" some
        return "none".equals(code) ? null : clip(code, MAX_FREE_TEXT);
    }

    private static String list(Map<String, String> options, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (String code : value.split(",")) {
            String piece = phrase(options, code);
            if (piece != null && !out.contains(piece)) {
                out.add(piece);
            }
        }
        return out.isEmpty() ? null : String.join(", ", out);
    }

    private static boolean has(String list, String code) {
        return list != null && Arrays.stream(list.split(",")).anyMatch(v -> code.equals(v.strip()));
    }

    private static String free(String value, String suffix) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return clip(value.strip().replaceAll("\\s+", " "), MAX_FREE_TEXT) + suffix;
    }

    static String code(Map<String, String> traits, String key) {
        String value = traits.get(key);
        return value == null ? "" : value.strip();
    }

    private static String join(String... words) {
        List<String> out = new ArrayList<>();
        for (String word : words) {
            if (word != null && !word.isBlank()) {
                out.add(word.strip());
            }
        }
        return String.join(" ", out);
    }

    private static String article(String text) {
        // "an 8-year-old", "an 11-month-old", "an 18-year-old"
        boolean vowelSound = !text.isEmpty() && ("aeiou".indexOf(Character.toLowerCase(text.charAt(0))) >= 0
                || text.matches("(?:8|11|18|8\\d)-.*"));
        return vowelSound ? "an" : "a";
    }

    private static String clip(String text, int max) {
        if (text.length() <= max) {
            return text;
        }
        int cut = text.lastIndexOf(' ', max);
        return text.substring(0, cut > max / 3 ? cut : max) + "…";
    }

    private static String fold(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
