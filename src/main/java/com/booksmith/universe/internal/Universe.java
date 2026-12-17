package com.booksmith.universe.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "universes", schema = "universe")
// Universo excluído (na lixeira) não aparece em nenhuma busca; só a restauração, por SQL próprio, o enxerga
@org.hibernate.annotations.SQLRestriction("deleted_at is null")
public class Universe {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false)
    private UUID ownerId;

    @Column(nullable = false)
    private String name;

    /** Conteúdo do construtor de universo ({@link UniverseForm}): ideia, mundo, magia, ciência, leis. */
    @Builder.Default
    @Column(nullable = false, columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String details = "{}";

    /** Imagem do mapa, no armazenamento de mídia. */
    private String mapUrl;

    /** Semente e ajustes do gerador de mapa ({@link MapGenerator}); nulo se o mapa foi enviado como imagem. */
    @Column(columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String mapGenerator;

    /** Calendário do mundo ({@link WorldCalendar}); nulo usa o padrão. */
    @Column(columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String calendar;

    /**
     * {@code book} (o caderno de um livro avulso, V87), {@code universe} (mundo inventado), {@code series} (sequência
     * com as mesmas pessoas) ou {@code collection} (mesmo tema, sem enredo em comum).
     */
    @Builder.Default
    @Column(nullable = false)
    private String kind = "universe";

    /** Legado da V80 (o gênero da série); a V87 deixou opcional. */
    private String seriesGenre;

    /** Campos próprios do autor por tipo de ficha ({@link CustomFields}). */
    @Builder.Default
    @Column(nullable = false, columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String customFields = "{}";

    @Version
    private long version;

    @CreationTimestamp
    private Instant createdAt;

    /** Na lixeira desde (V37); null = ativo. */
    private Instant deletedAt;

    @UpdateTimestamp
    private Instant updatedAt;
}
