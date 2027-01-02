package com.booksmith.engagement.web;

import com.booksmith.engagement.internal.TipsService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class NewsletterUnsubscribeControllerTest {

    private final TipsService tips = mock(TipsService.class);
    private final NewsletterUnsubscribeController controller = new NewsletterUnsubscribeController(tips);

    @Test
    void openingTheLinkOnlyAsksAndThePostUnsubscribes() {
        UUID token = UUID.randomUUID();
        String page = controller.confirm(token.toString());
        assertThat(page).contains("method=\"post\"").contains(token.toString());
        verify(tips, never()).unsubscribe(any());

        assertThat(controller.unsubscribe(token.toString())).contains("Pronto");
        verify(tips).unsubscribe(token);
    }

    @Test
    void aBrokenTokenNeverReachesTheDatabaseAndGetsTheSameAnswer() {
        assertThat(controller.confirm("<script>")).contains("Link inválido").doesNotContain("<script>");
        assertThat(controller.unsubscribe("x")).contains("Pronto");
        verify(tips, never()).unsubscribe(any());
    }
}
