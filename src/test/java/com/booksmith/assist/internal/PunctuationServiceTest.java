package com.booksmith.assist.internal;

import com.booksmith.assist.internal.IdeaModel.Rewritten;
import com.booksmith.common.error.ApiException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class PunctuationServiceTest {

    private static final UUID OWNER = UUID.randomUUID();
    private final AiUsage usage = mock(AiUsage.class);
    private final IdeaModel model = mock(IdeaModel.class);
    private final PunctuationService service = new PunctuationService(usage);

    @Test
    void keepsOnlyParagraphsWhereJustPunctuationChanged() {
        when(usage.model()).thenReturn(model);
        when(usage.run(eq(OWNER), anyString(), anyString(), anyString(), any(Supplier.class), any()))
                .thenAnswer(i -> ((Supplier<Object>) i.getArgument(4)).get());
        when(model.rewrite(any())).thenReturn(List.of(
                new Rewritten(1, "Lia subiu a escada, devagar. Viu o mar.", "vírgula e ponto"),
                new Rewritten(2, "Tomás saiu correndo pela praia.", "trocou palavra"),
                new Rewritten(7, "fora do material", "")));

        var result = service.punctuate(OWNER, List.of("lia subiu a escada devagar viu o mar", "tomás saiu correndo"));

        assertThat(result.paragraphs()).containsExactly(new PunctuationService.Fixed(0, "Lia subiu a escada, devagar. Viu o mar."));
    }

    @Test
    void emptyOrTooLongIsRefusedWithoutCallingTheAi() {
        assertThatThrownBy(() -> service.punctuate(OWNER, List.of(" ", "")))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("punctuate_empty"));
        assertThatThrownBy(() -> service.punctuate(OWNER, List.of("a".repeat(PunctuationService.MAX_CHARS + 1))))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("punctuate_too_long"));
        verify(usage, never()).run(any(), anyString(), anyString(), anyString(), any(Supplier.class), any());
    }

    @Test
    void sameWordsIgnoresPunctuationAndCase() {
        assertThat(PunctuationService.sameWords("ela disse oi tudo bem", "Ela disse: — Oi, tudo bem?")).isTrue();
        assertThat(PunctuationService.sameWords("ela disse oi", "Ela falou: oi.")).isFalse();
    }
}
