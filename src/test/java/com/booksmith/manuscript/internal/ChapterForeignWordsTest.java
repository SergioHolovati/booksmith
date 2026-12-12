package com.booksmith.manuscript.internal;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Palavras coladas ou aceitas da IA não contam como escritas pelo autor (reescrever o capítulo inteiro pede 1000). */
class ChapterForeignWordsTest {

    @Test
    void ownWordsAreTheTotalMinusTheForeignOnes() {
        Chapter chapter = Chapter.builder().wordCount(1500).build();

        chapter.addForeignWords(600);

        assertThat(chapter.getForeignWords()).isEqualTo(600);
        assertThat(chapter.ownWords()).isEqualTo(900);
    }

    @Test
    void foreignWordsNeverPassTheTotalNorGoNegative() {
        Chapter chapter = Chapter.builder().wordCount(100).build();

        chapter.addForeignWords(-50);
        assertThat(chapter.getForeignWords()).isZero();

        chapter.addForeignWords(5_000);
        assertThat(chapter.getForeignWords()).isEqualTo(100);
        assertThat(chapter.ownWords()).isZero();
    }

    @Test
    void oldChaptersCountAsWrittenByTheAuthor() {
        assertThat(Chapter.builder().wordCount(2000).build().ownWords()).isEqualTo(2000);
    }
}
