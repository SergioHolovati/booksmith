package com.booksmith.universe.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.ImageCategory;
import com.booksmith.media.api.ImageStorage;
import com.booksmith.universe.api.CharacterAge;
import com.booksmith.universe.api.Universes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Universos (§4.2 do produto): uma série inteira pode viver num universo só, e os livros dela reaproveitam os
 * mesmos personagens, lugares e linha do tempo. Tudo é do dono: de outra pessoa, responde 404.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UniverseService implements Universes {

    static final int MAX_NAME = 120;

    private final UniverseRepository universeRepository;
    private final UniverseEntityRepository entityRepository;
    private final TimelineEventRepository timelineRepository;
    private final RelationRepository relationRepository;
    private final AppearanceForm appearanceForm;
    private final UniverseForm universeForm;
    private final ImageStorage imageStorage;
    private final UniverseImageRepository imageRepository;
    private final JsonMapper jsonMapper;
    private final java.time.Clock clock;
    private final CustomFields customFields;
    private final UniverseBriefs briefs;
    private final CharacterService characterService;
    private final GalleryService galleryService;

    /** Quantos agrupamentos a pessoa tem (o limite do plano); o caderno de um livro avulso não conta. */
    @Transactional(readOnly = true)
    public long count(UUID ownerId) {
        return universeRepository.countByOwnerIdAndKindNot(ownerId, BOOK);
    }

    /** Todos os cadernos do dono, inclusive os de livro avulso. */
    public long countAll(UUID ownerId) {
        return universeRepository.countByOwnerId(ownerId);
    }

    @Override
    @Transactional
    public UUID createForBook(UUID ownerId, String title) {
        Universe universe = universeRepository.save(Universe.builder()
                .ownerId(ownerId)
                .name(title == null || title.isBlank() ? "Meu livro" : limit(title.strip()))
                .kind(BOOK)
                .build());
        return universe.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public String kindOf(UUID ownerId, UUID universeId) {
        return require(ownerId, universeId).getKind();
    }

    @Override
    @Transactional
    public void regroup(UUID ownerId, UUID universeId, String kind, String name) {
        Universe universe = require(ownerId, universeId);
        if (kind == null || !(KINDS.contains(kind) || BOOK.equals(kind))) {
            throw invalidKind();
        }
        universe.setKind(kind);
        universe.setSeriesGenre(null);
        if (name != null && !name.isBlank()) {
            universe.setName(EntityNames.require(name, "universe_invalid", "Dê um nome ao agrupamento."));
        }
    }

    @Override
    @Transactional
    public Map<UUID, UUID> copyEntities(UUID ownerId, UUID from, UUID into, java.util.Collection<UUID> entityIds) {
        require(ownerId, from);
        require(ownerId, into);
        Map<UUID, UUID> copies = new LinkedHashMap<>();
        if (entityIds == null || entityIds.isEmpty()) {
            return copies;
        }
        for (UUID id : new java.util.LinkedHashSet<>(entityIds)) {
            entityRepository.findById(id)
                    .filter(e -> e.getDeletedAt() == null && from.equals(e.getUniverseId()))
                    .ifPresent(e -> copies.put(id, entityRepository.save(UniverseEntity.builder()
                            .universeId(into)
                            .kind(e.getKind())
                            .name(e.getName())
                            .aliases(e.getAliases().clone())
                            .attributes(e.getAttributes())
                            .appearance(e.getAppearance())
                            .custom(e.getCustom())
                            .appearanceFormVersion(e.getAppearanceFormVersion())
                            .portraitId(e.getPortraitId())
                            .build()).getId()));
        }
        // As relações entre as fichas copiadas vêm junto (sem os eventos da linha do tempo, que ficam no grupo)
        for (Relation relation : relationRepository.findAllByUniverseIdAndDeletedAtIsNull(from)) {
            UUID a = copies.get(relation.getFromId());
            UUID b = copies.get(relation.getToId());
            if (a != null && b != null) {
                relationRepository.save(Relation.builder().universeId(into).fromId(a).toId(b)
                        .kind(relation.getKind()).description(relation.getDescription()).build());
            }
        }
        // Os campos próprios do autor também, para as fichas copiadas continuarem com os mesmos campos
        Universe source = require(ownerId, from);
        Universe target = require(ownerId, into);
        target.setCustomFields(jsonMapper.writeValueAsString(customFields.merge(
                jsonMapper.readTree(target.getCustomFields()), jsonMapper.readTree(source.getCustomFields()), jsonMapper)));
        return copies;
    }

    @Override
    @Transactional
    public UUID create(UUID ownerId, String name) {
        Universe universe = universeRepository.save(Universe.builder()
                .ownerId(ownerId)
                .name(name == null || name.isBlank() ? "Meu universo" : limit(name.strip()))
                .build());
        return universe.getId();
    }

    @Override
    @Transactional(readOnly = true)
    public void requireOwned(UUID ownerId, UUID universeId) {
        require(ownerId, universeId);
    }

    @Override
    @Transactional
    public MergeResult merge(UUID ownerId, UUID from, UUID into) {
        require(ownerId, from);
        require(ownerId, into);
        if (from.equals(into)) {
            return new MergeResult(List.of());
        }

        Set<String> existing = new java.util.HashSet<>();
        Map<String, String> incoming = new LinkedHashMap<>();
        for (String kind : List.of(UniverseEntity.CHARACTER, UniverseEntity.PLACE)) {
            entityRepository.findAllByUniverseIdAndKindAndDeletedAtIsNullOrderByNameAsc(into, kind)
                    .forEach(e -> existing.add(kind + "/" + key(e.getName())));
            entityRepository.findAllByUniverseIdAndKindAndDeletedAtIsNullOrderByNameAsc(from, kind)
                    .forEach(e -> incoming.put(kind + "/" + key(e.getName()), e.getName()));
        }
        Set<String> duplicates = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        incoming.forEach((k, name) -> {
            if (existing.contains(k)) {
                duplicates.add(name);
            }
        });

        // A linha do tempo do universo que chega vem depois da que já existia, na mesma ordem
        BigDecimal offset = BigDecimal.ZERO;
        BigDecimal lastInto = timelineRepository.maxSortKey(into);
        BigDecimal firstFrom = timelineRepository.minSortKey(from);
        if (lastInto != null && firstFrom != null) {
            offset = lastInto.subtract(firstFrom).add(BigDecimal.ONE);
        }
        int events = timelineRepository.moveAll(from, into, offset);
        int entities = entityRepository.moveAll(from, into);
        relationRepository.moveAll(from, into);
        imageRepository.moveAll(from, into);

        // O conteúdo do construtor também vem: campos que o destino não tem, magias e leis somadas, e o mapa se
        // o destino ainda não tiver um
        Universe target = require(ownerId, into);
        Universe source = require(ownerId, from);
        target.setDetails(jsonMapper.writeValueAsString(universeForm.merge(
                jsonMapper.readTree(target.getDetails()), jsonMapper.readTree(source.getDetails()), jsonMapper)));
        target.setCustomFields(jsonMapper.writeValueAsString(customFields.merge(
                jsonMapper.readTree(target.getCustomFields()), jsonMapper.readTree(source.getCustomFields()), jsonMapper)));
        if (target.getMapUrl() == null) {
            target.setMapUrl(source.getMapUrl());
            target.setMapGenerator(source.getMapGenerator());
        } else {
            imageStorage.delete(source.getMapUrl());
        }
        universeRepository.delete(source);
        log.info("Universo {} juntado a {}: {} entidades, {} eventos, {} nomes repetidos", from, into, entities, events,
                duplicates.size());
        return new MergeResult(List.copyOf(duplicates));
    }

    /**
     * A imagem para mandar ao gerador (BFL, fal): os bytes, em base64, quando ela é nossa (o bucket não abre para fora,
     * então o fornecedor não consegue baixar pela URL); a URL só quando a imagem é de fora.
     */
    private java.util.Optional<String> reference(String url) {
        java.util.Optional<String> bytes = imageStorage.read(url)
                .map(data -> java.util.Base64.getEncoder().encodeToString(data.bytes()));
        return bytes.isPresent() || !url.startsWith("https://") ? bytes : java.util.Optional.of(url);
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<String> portraitReference(UUID universeId, UUID entityId) {
        return entityRepository.findById(entityId)
                .filter(e -> e.getDeletedAt() == null && e.getUniverseId().equals(universeId) && e.getPortraitId() != null)
                .flatMap(e -> imageRepository.findByIdAndDeletedAtIsNull(e.getPortraitId()))
                .flatMap(image -> reference(image.getUrl()));
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<String> imageReference(UUID universeId, UUID imageId) {
        return imageRepository.findByIdAndDeletedAtIsNull(imageId)
                .filter(image -> sameOwner(universeId, image.getUniverseId()))
                .flatMap(image -> reference(image.getUrl()));
    }

    @Override
    @Transactional
    public GeneratedImage addGeneratedImage(UUID ownerId, UUID universeId, byte[] bytes, String contentType,
                                            String caption, List<UUID> entityIds, UUID portraitFor) {
        UniverseImage image = galleryService.uploadGenerated(ownerId, universeId, bytes, contentType, caption,
                entityIds, portraitFor);
        return new GeneratedImage(image.getId(), image.getUrl(), image.getCaption());
    }

    @Override
    @Transactional
    public GeneratedImage addAuthorImage(UUID ownerId, UUID universeId, String dataUrl, String caption,
                                         List<UUID> entityIds) {
        UniverseImage image = galleryService.upload(ownerId, universeId, dataUrl, caption, entityIds);
        return new GeneratedImage(image.getId(), image.getUrl(), image.getCaption());
    }

    @Override
    @Transactional(readOnly = true)
    public String nameOf(UUID ownerId, UUID universeId) {
        return universeRepository.findByIdAndOwnerId(universeId, ownerId)
                .orElseThrow(() -> ApiException.notFound("universe_not_found", "Universo não encontrado."))
                .getName();
    }

    @Override
    @Transactional
    public void trash(UUID ownerId, UUID universeId) {
        Universe universe = universeRepository.findByIdAndOwnerId(universeId, ownerId)
                .orElseThrow(() -> ApiException.notFound("universe_not_found", "Universo não encontrado."));
        universe.setDeletedAt(java.time.Instant.now(clock));
        universeRepository.saveAndFlush(universe);
    }

    @Override
    @Transactional
    public void restore(UUID ownerId, UUID universeId) {
        universeRepository.restore(universeId, ownerId);
    }

    @Override
    @Transactional
    public GeneratedImage addImportedImage(UUID ownerId, UUID universeId, byte[] bytes, String contentType,
                                           String caption) {
        String dataUrl = "data:" + contentType + ";base64," + java.util.Base64.getEncoder().encodeToString(bytes);
        UniverseImage image = galleryService.upload(ownerId, universeId, dataUrl, caption, List.of());
        return new GeneratedImage(image.getId(), image.getUrl(), image.getCaption());
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<PlaceBrief> placeBrief(UUID universeId, UUID placeId) {
        return entityRepository.findById(placeId)
                .filter(e -> e.getDeletedAt() == null && e.getUniverseId().equals(universeId)
                        && UniverseEntity.PLACE.equals(e.getKind()))
                .map(e -> {
                    var sheet = jsonMapper.readTree(e.getAttributes());
                    String description = sheet.path("description").stringValue("");
                    if (description.isBlank()) {
                        description = sheet.path("atmosphere").stringValue("");
                    }
                    return new PlaceBrief(e.getId(), e.getName(), sheet.path("type").stringValue(null),
                            description.isBlank() ? null : description);
                });
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<String> imageUrl(UUID universeId, UUID imageId) {
        return imageRepository.findByIdAndDeletedAtIsNull(imageId)
                .filter(image -> sameOwner(universeId, image.getUniverseId()))
                .map(UniverseImage::getUrl);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<String> vocabulary(UUID universeId) {
        Set<String> words = new java.util.LinkedHashSet<>();
        universeRepository.findById(universeId).ifPresent(u -> words.add(u.getName()));
        for (String kind : List.of(UniverseEntity.CHARACTER, UniverseEntity.PLACE, UniverseEntity.LORE)) {
            for (UniverseEntity entity : entityRepository.findAllByUniverseIdAndKindAndDeletedAtIsNullOrderByNameAsc(universeId, kind)) {
                words.add(entity.getName());
                words.addAll(java.util.Arrays.asList(entity.getAliases()));
            }
        }
        words.removeIf(w -> w == null || w.isBlank());
        return words;
    }

    @Override
    @Transactional(readOnly = true)
    public List<KnownEntity> entities(UUID universeId) {
        List<KnownEntity> result = new ArrayList<>();
        for (String kind : List.of(UniverseEntity.CHARACTER, UniverseEntity.PLACE)) {
            for (UniverseEntity entity : entityRepository.findAllByUniverseIdAndKindAndDeletedAtIsNullOrderByNameAsc(universeId, kind)) {
                Map<String, Trait> appearance = new LinkedHashMap<>();
                jsonMapper.readTree(entity.getAppearance()).properties().forEach(e -> {
                    if (e.getValue().isString()) {
                        appearance.put(e.getKey(), new Trait(e.getValue().stringValue(),
                                appearanceForm.optionLabel(e.getKey(), e.getValue().stringValue())));
                    } else if (e.getValue().isArray()) {
                        // Múltipla escolha (asas, cauda, sardas…): códigos com vírgula, rótulos com ", "
                        List<String> values = new ArrayList<>();
                        List<String> labels = new ArrayList<>();
                        e.getValue().forEach(v -> {
                            String value = v.isString() ? v.stringValue().strip() : "";
                            if (!value.isEmpty()) {
                                values.add(value);
                                labels.add(appearanceForm.optionLabel(e.getKey(), value));
                            }
                        });
                        if (!values.isEmpty()) {
                            appearance.put(e.getKey(), new Trait(String.join(",", values), String.join(", ", labels)));
                        }
                    }
                });
                if (UniverseEntity.CHARACTER.equals(kind) && !appearance.containsKey(CharacterAge.AGE)) {
                    // A idade escrita na ficha ("6 meses") vale mais que a aparente para a imagem e o vídeo
                    String age = jsonMapper.readTree(entity.getAttributes()).path(CharacterAge.AGE).asString("").strip();
                    if (!age.isEmpty()) {
                        appearance.put(CharacterAge.AGE, new Trait(age, age));
                    }
                }
                result.add(new KnownEntity(entity.getId(), kind, entity.getName(),
                        List.of(entity.getAliases()), appearance));
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CharacterSheet> characterSheets(UUID universeId) {
        List<CharacterSheet> result = new ArrayList<>();
        for (UniverseEntity entity : entityRepository.findAllByUniverseIdAndKindAndDeletedAtIsNullOrderByNameAsc(
                universeId, UniverseEntity.CHARACTER)) {
            Map<String, String> fields = new LinkedHashMap<>();
            jsonMapper.readTree(entity.getAttributes()).properties().forEach(e -> {
                if (e.getValue().isString() && !e.getValue().stringValue().isBlank()) {
                    fields.put(e.getKey(), e.getValue().stringValue());
                }
            });
            result.add(new CharacterSheet(entity.getId(), entity.getName(), List.of(entity.getAliases()), fields));
        }
        return result;
    }

    @Override
    public void replaceCharacterText(UUID ownerId, UUID characterId, String field, String text) {
        characterService.replaceText(ownerId, characterId, field, text);
    }

    @Override
    @Transactional(readOnly = true)
    public Brief brief(UUID universeId, UUID focusId) {
        Universe universe = universeRepository.findById(universeId)
                .orElseThrow(() -> ApiException.notFound("universe_not_found", "Universo não encontrado."));
        return briefs.of(universe, details(universe), focusId);
    }

    @Override
    @Transactional(readOnly = true)
    public Brief briefFor(UUID universeId, String text) {
        Universe universe = universeRepository.findById(universeId)
                .orElseThrow(() -> ApiException.notFound("universe_not_found", "Universo não encontrado."));
        return briefs.of(universe, details(universe), null, text == null ? "" : text);
    }

    /** Universos do usuário, com quantos personagens, lugares e eventos cada um tem. */
    @Transactional(readOnly = true)
    public List<UniverseWithCounts> list(UUID ownerId) {
        List<Universe> universes = universeRepository.findAllByOwnerIdOrderByNameAsc(ownerId);
        List<UUID> ids = universes.stream().map(Universe::getId).toList();
        Map<UUID, Map<String, Long>> entityCounts = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : entityRepository.countByUniverse(ids)) {
                entityCounts.computeIfAbsent((UUID) row[0], k -> new HashMap<>()).put((String) row[1], (Long) row[2]);
            }
        }
        Map<UUID, Long> eventCounts = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Object[] row : timelineRepository.countByUniverse(ids)) {
                eventCounts.put((UUID) row[0], (Long) row[1]);
            }
        }
        return universes.stream().map(u -> {
            Map<String, Long> counts = entityCounts.getOrDefault(u.getId(), Map.of());
            return new UniverseWithCounts(u, counts.getOrDefault(UniverseEntity.CHARACTER, 0L),
                    counts.getOrDefault(UniverseEntity.PLACE, 0L), eventCounts.getOrDefault(u.getId(), 0L));
        }).toList();
    }

    @Transactional(readOnly = true)
    public UniverseWithCounts get(UUID ownerId, UUID universeId) {
        require(ownerId, universeId);
        return list(ownerId).stream().filter(u -> u.universe().getId().equals(universeId)).findFirst().orElseThrow();
    }

    /**
     * Salva o nome e o conteúdo do construtor. {@code expectedVersion} é a versão que o app abriu: se outro
     * aparelho salvou antes, responde 409 com a versão atual, e o app avisa em vez de sobrescrever.
     */
    @Transactional
    public Universe saveDetails(UUID ownerId, UUID universeId, long expectedVersion, String name, JsonNode details) {
        Universe universe = require(ownerId, universeId);
        if (universe.getVersion() != expectedVersion) {
            throw ApiException.conflict("universe_version_conflict", "Este universo foi alterado em outro aparelho.",
                    Map.of("currentVersion", universe.getVersion()));
        }
        universe.setName(EntityNames.require(name, "universe_invalid", "Dê um nome ao universo."));
        universe.setDetails(jsonMapper.writeValueAsString(universeForm.normalize(details, jsonMapper)));
        return universeRepository.saveAndFlush(universe);
    }

    /**
     * Troca a imagem do mapa (data URL); a anterior é apagada do armazenamento. {@code generator}: semente e
     * ajustes, quando o mapa foi gerado no app; nulo para imagem enviada.
     */
    @Transactional
    public Universe setMap(UUID ownerId, UUID universeId, String dataUrl, JsonNode generator) {
        Universe universe = require(ownerId, universeId);
        String previous = universe.getMapUrl();
        universe.setMapGenerator(generator == null || generator.isNull() ? null
                : jsonMapper.writeValueAsString(MapGenerator.normalize(generator, jsonMapper)));
        universe.setMapUrl(imageStorage.store(ImageCategory.UNIVERSE_MAP, ownerId, dataUrl).url());
        imageStorage.delete(previous);
        return universeRepository.saveAndFlush(universe);
    }

    @Transactional
    public Universe removeMap(UUID ownerId, UUID universeId) {
        Universe universe = require(ownerId, universeId);
        imageStorage.delete(universe.getMapUrl());
        universe.setMapUrl(null);
        universe.setMapGenerator(null);
        return universeRepository.saveAndFlush(universe);
    }

    public JsonNode details(Universe universe) {
        return jsonMapper.readTree(universe.getDetails());
    }

    public JsonNode mapGenerator(Universe universe) {
        return universe.getMapGenerator() == null ? null : jsonMapper.readTree(universe.getMapGenerator());
    }

    @Transactional
    public Universe rename(UUID ownerId, UUID universeId, String name) {
        Universe universe = require(ownerId, universeId);
        universe.setName(EntityNames.require(name, "universe_invalid", "Dê um nome ao universo."));
        return universe;
    }

    /** O caderno de um livro avulso (não aparece na lista de agrupamentos). */
    public static final String BOOK = "book";
    /** Os jeitos de juntar livros: mundo inventado, sequência com as mesmas pessoas, mesmo tema. */
    public static final Set<String> KINDS = Set.of("universe", "series", "collection");

    /**
     * Troca o jeito do agrupamento (universo, série ou coleção). Só muda o nome e as ferramentas na tela: personagens,
     * lugares e linha do tempo ficam guardados e voltam se o tipo voltar. O caderno de um livro avulso não muda por
     * aqui: o livro vira grupo pela tela do livro ({@code PUT /books/{id}/group}).
     */
    @Transactional
    public Universe setKind(UUID ownerId, UUID universeId, String kind) {
        Universe universe = require(ownerId, universeId);
        if (kind == null || !KINDS.contains(kind) || BOOK.equals(universe.getKind())) {
            throw invalidKind();
        }
        universe.setKind(kind);
        universe.setSeriesGenre(null);
        return universe;
    }

    /**
     * A imagem é do universo pedido ou de outro do mesmo dono. O livro que sai de um grupo continua mostrando as
     * imagens que já usava (capa, páginas, ilustrações), que ficaram na biblioteca do grupo.
     */
    private boolean sameOwner(UUID universeId, UUID imageUniverseId) {
        if (universeId == null || imageUniverseId == null) {
            return false;
        }
        if (universeId.equals(imageUniverseId)) {
            return true;
        }
        UUID owner = universeRepository.findById(universeId).map(Universe::getOwnerId).orElse(null);
        return owner != null && universeRepository.findByIdAndOwnerId(imageUniverseId, owner).isPresent();
    }

    private static ApiException invalidKind() {
        return ApiException.unprocessable("universe_kind_invalid", "Escolha universo, série ou coleção.");
    }

    private Universe require(UUID ownerId, UUID universeId) {
        return universeRepository.findByIdAndOwnerId(universeId, ownerId)
                .orElseThrow(() -> ApiException.notFound("universe_not_found", "Universo não encontrado."));
    }

    private static String key(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    private static String limit(String name) {
        return name.length() > MAX_NAME ? name.substring(0, MAX_NAME).strip() : name;
    }

    public record UniverseWithCounts(Universe universe, long characters, long places, long events) {
    }
}
