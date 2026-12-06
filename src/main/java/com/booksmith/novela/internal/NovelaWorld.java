package com.booksmith.novela.internal;

import com.booksmith.assist.api.NovelaScripts;
import com.booksmith.assist.api.Storyboards;
import com.booksmith.common.error.ApiException;
import com.booksmith.novela.internal.NovelaModel.Scene;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * O mundo da novela: os cenários ({@code location}) e os objetos ({@code prop}) que se repetem nas cenas. Cada um tem
 * uma folha de referência que o autor aprova, como a do elenco; a cena marca quais aparecem, e o quadro e o vídeo
 * levam as folhas aprovadas como referência. É o que deixa o mesmo lugar e o mesmo objeto iguais em todos os
 * episódios.
 */
@Slf4j
@Service
public class NovelaWorld {

    public static final String LOCATION = "location";
    public static final String PROP = "prop";
    static final Set<String> KINDS = Set.of(LOCATION, PROP);
    static final int MAX_ITEMS = 40;
    static final int MAX_NAME = 40;
    static final int MAX_DESCRIPTION = 400;
    /** Por cena: um lugar e até dois objetos (com as pessoas, cabem no limite de referências do gerador). */
    static final int MAX_LOCATIONS_PER_SCENE = 1;
    static final int MAX_PROPS_PER_SCENE = 2;

    private final JdbcClient jdbc;
    private final NovelaService novelas;
    private final NovelaReads reads;
    private final Storyboards storyboards;
    private final NovelaScripts scripts;
    private final Universes universes;
    private final Clock clock;

    NovelaWorld(JdbcClient jdbc, NovelaService novelas, NovelaReads reads, Storyboards storyboards,
                NovelaScripts scripts, Universes universes, Clock clock) {
        this.jdbc = jdbc;
        this.novelas = novelas;
        this.reads = reads;
        this.storyboards = storyboards;
        this.scripts = scripts;
        this.universes = universes;
        this.clock = clock;
    }

    /**
     * @param sheetUrl   a folha atual, ou null
     * @param approved   aprovada: é ela que o quadro e o vídeo usam
     * @param exampleUrl a imagem de exemplo do autor, ou null
     * @param scenes     em quantas cenas aparece
     */
    public record Item(UUID id, String kind, String name, String description, UUID sheetImageId, String sheetUrl,
                       boolean approved, UUID exampleImageId, String exampleUrl, int scenes) {
    }

