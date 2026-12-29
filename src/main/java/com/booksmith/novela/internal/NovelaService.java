package com.booksmith.novela.internal;

import com.booksmith.assist.api.CharacterSheets;
import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import com.booksmith.universe.api.Universes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * O elenco da novela: o estilo visual e, para cada personagem do universo do livro, a ficha (o que falta preencher
 * para o vídeo sair igual em todas as cenas) e a folha de referência que o autor aprova.
 */
@Slf4j
@Service
public class NovelaService {

    /**
     * O mínimo da ficha para a aparência não variar entre as cenas: campo da aparência → nome na tela. Barba só conta
     * para quem tem expressão masculina.
     */
    static final Map<String, String> REQUIRED = requiredFields();

    private final JdbcClient jdbc;
    private final Manuscripts manuscripts;
    private final Universes universes;
    private final CharacterSheets sheets;
    private final Clock clock;
    private final NovelaProperties properties;
    /** O que o plano libera (null nos testes de unidade: tudo, com folha). */
    private NovelaTiers tiers;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTiers(NovelaTiers tiers) {
        this.tiers = tiers;
    }

    /** O plano da conta tem imagens de referência (sem: o elenco vai só pela descrição em texto). */
    boolean images(UUID ownerId) {
        return tiers == null || tiers.of(ownerId).images();
    }

