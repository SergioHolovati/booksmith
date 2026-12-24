package com.booksmith.manuscript.internal;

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

import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "chapters", schema = "manuscript")
public class Chapter {

    @Id
    @ClientAssignableUuid
    private UUID id;

    @Column(nullable = false)
    private UUID bookId;

    @Column(nullable = false)
    private int position;

    private String title;

    /** Este capítulo abre uma parte do livro ("Parte I — A partida"); null = continua a parte anterior. */
    @Column(name = "part_title")
    private String partTitle;

    /** Forma do poema (V89), id do catálogo do tipo: "soneto", "sextilha"…; null = sem forma (verso livre). */
    private String form;

    /** O plano do capítulo (V95): o que deve acontecer nele, até {@code ChapterService.MAX_PLAN} caracteres; null = sem. */
    private String plan;

    /** Desenho da página no livro ilustrado (V35), JSON de {@link com.booksmith.manuscript.api.PageDesign}; null = padrão. */
    @Column(columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String page;

    /** Documento ProseMirror serializado. Gravado como jsonb. */
    @Column(nullable = false, columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String content;

    /** Texto puro derivado do documento (busca, contagem de palavras, IA). */
    @Column(nullable = false)
    private String contentText;

    private int wordCount;

    @Column(nullable = false)
    private String contentHash;

    private int schemaVersion;

    /** Controle otimista: o cliente envia a versão conhecida no If-Match. */
    @Version
    private long version;

    @CreationTimestamp
    private Instant createdAt;

    @UpdateTimestamp
    private Instant updatedAt;

    private Instant deletedAt;

    /** Marcado como concluído pelo autor (V64); null = em escrita. Não muda a versão (não atrapalha o editor aberto). */
    @Column(name = "completed_at", insertable = false, updatable = false)
    private Instant completedAt;

    /**
     * Palavras que não foram escritas pelo autor (coladas, aceitas da IA), contadas a partir de 12/12/2026 (V83).
     * Nunca passa do total do capítulo.
     */
    @Column(name = "foreign_words", nullable = false)
    private int foreignWords;

    /** As palavras escritas pelo autor. */
    public int ownWords() {
        return Math.max(0, wordCount - foreignWords);
    }

    /** Soma as palavras de fora salvas agora (o app conta as coladas e as aceitas da IA desde o último salvamento). */
    void addForeignWords(int words) {
        this.foreignWords = Math.min(wordCount, foreignWords + Math.max(0, Math.min(words, MAX_FOREIGN_PER_SAVE)));
    }

    /** O máximo que um salvamento pode somar (um capítulo colado inteiro cabe com folga). */
    static final int MAX_FOREIGN_PER_SAVE = 200_000;

    void applyDocument(ManuscriptDocument document) {
        this.content = document.json();
        this.contentText = document.plainText();
        this.wordCount = document.wordCount();
        this.foreignWords = Math.min(foreignWords, wordCount);
        this.contentHash = document.hash();
        this.schemaVersion = document.schemaVersion();
    }
}
