package com.booksmith.shelf.internal;

import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShelfRulesTest {

    @Test
    void ratingsGoFromLTo18() {
        assertThat(ShelfRules.rating("14")).isEqualTo("14");
        assertThat(ShelfRules.rating("18")).isEqualTo("18");
        assertThatThrownBy(() -> ShelfRules.rating("BLOCKED"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_invalid_rating"));
        assertThatThrownBy(() -> ShelfRules.rating(null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_invalid_rating"));
    }

    @Test
    void tagsAreLowercaseUniqueAndLimited() {
        assertThat(ShelfRules.tags(List.of(" Slow Burn ", "#slow burn", "Dragões", ""))).containsExactly("slow burn", "dragões");
        assertThatThrownBy(() -> ShelfRules.tags(Collections.nCopies(11, "x").stream().map(t -> t + Math.random()).toList()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_too_many_tags"));
        assertThatThrownBy(() -> ShelfRules.tags(List.of("a".repeat(31))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_tag_too_long"));
    }

    @Test
    void warningsComeFromTheList() {
        assertThat(ShelfRules.warnings(List.of("violence", "violence", "death"))).containsExactly("violence", "death");
        assertThatThrownBy(() -> ShelfRules.warnings(List.of("<script>")))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void slugIsReadableAndAscii() {
        assertThat(ShelfRules.slugBase("O Último Dragão!")).isEqualTo("o-ultimo-dragao");
        assertThat(ShelfRules.slugBase("???")).isEqualTo("obra");
        assertThat(ShelfRules.slugBase("a".repeat(80))).hasSize(60);
    }

    @Test
    void countsWordsWithoutTheMarkup() {
        assertThat(ShelfRules.words("<p>Era uma <em>vez</em> um dragão.</p>\n<p class=\"scene-break\"></p>")).isEqualTo(5);
        assertThat(ShelfRules.words("")).isZero();
        assertThat(ShelfRules.words("<p class=\"blank\">&#160;</p><p>&nbsp;</p>")).isZero();
        assertThat(ShelfRules.chapterTitle(" ", 3)).isEqualTo("Capítulo 3");
    }

    @Test
    void commentsAreTrimmedAndLimited() {
        assertThat(ShelfRules.comment("  Amei!  ")).isEqualTo("Amei!");
        assertThatThrownBy(() -> ShelfRules.comment("   "))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_comment_empty"));
        assertThatThrownBy(() -> ShelfRules.comment("x".repeat(2001)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("shelf_comment_too_long"));
    }

    @Test
    void eachAgeReadsUpToItsRatingAndAnonymousReadsUpTo12() {
        assertThat(ShelfRules.maxRatingFor(null)).isEqualTo("12");
        assertThat(ShelfRules.maxRatingFor(13)).isEqualTo("12");
        assertThat(ShelfRules.maxRatingFor(14)).isEqualTo("14");
        assertThat(ShelfRules.maxRatingFor(15)).isEqualTo("14");
        assertThat(ShelfRules.maxRatingFor(16)).isEqualTo("16");
        assertThat(ShelfRules.maxRatingFor(40)).isEqualTo("16");
        assertThat(ShelfRules.maxRatingFor(40, true)).isEqualTo("18");
        assertThat(ShelfRules.maxRatingFor(17, true)).isEqualTo("16");
        assertThat(ShelfRules.maxRatingFor(9)).isEqualTo("L");
        assertThat(ShelfRules.ratingsUpTo("12")).containsExactly("L", "10", "12");
        assertThat(ShelfRules.allowed("14", "12")).isFalse();
        assertThat(ShelfRules.allowed("10", "12")).isTrue();
    }

    @Test
    void theAiReadsThePlainTextOfTheChapter() {
        assertThat(ShelfRatingCheck.plainText("<h2>Um</h2><p class=\"blk blk-a\">Ela &amp; ele <em>riram</em>.</p><p>Fim</p>"))
                .isEqualTo("Um\nEla & ele riram.\nFim");
    }
}