    @Transactional(readOnly = true)
    public List<Item> list(UUID ownerId, UUID bookId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = reads.novelaId(bookId);
        if (novelaId == null) {
            return List.of();
        }
        UUID universeId = reads.universeOf(ownerId, bookId);
        Map<UUID, Integer> counts = new HashMap<>();
        jdbc.sql("""
                        select w, count(*) from novela.scenes s
                          join novela.episodes e on e.id = s.episode_id
                          cross join lateral unnest(s.world_ids) as u(w)
                         where e.novela_id = :novela group by w
                        """)
                .param("novela", novelaId)
                .query((rs, i) -> Map.entry(rs.getObject(1, UUID.class), rs.getInt(2)))
                .list().forEach(e -> counts.put(e.getKey(), e.getValue()));
        return jdbc.sql("""
                        select id, kind, name, description, sheet_image_id, approved_at, example_image_id
                          from novela.world_items where novela_id = :novela
                         order by case kind when 'location' then 0 else 1 end, lower(name)
                        """)
                .param("novela", novelaId)
                .query((rs, i) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    UUID sheet = rs.getObject("sheet_image_id", UUID.class);
                    String sheetUrl = sheet == null ? null : universes.imageUrl(universeId, sheet).orElse(null);
                    UUID example = rs.getObject("example_image_id", UUID.class);
                    String exampleUrl = example == null ? null : universes.imageUrl(universeId, example).orElse(null);
                    return new Item(id, rs.getString("kind"), rs.getString("name"), rs.getString("description"),
                            sheetUrl == null ? null : sheet, sheetUrl,
                            sheetUrl != null && rs.getTimestamp("approved_at") != null,
                            exampleUrl == null ? null : example, exampleUrl, counts.getOrDefault(id, 0));
                })
                .list();
    }

    /** Um cenário ou objeto à mão. */
    @Transactional
    public List<Item> create(UUID ownerId, UUID bookId, String kind, String name, String description) {
        novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        String k = requireKind(kind);
        String n = requireName(name);
        String d = requireDescription(description);
        storyboards.requireAllowedWorld(n + " " + d);
        int count = jdbc.sql("select count(*) from novela.world_items where novela_id = :novela")
                .param("novela", novelaId).query(Integer.class).single();
        if (count >= MAX_ITEMS) {
            throw ApiException.unprocessable("novela_world_full",
                    "A novela já tem %d cenários e objetos. Apague um antes.".formatted(MAX_ITEMS)).withArgs(MAX_ITEMS);
        }
        if (find(novelaId, k, n) != null) {
            throw ApiException.conflict("novela_world_duplicate", "Já existe um item com esse nome.", Map.of());
        }
        insert(novelaId, k, n, d);
        return list(ownerId, bookId);
    }

    /** Muda o nome e a descrição. A folha fica; para ela seguir a descrição nova, o autor gera de novo. */
    @Transactional
    public List<Item> update(UUID ownerId, UUID bookId, UUID itemId, String name, String description) {
        novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        String kind = requireItem(novelaId, itemId);
        String n = requireName(name);
        String d = requireDescription(description);
        storyboards.requireAllowedWorld(n + " " + d);
        UUID same = find(novelaId, kind, n);
        if (same != null && !same.equals(itemId)) {
            throw ApiException.conflict("novela_world_duplicate", "Já existe um item com esse nome.", Map.of());
        }
        jdbc.sql("""
                        update novela.world_items set name = :name, description = :description, updated_at = :now
                         where id = :id
                        """)
                .param("name", n).param("description", d).param("now", now()).param("id", itemId).update();
        return list(ownerId, bookId);
    }

    /** Apaga e tira das cenas (a folha continua na galeria do universo). */
    @Transactional
    public List<Item> delete(UUID ownerId, UUID bookId, UUID itemId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        requireItem(novelaId, itemId);
        jdbc.sql("""
                        update novela.scenes s set world_ids = array_remove(s.world_ids, :id)
                          from novela.episodes e
                         where e.id = s.episode_id and e.novela_id = :novela and :id = any(s.world_ids)
                        """)
                .param("id", itemId).param("novela", novelaId).update();
        jdbc.sql("delete from novela.world_items where id = :id").param("id", itemId).update();
        return list(ownerId, bookId);
    }

    /** Confere o pedido da folha antes de pôr na fila (os mesmos erros de quando gera, na hora). */
    public void checkSheet(UUID ownerId, UUID bookId, UUID itemId, String change) {
        novelas.get(ownerId, bookId);
        requireItem(requireNovela(bookId), itemId);
        String what = change == null ? "" : change.strip();
        if (what.length() > 300) {
            throw ApiException.unprocessable("novela_world_change_invalid", "Diga o que mudar em até 300 caracteres.");
        }
        if (!what.isEmpty()) {
            storyboards.requireAllowedWorld(what);
        }
    }

    /**
     * A folha do cenário ou objeto (conta como ilustração). Sem transação: a geração leva segundos.
     *
     * @param change o que mudar na folha atual (ela vai como referência); vazio = do zero
     */
    public Item generateSheet(UUID ownerId, UUID bookId, UUID itemId, String change) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        requireItem(novelaId, itemId);
        UUID universeId = reads.universeOf(ownerId, bookId);
        Row row = jdbc.sql("""
                        select kind, name, description, sheet_image_id, example_image_id
                          from novela.world_items where id = :id
                        """)
                .param("id", itemId)
                .query((rs, i) -> new Row(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getObject(4, UUID.class), rs.getObject(5, UUID.class)))
                .single();
        String what = change == null ? "" : change.strip();
        if (what.length() > 300) {
            throw ApiException.unprocessable("novela_world_change_invalid", "Diga o que mudar em até 300 caracteres.");
        }
        UUID example = row.example() != null && universes.imageUrl(universeId, row.example()).isPresent()
                ? row.example() : null;
        Storyboards.Frame sheet = storyboards.worldSheet(ownerId, universeId, row.kind(), row.name(),
                row.description(), novela.style(), what.isEmpty() ? null : row.sheet(), what, example, novela.kids());
        jdbc.sql("""
                        update novela.world_items set sheet_image_id = :sheet, approved_at = null, updated_at = :now
                         where id = :id
                        """)
                .param("sheet", sheet.imageId()).param("now", now()).param("id", itemId).update();
        log.info("Folha de {} gerada na novela {} ({})", row.kind(), novelaId, itemId);
        return item(ownerId, bookId, itemId);
    }

    private record Row(String kind, String name, String description, UUID sheet, UUID example) {
    }

    @Transactional
    public Item approve(UUID ownerId, UUID bookId, UUID itemId, boolean approved) {
        novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        requireItem(novelaId, itemId);
        int changed = jdbc.sql("""
                        update novela.world_items set approved_at = :at, updated_at = :now
                         where id = :id and sheet_image_id is not null
                        """)
                .param("at", approved ? now() : null).param("now", now()).param("id", itemId).update();
        if (changed == 0) {
            throw ApiException.unprocessable("novela_world_sheet_missing", "Gere a folha antes de aprovar.");
        }
        return item(ownerId, bookId, itemId);
    }

    /** A imagem de exemplo: vai para a galeria do universo (com a moderação dos envios) e entra na próxima folha. */
    @Transactional
    public Item setExample(UUID ownerId, UUID bookId, UUID itemId, String dataUrl) {
        novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        requireItem(novelaId, itemId);
        if (dataUrl == null || dataUrl.isBlank()) {
            throw ApiException.unprocessable("novela_example_missing", "Escolha a imagem de exemplo.");
        }
        UUID universeId = reads.universeOf(ownerId, bookId);
        String name = jdbc.sql("select name from novela.world_items where id = :id").param("id", itemId)
                .query(String.class).single();
        Universes.GeneratedImage image = universes.addAuthorImage(ownerId, universeId, dataUrl, "Exemplo de " + name,
                List.of());
        jdbc.sql("update novela.world_items set example_image_id = :example, updated_at = :now where id = :id")
                .param("example", image.id()).param("now", now()).param("id", itemId).update();
        return item(ownerId, bookId, itemId);
    }

    @Transactional
    public Item removeExample(UUID ownerId, UUID bookId, UUID itemId) {
        novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        requireItem(novelaId, itemId);
        jdbc.sql("update novela.world_items set example_image_id = null, updated_at = :now where id = :id")
                .param("now", now()).param("id", itemId).update();
        return item(ownerId, bookId, itemId);
    }

    /**
     * A IA lê as cenas do roteiro e separa os cenários e objetos que se repetem: cria os que faltam (pelo nome) e marca
     * as cenas em que aparecem, sem tirar o que o autor já marcou. Gasta um uso de IA.
     */
    public List<Item> suggest(UUID ownerId, UUID bookId) {
        NovelaService.Novela novela = novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        List<Scene> scenes = reads.script(ownerId, bookId).episodes().stream()
                .flatMap(e -> e.scenes().stream()).toList();
        if (scenes.isEmpty()) {
            throw ApiException.unprocessable("novela_script_empty", "Escreva o roteiro antes de separar os cenários.");
        }
        List<String> known = jdbc.sql("select name from novela.world_items where novela_id = :novela")
                .param("novela", novelaId).query(String.class).list();
        List<NovelaScripts.WorldItem> found = scripts.world(ownerId, novela.title(), novela.style(),
                scenes.stream().map(Scene::description).toList(), known);
        Map<UUID, List<UUID>> marks = new LinkedHashMap<>();
        for (NovelaScripts.WorldItem item : found) {
            String kind = KINDS.contains(item.kind()) ? item.kind() : null;
            String name = clip(item.name(), MAX_NAME);
            String description = clip(item.description(), MAX_DESCRIPTION);
            if (kind == null || name.isEmpty() || description.isEmpty()) {
                continue;
            }
            try {
                storyboards.requireAllowedWorld(name + " " + description);
            } catch (ApiException e) {
                continue;
            }
            UUID id = find(novelaId, kind, name);
            if (id == null) {
                int count = jdbc.sql("select count(*) from novela.world_items where novela_id = :novela")
                        .param("novela", novelaId).query(Integer.class).single();
                if (count >= MAX_ITEMS) {
                    break;
                }
                id = insert(novelaId, kind, name, description);
            }
            for (int index : item.scenes()) {
                if (index >= 0 && index < scenes.size()) {
                    marks.computeIfAbsent(scenes.get(index).id(), s -> new ArrayList<>()).add(id);
                }
            }
        }
        Map<UUID, String> kinds = kinds(novelaId);
        for (Scene scene : scenes) {
            List<UUID> extra = marks.get(scene.id());
            if (extra == null) {
                continue;
            }
            List<UUID> merged = new ArrayList<>(new LinkedHashSet<>(scene.worldIds()));
            extra.forEach(id -> {
                if (!merged.contains(id)) {
                    merged.add(id);
                }
            });
            saveSceneWorld(scene.id(), fit(merged, kinds));
        }
        log.info("Mundo da novela {}: {} itens sugeridos pela IA", novelaId, found.size());
        return list(ownerId, bookId);
    }

    /**
     * Os cenários e objetos que aparecem na cena. Um lugar e até dois objetos por cena.
     *
     * @throws ApiException 422 {@code novela_world_scene_limit} ou {@code novela_world_not_found}
     */
    @Transactional
    public Scene setSceneWorld(UUID ownerId, UUID bookId, UUID sceneId, List<UUID> itemIds) {
        novelas.get(ownerId, bookId);
        UUID novelaId = requireNovela(bookId);
        reads.scene(ownerId, bookId, sceneId);
        List<UUID> ids = itemIds == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(itemIds));
        Map<UUID, String> kinds = kinds(novelaId);
        for (UUID id : ids) {
            if (!kinds.containsKey(id)) {
                throw ApiException.unprocessable("novela_world_not_found", "Cenário ou objeto não encontrado.");
            }
        }
        if (!fit(ids, kinds).equals(ids)) {
            throw ApiException.unprocessable("novela_world_scene_limit",
                    "Uma cena leva um cenário e até dois objetos.");
        }
        saveSceneWorld(sceneId, ids);
        return reads.scene(ownerId, bookId, sceneId);
    }

    /**
     * As folhas aprovadas dos cenários e objetos da cena, para o quadro e o vídeo (o lugar primeiro). Item sem folha
     * aprovada fica de fora.
     */
    List<Storyboards.World> approvedFor(UUID bookId, Scene scene) {
        if (scene.worldIds().isEmpty()) {
            return List.of();
        }
        UUID novelaId = reads.novelaId(bookId);
        Map<UUID, Storyboards.World> found = new HashMap<>();
        jdbc.sql("""
                        select id, kind, name, sheet_image_id from novela.world_items
                         where novela_id = :novela and id = any(:ids) and sheet_image_id is not null
                           and approved_at is not null
                        """)
                .param("novela", novelaId).param("ids", scene.worldIds().toArray(new UUID[0]))
                .query((rs, i) -> Map.entry(rs.getObject(1, UUID.class),
                        new Storyboards.World(rs.getObject(4, UUID.class), rs.getString(2), rs.getString(3))))
                .list().forEach(e -> found.put(e.getKey(), e.getValue()));
        List<Storyboards.World> out = new ArrayList<>();
        scene.worldIds().stream().map(found::get).filter(w -> w != null && LOCATION.equals(w.kind())).forEach(out::add);
        scene.worldIds().stream().map(found::get).filter(w -> w != null && PROP.equals(w.kind())).forEach(out::add);
        return out;
    }

    /** O cenário entre os itens da cena (o primeiro), ou null. */
    UUID locationOf(UUID bookId, List<UUID> worldIds) {
        if (worldIds == null || worldIds.isEmpty()) {
            return null;
        }
        UUID novelaId = reads.novelaId(bookId);
        return jdbc.sql("""
                        select id from novela.world_items
                         where novela_id = :novela and kind = 'location' and id = any(:ids)
                        """)
                .param("novela", novelaId).param("ids", worldIds.toArray(new UUID[0])).query(UUID.class).list()
                .stream().min(java.util.Comparator.comparingInt(worldIds::indexOf)).orElse(null);
    }

    /** Só o que cabe: o primeiro lugar e os dois primeiros objetos, na ordem dada. */
    static List<UUID> fit(List<UUID> ids, Map<UUID, String> kinds) {
        List<UUID> out = new ArrayList<>();
        int locations = 0;
        int props = 0;
        for (UUID id : ids) {
            String kind = kinds.get(id);
            if (LOCATION.equals(kind) && locations < MAX_LOCATIONS_PER_SCENE) {
                locations++;
                out.add(id);
            } else if (PROP.equals(kind) && props < MAX_PROPS_PER_SCENE) {
                props++;
                out.add(id);
            }
        }
        return out;
    }

    private void saveSceneWorld(UUID sceneId, List<UUID> ids) {
        jdbc.sql("update novela.scenes set world_ids = :ids, updated_at = :now where id = :id")
                .param("ids", ids.toArray(new UUID[0])).param("now", now()).param("id", sceneId).update();
    }

    private Map<UUID, String> kinds(UUID novelaId) {
        Map<UUID, String> kinds = new HashMap<>();
        jdbc.sql("select id, kind from novela.world_items where novela_id = :novela").param("novela", novelaId)
                .query((rs, i) -> Map.entry(rs.getObject(1, UUID.class), rs.getString(2)))
                .list().forEach(e -> kinds.put(e.getKey(), e.getValue()));
        return kinds;
    }

    private Item item(UUID ownerId, UUID bookId, UUID itemId) {
        return list(ownerId, bookId).stream().filter(i -> i.id().equals(itemId)).findFirst()
                .orElseThrow(() -> ApiException.notFound("novela_world_not_found", "Cenário ou objeto não encontrado."));
    }

    private UUID insert(UUID novelaId, String kind, String name, String description) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into novela.world_items (id, novela_id, kind, name, description, created_at, updated_at)
                        values (:id, :novela, :kind, :name, :description, :now, :now)
                        """)
                .param("id", id).param("novela", novelaId).param("kind", kind).param("name", name)
                .param("description", description).param("now", now()).update();
        return id;
    }

    private UUID find(UUID novelaId, String kind, String name) {
        return jdbc.sql("""
                        select id from novela.world_items
                         where novela_id = :novela and kind = :kind and lower(name) = :name
                        """)
                .param("novela", novelaId).param("kind", kind).param("name", name.toLowerCase(Locale.ROOT))
                .query(UUID.class).optional().orElse(null);
    }

    private UUID requireNovela(UUID bookId) {
        UUID novelaId = reads.novelaId(bookId);
        if (novelaId == null) {
            throw ApiException.unprocessable("novela_style_required", "Escolha primeiro o estilo da novela.");
        }
        return novelaId;
    }

    /** @return o tipo do item */
    private String requireItem(UUID novelaId, UUID itemId) {
        return jdbc.sql("select kind from novela.world_items where id = :id and novela_id = :novela")
                .param("id", itemId).param("novela", novelaId).query(String.class).optional()
                .orElseThrow(() -> ApiException.notFound("novela_world_not_found", "Cenário ou objeto não encontrado."));
    }

    static String requireKind(String kind) {
        if (kind == null || !KINDS.contains(kind)) {
            throw ApiException.unprocessable("novela_world_invalid", "Escolha cenário ou objeto.");
        }
        return kind;
    }

    static String requireName(String name) {
        String n = clip(name, Integer.MAX_VALUE);
        if (n.isEmpty() || n.length() > MAX_NAME) {
            throw ApiException.unprocessable("novela_world_name_invalid",
                    "Dê um nome de até %d caracteres.".formatted(MAX_NAME)).withArgs(MAX_NAME);
        }
        return n;
    }

    static String requireDescription(String description) {
        String d = clip(description, Integer.MAX_VALUE);
        if (d.isEmpty() || d.length() > MAX_DESCRIPTION) {
            throw ApiException.unprocessable("novela_world_description_invalid",
                    "Descreva como ele é em até %d caracteres.".formatted(MAX_DESCRIPTION)).withArgs(MAX_DESCRIPTION);
        }
        return d;
    }

    private static String clip(String text, int max) {
        String clean = text == null ? "" : text.strip();
        return clean.length() > max ? clean.substring(0, max).strip() : clean;
    }

    private Timestamp now() {
        return Timestamp.from(Instant.now(clock));
    }
}
