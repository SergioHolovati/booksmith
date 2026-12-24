package com.booksmith.manuscript.internal;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ChapterRepository extends JpaRepository<Chapter, UUID> {

    Optional<Chapter> findByIdAndDeletedAtIsNull(UUID id);

    List<Chapter> findAllByBookIdAndDeletedAtIsNullOrderByPositionAsc(UUID bookId);

    @Query("select coalesce(max(c.position), 0) from Chapter c where c.bookId = :bookId and c.deletedAt is null")
    int maxPosition(UUID bookId);

    @Query("""
            select new com.booksmith.manuscript.internal.BookStats(c.bookId, count(c), coalesce(sum(c.wordCount), 0))
            from Chapter c
            where c.bookId in :bookIds and c.deletedAt is null
            group by c.bookId
            """)
    List<BookStats> statsFor(Collection<UUID> bookIds);

    /** Marca ou desmarca o capítulo como concluído sem mudar a versão (o editor aberto continua salvando). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update manuscript.chapters set completed_at = :at where id = :id", nativeQuery = true)
    int setCompletedAt(UUID id, Instant at);

    /** A forma do poema, sem mudar a versão (o editor aberto continua salvando). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update manuscript.chapters set form = :form where id = :id", nativeQuery = true)
    int setForm(UUID id, String form);

    /** O plano do capítulo, sem mudar a versão (o editor aberto continua salvando). */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update manuscript.chapters set plan = :plan where id = :id", nativeQuery = true)
    int setPlan(UUID id, String plan);

    /** Há capítulo concluído no livro (a capa com IA abre). */
    boolean existsByBookIdAndDeletedAtIsNullAndCompletedAtIsNotNull(UUID bookId);

    /** Há capítulo com pelo menos {@code words} palavras no livro (a capa com IA abre). */
    boolean existsByBookIdAndDeletedAtIsNullAndWordCountGreaterThanEqual(UUID bookId, int words);

    /** O livro já tem do que fazer a capa com IA: um capítulo concluído ou com pelo menos {@code minWords} palavras. */
    default boolean hasWrittenChapter(UUID bookId, int minWords) {
        return existsByBookIdAndDeletedAtIsNullAndCompletedAtIsNotNull(bookId)
                || existsByBookIdAndDeletedAtIsNullAndWordCountGreaterThanEqual(bookId, minWords);
    }

    // ===== Lixeira =====

    /** Capítulos excluídos individualmente, de livros que ainda estão ativos. */
    @Query("""
            select new com.booksmith.manuscript.internal.TrashedChapter(
                c.id, c.title, c.wordCount, b.id, b.title, c.deletedAt)
            from Chapter c, Book b
            where c.bookId = b.id and b.ownerId = :ownerId and b.deletedAt is null
              and c.deletedAt > :cutoff
            order by c.deletedAt desc
            """)
    List<TrashedChapter> findTrashed(UUID ownerId, Instant cutoff);

    Optional<Chapter> findByIdAndDeletedAtAfter(UUID id, Instant cutoff);

    @Modifying
    @Query("""
            delete from Chapter c
            where c.deletedAt < :cutoff
               or c.bookId in (select b.id from Book b where b.deletedAt < :cutoff)
            """)
    int purgeDeletedBefore(Instant cutoff);
}