    NovelaService(JdbcClient jdbc, Manuscripts manuscripts, Universes universes, CharacterSheets sheets, Clock clock,
                  NovelaProperties properties) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.manuscripts = manuscripts;
        this.universes = universes;
        this.sheets = sheets;
        this.clock = clock;
    }

    /**
     * {@code style}: null até o autor escolher. {@code kids}: novela infantil (roteiro para crianças, imagens e vídeo
     * no rigor máximo, sem nenhuma sensualidade nem violência, com qualquer elenco).
     */
    /**
     * {@code narratorVoice}: a voz fixa do narrador em off (null = a padrão, calma); {@code filmFinish}: o filme
     * montado leva o acabamento de cinema (cor igualada, tratamento de cor, granulação e volume igualado).
     */
    public record Novela(UUID bookId, String title, String style, List<CastMember> cast, boolean kids,
                         String narratorVoice, boolean filmFinish) {

        public Novela(UUID bookId, String title, String style, List<CastMember> cast, boolean kids) {
            this(bookId, title, style, cast, kids, null, true);
        }

        public Novela(UUID bookId, String title, String style, List<CastMember> cast) {
            this(bookId, title, style, cast, false);
        }
    }

    /**
     * @param missing    o que ajudaria a ficha (nomes da tela), só dica: a folha e os rostos saem sem
     * @param sheetUrl   a folha de referência atual, ou null
     * @param approved   o autor aprovou a folha: é ela que o vídeo vai usar
     * @param exampleUrl a imagem de exemplo do autor (vai como referência na folha), ou null
     * @param faces      as opções de rosto da última leva (a escolhida é a que está em {@code exampleImageId})
     * @param voice      a voz fixa do personagem, a mesma em todas as cenas (ex.: "grave, calma, de homem de 50
     *                   anos"), ou null
     */
    public record CastMember(UUID characterId, String name, List<String> missing, UUID sheetImageId, String sheetUrl,
                             boolean approved, UUID exampleImageId, String exampleUrl, List<Face> faces,
                             String voice) {

        public CastMember(UUID characterId, String name, List<String> missing, UUID sheetImageId, String sheetUrl,
                          boolean approved, UUID exampleImageId, String exampleUrl, List<Face> faces) {
            this(characterId, name, missing, sheetImageId, sheetUrl, approved, exampleImageId, exampleUrl, faces, null);
        }

        public CastMember(UUID characterId, String name, List<String> missing, UUID sheetImageId, String sheetUrl,
                          boolean approved, UUID exampleImageId, String exampleUrl) {
            this(characterId, name, missing, sheetImageId, sheetUrl, approved, exampleImageId, exampleUrl, List.of());
        }
    }

    /** Uma opção de rosto do personagem (galeria do universo). */
    public record Face(UUID imageId, String url) {
    }

    @SuppressWarnings("unchecked")
    @Transactional(readOnly = true)
    public Novela get(UUID ownerId, UUID bookId) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        Optional<UUID> novelaId = novelaId(bookId);
        String style = novelaId.map(id -> jdbc.sql("select style from novela.novelas where id = :id").param("id", id)
                .query(String.class).single()).orElse(null);
        boolean kids = novelaId.map(this::kids).orElse(false);
        boolean images = images(ownerId);
        Map<UUID, Object[]> stored = new HashMap<>();
        novelaId.ifPresent(id -> jdbc.sql("""
                        select character_id, sheet_image_id, approved_at, example_image_id, face_image_ids, voice
                          from novela.cast_members where novela_id = :id
                        """)
                .param("id", id)
                .query(rs -> {
                    stored.put(rs.getObject("character_id", UUID.class),
                            new Object[]{rs.getObject("sheet_image_id", UUID.class), rs.getTimestamp("approved_at"),
                                    rs.getObject("example_image_id", UUID.class),
                                    uuids(rs.getArray("face_image_ids")), rs.getString("voice")});
                }));
        List<CastMember> cast = new ArrayList<>();
        for (Universes.KnownEntity character : universes.entities(book.universeId())) {
            if (!"character".equals(character.kind())) {
                continue;
            }
            Object[] row = stored.get(character.id());
            UUID sheet = row == null ? null : (UUID) row[0];
            String url = sheet == null ? null : universes.imageUrl(book.universeId(), sheet).orElse(null);
            UUID example = row == null ? null : (UUID) row[2];
            String exampleUrl = example == null ? null : universes.imageUrl(book.universeId(), example).orElse(null);
            List<Face> faces = new ArrayList<>();
            for (UUID face : row == null ? List.<UUID>of() : (List<UUID>) row[3]) {
                universes.imageUrl(book.universeId(), face).ifPresent(u -> faces.add(new Face(face, u)));
            }
            cast.add(new CastMember(character.id(), character.name(), missing(character), url == null ? null : sheet,
                    url, row != null && row[1] != null && (url != null || !images), exampleUrl == null ? null : example, exampleUrl, faces,
                    row == null ? null : (String) row[4]));
        }
        String narratorVoice = novelaId.flatMap(id -> jdbc.sql("select narrator_voice from novela.novelas where id = :id")
                .param("id", id).query(String.class).optional()).orElse(null);
        boolean finish = novelaId.map(id -> Boolean.TRUE.equals(jdbc.sql(
                "select film_finish from novela.novelas where id = :id").param("id", id).query(Boolean.class).single()))
                .orElse(true);
        return new Novela(bookId, book.title(), style, cast, kids, narratorVoice, finish);
    }

    /**
     * A voz fixa de um personagem (a mesma em todas as cenas); vazia = sem voz fixa (cada fala usa a da cena). Passa
     * pelo mesmo filtro de palavras do "o que mudar" (vai no pedido ao gerador de vídeo).
     */
    @Transactional
    public Novela setVoice(UUID ownerId, UUID bookId, UUID characterId, String voice) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        Universes.KnownEntity character = character(book, characterId);
        UUID novela = novelaId(bookId).orElseThrow(() -> ApiException.unprocessable("novela_style_required",
                "Escolha primeiro o estilo da novela."));
        String text = voiceText(voice);
        if (text != null) {
            sheets.requireAllowedChange(text, kids(novela) || !SceneVideos.adult(character));
        }
        jdbc.sql("""
                        insert into novela.cast_members (novela_id, character_id, voice, updated_at)
                        values (:novela, :character, :voice, :now)
                        on conflict (novela_id, character_id) do update
                           set voice = excluded.voice, updated_at = excluded.updated_at
                        """)
                .param("novela", novela).param("character", characterId).param("voice", text)
                .param("now", Timestamp.from(Instant.now(clock))).update();
        return get(ownerId, bookId);
    }

    /**
     * A voz do narrador (vazia = a padrão) e o acabamento de cinema do filme (null = mantém).
     */
    @Transactional
    public Novela setDirection(UUID ownerId, UUID bookId, String narratorVoice, Boolean filmFinish) {
        book(ownerId, bookId);
        UUID novela = novelaId(bookId).orElseThrow(() -> ApiException.unprocessable("novela_style_required",
                "Escolha primeiro o estilo da novela."));
        String text = voiceText(narratorVoice);
        if (text != null) {
            sheets.requireAllowedChange(text, true);
        }
        jdbc.sql("""
                        update novela.novelas set narrator_voice = :voice,
                               film_finish = coalesce(:finish, film_finish), updated_at = :now
                         where id = :id
                        """)
                .param("voice", text).param("finish", filmFinish).param("now", Timestamp.from(Instant.now(clock)))
                .param("id", novela).update();
        return get(ownerId, bookId);
    }

    /** A voz digitada: sem espaços nas pontas, vazia = null, até 80 caracteres. */
    static String voiceText(String voice) {
        String text = voice == null ? "" : voice.strip().replaceAll("\\s+", " ");
        if (text.length() > NovelaStudio.MAX_VOICE) {
            throw ApiException.unprocessable("novela_voice_invalid", "Descreva a voz em até 80 caracteres.");
        }
        return text.isEmpty() ? null : text;
    }

    @Transactional
    public Novela setStyle(UUID ownerId, UUID bookId, String style) {
        return setStyle(ownerId, bookId, style, null);
    }

    /** @param kids novela infantil; null = mantém como está (nova: não infantil) */
    @Transactional
    public Novela setStyle(UUID ownerId, UUID bookId, String style, Boolean kids) {
        book(ownerId, bookId);
        if (style == null || !CharacterSheets.STYLES.contains(style)) {
            throw ApiException.unprocessable("novela_invalid_style", "Escolha o estilo da novela.");
        }
        Timestamp now = Timestamp.from(Instant.now(clock));
        jdbc.sql("""
                        insert into novela.novelas (id, book_id, owner_id, style, kids, created_at, updated_at)
                        values (:id, :book, :owner, :style, coalesce(:kids, false), :now, :now)
                        on conflict (book_id) do update set style = excluded.style,
                               kids = coalesce(:kids, novela.novelas.kids), updated_at = excluded.updated_at
                        """)
                .param("id", UUID.randomUUID()).param("book", bookId).param("owner", ownerId).param("style", style)
                .param("kids", kids).param("now", now).update();
        return get(ownerId, bookId);
    }

    /**
     * Gera a folha de referência no estilo da novela (conta na cota de ilustrações) e a deixa esperando a aprovação.
     * A ficha precisa estar completa: sem ela, o personagem muda de cara a cada cena. Sem transação: a geração leva
     * segundos e não deve prender uma conexão do banco; a gravação no fim é um comando só.
     *
     * @param change o que mudar na folha atual (ela vai como referência e o resto fica igual); vazio = do zero
     */
    public CastMember generateSheet(UUID ownerId, UUID bookId, UUID characterId, String change) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        UUID novela = requireNovela(bookId);
        Universes.KnownEntity character = completeCharacter(book, characterId);
        String style = jdbc.sql("select style from novela.novelas where id = :id").param("id", novela)
                .query(String.class).single();
        UUID current = change == null || change.isBlank() ? null : jdbc.sql("""
                        select sheet_image_id from novela.cast_members
                         where novela_id = :novela and character_id = :character
                        """)
                .param("novela", novela).param("character", characterId).query(UUID.class).optional().orElse(null);
        UUID example = example(novela, characterId);
        String exampleUrl = example == null ? null : universes.imageUrl(book.universeId(), example).orElse(null);
        if (exampleUrl == null) {
            example = null;
        }
        CharacterSheets.Sheet sheet = sheets.generate(ownerId, book.universeId(), characterId, style, current, change,
                example, kids(novela));
        jdbc.sql("""
                        insert into novela.cast_members (novela_id, character_id, sheet_image_id, approved_at, updated_at)
                        values (:novela, :character, :sheet, null, :now)
                        on conflict (novela_id, character_id) do update
                           set sheet_image_id = excluded.sheet_image_id, approved_at = null, updated_at = excluded.updated_at
                        """)
                .param("novela", novela).param("character", characterId).param("sheet", sheet.imageId())
                .param("now", Timestamp.from(Instant.now(clock))).update();
        log.info("Folha de referência gerada para a novela {} (personagem {})", novela, characterId);
        return new CastMember(characterId, character.name(), List.of(), sheet.imageId(), sheet.url(), false, example,
                exampleUrl);
    }

    /** Novela infantil: tudo no rigor máximo. */
    boolean kids(UUID novela) {
        return Boolean.TRUE.equals(jdbc.sql("select kids from novela.novelas where id = :id").param("id", novela)
                .query(Boolean.class).single());
    }

    /** A novela do livro; sem estilo escolhido ainda, não existe. */
    private UUID requireNovela(UUID bookId) {
        return novelaId(bookId).orElseThrow(() -> ApiException.unprocessable("novela_style_required",
                "Escolha primeiro o estilo da novela."));
    }

    /**
     * O personagem do livro. A ficha não precisa estar completa (06/12/2026): o que faltar, a IA inventa; a lista do
     * que falta ({@link #missing}) é só dica na tela.
     */
    private Universes.KnownEntity completeCharacter(Manuscripts.BookBrief book, UUID characterId) {
        return character(book, characterId);
    }

    /**
     * Confere o pedido da folha ou dos rostos antes de pôr na fila: estilo, personagem, ficha completa e o que mudar.
     * Os mesmos erros de quando gera, na hora.
     */
    public void checkCast(UUID ownerId, UUID bookId, UUID characterId, String change) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        UUID novela = requireNovela(bookId);
        Universes.KnownEntity character = completeCharacter(book, characterId);
        if (change != null && !change.isBlank()) {
            sheets.requireAllowedChange(change, kids(novela) || !SceneVideos.adult(character));
        }
    }

    /**
     * Gera as opções de rosto do personagem (cada uma conta como 1 ilustração) e guarda a leva no lugar da anterior.
     * A ficha precisa estar completa, como na folha: é dela que saem a idade, a pele, o cabelo e os olhos. Sem
     * transação, pelo mesmo motivo da folha.
     */
    public Novela generateFaces(UUID ownerId, UUID bookId, UUID characterId) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        UUID novela = requireNovela(bookId);
        completeCharacter(book, characterId);
        String style = jdbc.sql("select style from novela.novelas where id = :id").param("id", novela)
                .query(String.class).single();
        List<CharacterSheets.Sheet> faces = sheets.faces(ownerId, book.universeId(), characterId, style, kids(novela));
        UUID[] ids = faces.stream().map(CharacterSheets.Sheet::imageId).toArray(UUID[]::new);
        jdbc.sql("""
                        insert into novela.cast_members (novela_id, character_id, face_image_ids, updated_at)
                        values (:novela, :character, :faces, :now)
                        on conflict (novela_id, character_id) do update
                           set face_image_ids = excluded.face_image_ids, updated_at = excluded.updated_at
                        """)
                .param("novela", novela).param("character", characterId).param("faces", ids)
                .param("now", Timestamp.from(Instant.now(clock))).update();
        log.info("{} opções de rosto geradas na novela {} (personagem {})", ids.length, novela, characterId);
        return get(ownerId, bookId);
    }

    /**
     * O autor escolhe um dos rostos: ele vira a imagem de exemplo e guia a próxima folha. A folha atual não muda.
     *
     * @throws ApiException 422 {@code novela_face_not_found} se o rosto não é uma das opções do personagem
     */
    @Transactional
    public Novela pickFace(UUID ownerId, UUID bookId, UUID characterId, UUID imageId) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        character(book, characterId);
        UUID novela = novelaId(bookId).orElseThrow(() -> ApiException.unprocessable("novela_style_required",
                "Escolha primeiro o estilo da novela."));
        int changed = imageId == null ? 0 : jdbc.sql("""
                        update novela.cast_members set example_image_id = :face, updated_at = :now
                         where novela_id = :novela and character_id = :character and :face = any(face_image_ids)
                        """)
                .param("face", imageId).param("now", Timestamp.from(Instant.now(clock)))
                .param("novela", novela).param("character", characterId).update();
        if (changed == 0) {
            throw ApiException.unprocessable("novela_face_not_found", "Esse rosto não é uma das opções do personagem.");
        }
        return get(ownerId, bookId);
    }

    private static List<UUID> uuids(java.sql.Array array) throws java.sql.SQLException {
        if (array == null) {
            return List.of();
        }
        List<UUID> ids = new ArrayList<>();
        for (Object id : (Object[]) array.getArray()) {
            ids.add(id instanceof UUID uuid ? uuid : UUID.fromString(id.toString()));
        }
        return ids;
    }

    /**
     * A imagem de exemplo do personagem: o autor envia uma imagem (vai para a galeria do universo, pelas mesmas
     * conferências e moderação de qualquer envio) e ela entra como referência nas próximas folhas. A folha atual não
     * muda: o exemplo vale quando o autor gerar de novo.
     *
     * @param dataUrl PNG, JPEG ou WebP em base64
     */
    @Transactional
    public Novela setExample(UUID ownerId, UUID bookId, UUID characterId, String dataUrl) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        Universes.KnownEntity character = character(book, characterId);
        UUID novela = novelaId(bookId).orElseThrow(() -> ApiException.unprocessable("novela_style_required",
                "Escolha primeiro o estilo da novela."));
        if (dataUrl == null || dataUrl.isBlank()) {
            throw ApiException.unprocessable("novela_example_missing", "Escolha a imagem de exemplo.");
        }
        Universes.GeneratedImage image = universes.addAuthorImage(ownerId, book.universeId(), dataUrl,
                "Exemplo de " + character.name(), List.of(characterId));
        jdbc.sql("""
                        insert into novela.cast_members (novela_id, character_id, example_image_id, updated_at)
                        values (:novela, :character, :example, :now)
                        on conflict (novela_id, character_id) do update
                           set example_image_id = excluded.example_image_id, updated_at = excluded.updated_at
                        """)
                .param("novela", novela).param("character", characterId).param("example", image.id())
                .param("now", Timestamp.from(Instant.now(clock))).update();
        log.info("Imagem de exemplo definida na novela {} (personagem {})", novela, characterId);
        return get(ownerId, bookId);
    }

    /** Tira a imagem de exemplo (ela continua na galeria do universo). */
    @Transactional
    public Novela removeExample(UUID ownerId, UUID bookId, UUID characterId) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        character(book, characterId);
        novelaId(bookId).ifPresent(novela -> jdbc.sql("""
                        update novela.cast_members set example_image_id = null, updated_at = :now
                         where novela_id = :novela and character_id = :character
                        """)
                .param("now", Timestamp.from(Instant.now(clock)))
                .param("novela", novela).param("character", characterId).update());
        return get(ownerId, bookId);
    }

    private UUID example(UUID novela, UUID characterId) {
        return jdbc.sql("""
                        select example_image_id from novela.cast_members
                         where novela_id = :novela and character_id = :character
                        """)
                .param("novela", novela).param("character", characterId).query(UUID.class).optional().orElse(null);
    }

    /**
     * O autor aprova (ou desaprova) a folha atual. No plano sem imagens (Grátis), aprova o personagem pela ficha: o
     * vídeo leva a descrição em texto.
     */
    @Transactional
    public Novela approve(UUID ownerId, UUID bookId, UUID characterId, boolean approved) {
        Manuscripts.BookBrief book = book(ownerId, bookId);
        character(book, characterId);
        UUID novela = novelaId(bookId).orElseThrow(() -> ApiException.unprocessable("novela_style_required",
                "Escolha primeiro o estilo da novela."));
        if (!images(ownerId)) {
            // Sem imagens (Grátis): aprova o personagem como está na ficha; o vídeo leva a descrição em texto
            Timestamp now = Timestamp.from(Instant.now(clock));
            jdbc.sql("""
                            insert into novela.cast_members (novela_id, character_id, approved_at, updated_at)
                            values (:novela, :character, :at, :now)
                            on conflict (novela_id, character_id) do update
                               set approved_at = excluded.approved_at, updated_at = excluded.updated_at
                            """)
                    .param("novela", novela).param("character", characterId).param("at", approved ? now : null)
                    .param("now", now).update();
            return get(ownerId, bookId);
        }
        int changed = jdbc.sql("""
                        update novela.cast_members set approved_at = :at, updated_at = :now
                         where novela_id = :novela and character_id = :character and sheet_image_id is not null
                        """)
                .param("at", approved ? Timestamp.from(Instant.now(clock)) : null)
                .param("now", Timestamp.from(Instant.now(clock)))
                .param("novela", novela).param("character", characterId).update();
        if (changed == 0) {
            throw ApiException.unprocessable("novela_sheet_missing", "Gere a folha de referência antes de aprovar.");
        }
        return get(ownerId, bookId);
    }

    /** O que ajudaria o personagem a sair igual em todas as cenas; só dica (não bloqueia nada). */
    static List<String> missing(Universes.KnownEntity character) {
        List<String> missing = new ArrayList<>();
        Map<String, Universes.Trait> appearance = character.appearance();
        for (Map.Entry<String, String> field : REQUIRED.entrySet()) {
            if ("facialHair".equals(field.getKey()) && !isMasculine(appearance)) {
                continue;
            }
            Universes.Trait trait = appearance.get(field.getKey());
            if (trait == null || trait.value() == null || trait.value().isBlank()) {
                missing.add(field.getValue());
            }
        }
        boolean outfit = (appearance.get("clothingStyle") != null) || (appearance.get("outfit") != null);
        if (!outfit) {
            missing.add("Roupa (estilo ou roupa típica)");
        }
        return missing;
    }

    private static boolean isMasculine(Map<String, Universes.Trait> appearance) {
        Universes.Trait gender = appearance.get("gender");
        return gender != null && "masculine".equals(gender.value());
    }

    /** A novela está aberta para esta conta (enquanto o {@code only-users} estiver preenchido, só para elas). */
    public boolean available(UUID userId) {
        return properties.allowed(userId);
    }

    /** @throws ApiException 404 se a novela não está aberta para esta conta */
    public void requireAvailable(UUID userId) {
        if (!available(userId)) {
            throw ApiException.notFound("novela_not_available", "A novela em vídeo ainda não está aberta para a sua conta.");
        }
    }

    private Manuscripts.BookBrief book(UUID ownerId, UUID bookId) {
        if (!available(ownerId)) {
            throw ApiException.notFound("novela_not_available", "A novela em vídeo ainda não está aberta para a sua conta.");
        }
        Manuscripts.BookBrief book = manuscripts.bookBrief(ownerId, bookId)
                .orElseThrow(() -> ApiException.notFound("book_not_found", "Livro não encontrado."));
        if (book.fanfic()) {
            throw ApiException.unprocessable("novela_fanfic_not_allowed",
                    "Fanfic não vira novela em vídeo: os personagens e o mundo são de outros autores.");
        }
        if (book.universeId() == null) {
            throw ApiException.unprocessable("novela_no_universe", "O livro precisa de um universo com os personagens.");
        }
        return book;
    }

    private Universes.KnownEntity character(Manuscripts.BookBrief book, UUID characterId) {
        return universes.entities(book.universeId()).stream()
                .filter(e -> "character".equals(e.kind()) && e.id().equals(characterId))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("novela_character_not_found",
                        "Personagem não encontrado no universo do livro."));
    }

    private Optional<UUID> novelaId(UUID bookId) {
        return jdbc.sql("select id from novela.novelas where book_id = :book").param("book", bookId)
                .query(UUID.class).optional();
    }

    private static Map<String, String> requiredFields() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("species", "Espécie");
        fields.put("apparentAge", "Idade aparente");
        fields.put("gender", "Gênero / expressão");
        fields.put("skinTone", "Tom de pele");
        fields.put("eyeColor", "Cor dos olhos");
        fields.put("hairColor", "Cor do cabelo");
        fields.put("hairLength", "Comprimento do cabelo");
        fields.put("facialHair", "Barba e bigode");
        fields.put("height", "Altura");
        fields.put("build", "Porte físico");
        return fields;
    }
}
