package com.booksmith.assist.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.Manuscripts;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;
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
class TranscriptionServiceTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID BOOK = UUID.randomUUID();
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1};

    private final AiUsage usage = mock(AiUsage.class);
    private final IdeaModel model = mock(IdeaModel.class);
    private final Manuscripts manuscripts = mock(Manuscripts.class);
    private final TranscriptionService service = new TranscriptionService(usage, manuscripts);

    @Test
    void poesiaPedeOsVersosComoEstaoEDevolveODuvidoso() {
        when(manuscripts.bookText(OWNER, BOOK))
                .thenReturn(new Manuscripts.BookText(BOOK, "Caderno", null, List.of(), "POETRY"));
        when(usage.model()).thenReturn(model);
        when(model.precise()).thenReturn(model);
        when(usage.run(eq(OWNER), eq("transcribe"), anyString(), anyString(), any(Supplier.class), any()))
                .thenAnswer(i -> ((Supplier<Object>) i.getArgument(4)).get());
        when(model.transcribe(any(), any())).thenReturn(new IdeaModel.Transcript(
                "# Farol\n\nMar de dentro\nseu barco\n", List.of("barco", " ", "barco")));

        var result = service.transcribe(OWNER, BOOK, List.of(JPEG, PNG));

        assertThat(result.text()).isEqualTo("# Farol\n\nMar de dentro\nseu barco");
        assertThat(result.doubts()).containsExactly("barco");
        ArgumentCaptor<IdeaModel.Prompt> prompt = ArgumentCaptor.forClass(IdeaModel.Prompt.class);
        ArgumentCaptor<List<IdeaModel.Photo>> photos = ArgumentCaptor.forClass(List.class);
        verify(model).transcribe(prompt.capture(), photos.capture());
        assertThat(prompt.getValue().user()).contains("POESIA").contains("2 fotos");
        assertThat(photos.getValue()).extracting(IdeaModel.Photo::mediaType).containsExactly("image/jpeg", "image/png");
    }

    @Test
    void recusaAntesDeChamarAIa() {
        assertThatThrownBy(() -> service.transcribe(OWNER, BOOK, List.of()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("transcribe_empty"));
        assertThatThrownBy(() -> service.transcribe(OWNER, BOOK,
                Collections.nCopies(TranscriptionService.MAX_PHOTOS + 1, JPEG)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("transcribe_too_many"));
        assertThatThrownBy(() -> service.transcribe(OWNER, BOOK, List.of("GIF89a".getBytes())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getCode()).isEqualTo("transcribe_not_image"));
        verify(usage, never()).run(any(), anyString(), anyString(), anyString(), any(Supplier.class), any());
    }
}
