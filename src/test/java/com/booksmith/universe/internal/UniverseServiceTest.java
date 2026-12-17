package com.booksmith.universe.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.media.api.ImageStorage;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UniverseServiceTest {

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UniverseRepository universes = mock(UniverseRepository.class);
    private final UniverseEntityRepository entities = mock(UniverseEntityRepository.class);
    private final TimelineEventRepository timeline = mock(TimelineEventRepository.class);
    private final ImageStorage images = mock(ImageStorage.class);
    private final RelationRepository relations = mock(RelationRepository.class);
    private final UniverseImageRepository gallery = mock(UniverseImageRepository.class);
    private final UniverseService service = new UniverseService(universes, entities, timeline, relations,
            new AppearanceForm(mapper), new UniverseForm(mapper), images, gallery, mapper, java.time.Clock.systemUTC(),
            new CustomFields(new LoreForm(mapper)),
            new UniverseBriefs(entities, relations, timeline, new UniverseForm(mapper), new AppearanceForm(mapper),
                    new LoreForm(mapper), mapper),
            mock(CharacterService.class), mock(GalleryService.class));

    private final UUID owner = UUID.randomUUID();
    private final UUID series = UUID.randomUUID();
    private final UUID sequel = UUID.randomUUID();

    @Test
    void mergeMovesEverythingAfterTheExistingTimelineAndReportsRepeatedNames() {
        owned(series);
        Universe universeSequel = owned(sequel);
        characters(series, "Lia", "Kael");
        characters(sequel, "lia", "Bruno");
        places(series, "Café Aurora");
        places(sequel, "Porto");
        when(timeline.maxSortKey(series)).thenReturn(new BigDecimal("3000"));
        when(timeline.minSortKey(sequel)).thenReturn(new BigDecimal("1000"));

        var result = service.merge(owner, sequel, series);

        assertThat(result.duplicateNames()).containsExactly("lia");
        // 1000 → 3001: o primeiro evento do livro novo vem logo depois do último da série
        verify(timeline).moveAll(sequel, series, new BigDecimal("2001"));
        verify(entities).moveAll(sequel, series);
        verify(relations).moveAll(sequel, series);
        verify(universes).delete(universeSequel);
    }

    @Test
    void mergeKeepsTheSeriesContentAndAddsTheOtherMagicLawsAndMap() {
        Universe target = owned(series);
        target.setDetails("{\"premise\":\"Memórias à venda\",\"magic\":[{\"id\":\"m1\",\"name\":\"Tecelagem\"}]}");
        Universe source = owned(sequel);
        source.setDetails("{\"premise\":\"Outra ideia\",\"sky\":\"Dois sóis\",\"magic\":[{\"id\":\"m1\",\"name\":\"Runas\"}],"
                + "\"laws\":[{\"id\":\"l1\",\"statement\":\"Ferro anula magia\"}]}");
        source.setMapUrl("http://media/maps/old.png");
        characters(series);
        characters(sequel);
        places(series);
        places(sequel);

        service.merge(owner, sequel, series);

        var details = mapper.readTree(target.getDetails());
        assertThat(details.get("premise").stringValue()).isEqualTo("Memórias à venda");
        assertThat(details.get("sky").stringValue()).isEqualTo("Dois sóis");
        assertThat(details.get("magic")).extracting(m -> m.get("name").stringValue()).containsExactly("Tecelagem", "Runas");
        assertThat(details.get("magic").get(1).get("id").stringValue()).isNotEqualTo("m1");
        assertThat(details.get("laws")).hasSize(1);
        assertThat(target.getMapUrl()).isEqualTo("http://media/maps/old.png");
    }

    @Test
    void staleVersionIsAConflict() {
        Universe universe = owned(series);
        universe.setVersion(4);

        assertThatThrownBy(() -> service.saveDetails(owner, series, 3, "Saga", mapper.readTree("{}")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("universe_version_conflict"));
    }

    @Test
    void mergeWithEmptyTimelineDoesNotShift() {
        owned(series);
        owned(sequel);
        characters(series);
        characters(sequel);
        places(series);
        places(sequel);

        service.merge(owner, sequel, series);

        verify(timeline).moveAll(sequel, series, BigDecimal.ZERO);
    }

    @Test
    void someoneElsesUniverseCannotBeJoined() {
        owned(sequel);
        when(universes.findByIdAndOwnerId(series, owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.merge(owner, sequel, series))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("universe_not_found"));
        verify(universes, never()).delete(any());
    }

    @Test
    void renameKeepsTheNameTidy() {
        Universe universe = owned(series);

        service.rename(owner, series, "  Crônicas do Café  ");

        assertThat(universe.getName()).isEqualTo("Crônicas do Café");
        assertThatThrownBy(() -> service.rename(owner, series, " "))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("universe_invalid"));
    }

    @Test
    void aUniverseBecomesASeriesOrACollectionAndBackKeepingItsData() {
        Universe universe = owned(series);
        universe.setDetails("{\"premise\":\"Cartas a uma igreja\"}");

        service.setKind(owner, series, "series");
        assertThat(universe.getKind()).isEqualTo("series");
        service.setKind(owner, series, "collection");
        assertThat(universe.getKind()).isEqualTo("collection");
        service.setKind(owner, series, "universe");
        assertThat(universe.getKind()).isEqualTo("universe");
        assertThat(universe.getSeriesGenre()).isNull();
        assertThat(universe.getDetails()).contains("Cartas a uma igreja");
    }

    @Test
    void onlyKnownKindsAndOnlyTheOwnerChangeIt() {
        Universe universe = owned(series);

        for (String kind : new String[]{null, "saga", "book"}) {
            assertThatThrownBy(() -> service.setKind(owner, series, kind))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getCode()).isEqualTo("universe_kind_invalid"));
        }
        assertThatThrownBy(() -> service.setKind(UUID.randomUUID(), series, "series"))
                .isInstanceOf(ApiException.class).hasMessageContaining("não encontrado");
        // O caderno de um livro avulso só vira grupo pela tela do livro
        universe.setKind("book");
        assertThatThrownBy(() -> service.setKind(owner, series, "collection")).isInstanceOf(ApiException.class);
    }

    @Test
    void aBookNotebookBecomesACollectionWithItsNewName() {
        Universe universe = owned(series);
        universe.setKind("book");

        service.regroup(owner, series, "collection", "Matemática");

        assertThat(universe.getKind()).isEqualTo("collection");
        assertThat(universe.getName()).isEqualTo("Matemática");
        assertThatThrownBy(() -> service.regroup(owner, series, "saga", null)).isInstanceOf(ApiException.class);
    }

    @Test
    void copiesOnlyTheChosenSheetsOfTheSourceWithTheRelationsBetweenThem() {
        owned(series);
        owned(sequel);
        UniverseEntity lia = entity(series, "Lia");
        UniverseEntity kael = entity(series, "Kael");
        UniverseEntity stranger = entity(UUID.randomUUID(), "Outro");
        when(entities.save(any(UniverseEntity.class))).thenAnswer(inv -> {
            UniverseEntity copy = inv.getArgument(0);
            copy.setId(UUID.randomUUID());
            return copy;
        });
        when(relations.findAllByUniverseIdAndDeletedAtIsNull(series)).thenReturn(List.of(
                Relation.builder().universeId(series).fromId(lia.getId()).toId(kael.getId()).kind("sibling").build()));

        var copies = service.copyEntities(owner, series, sequel, List.of(lia.getId(), kael.getId(), stranger.getId()));

        assertThat(copies).containsOnlyKeys(lia.getId(), kael.getId());
        assertThat(copies.get(lia.getId())).isNotEqualTo(lia.getId());
        verify(relations).save(any(Relation.class));
    }

    @Test
    void anImageOfAnotherUniverseOfTheSameOwnerStillResolves() {
        Universe group = owned(series);
        Universe notebook = owned(sequel);
        when(universes.findById(sequel)).thenReturn(Optional.of(notebook));
        UUID imageId = UUID.randomUUID();
        UniverseImage image = new UniverseImage();
        image.setId(imageId);
        image.setUniverseId(group.getId());
        image.setUrl("/media/capa.png");
        when(gallery.findByIdAndDeletedAtIsNull(imageId)).thenReturn(Optional.of(image));

        assertThat(service.imageUrl(sequel, imageId)).contains("/media/capa.png");

        // De outra pessoa, não
        Universe stranger = Universe.builder().id(UUID.randomUUID()).ownerId(UUID.randomUUID()).name("X").build();
        when(universes.findById(stranger.getId())).thenReturn(Optional.of(stranger));
        assertThat(service.imageUrl(stranger.getId(), imageId)).isEmpty();
    }

    private UniverseEntity entity(UUID universeId, String name) {
        UniverseEntity entity = UniverseEntity.builder().id(UUID.randomUUID()).universeId(universeId)
                .kind(UniverseEntity.CHARACTER).name(name).build();
        when(entities.findById(entity.getId())).thenReturn(Optional.of(entity));
        return entity;
    }

    private Universe owned(UUID id) {
        Universe universe = Universe.builder().id(id).ownerId(owner).name("U").build();
        when(universes.findByIdAndOwnerId(id, owner)).thenReturn(Optional.of(universe));
        return universe;
    }

    private void characters(UUID universeId, String... names) {
        when(entities.findAllByUniverseIdAndKindAndDeletedAtIsNullOrderByNameAsc(universeId, UniverseEntity.CHARACTER))
                .thenReturn(entitiesNamed(universeId, UniverseEntity.CHARACTER, names));
    }

    private void places(UUID universeId, String... names) {
        when(entities.findAllByUniverseIdAndKindAndDeletedAtIsNullOrderByNameAsc(universeId, UniverseEntity.PLACE))
                .thenReturn(entitiesNamed(universeId, UniverseEntity.PLACE, names));
    }

    private static List<UniverseEntity> entitiesNamed(UUID universeId, String kind, String... names) {
        return java.util.Arrays.stream(names)
                .map(n -> UniverseEntity.builder().id(UUID.randomUUID()).universeId(universeId).kind(kind).name(n).build())
                .toList();
    }
}
