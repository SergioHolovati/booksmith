package com.booksmith.assist.internal;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.MessageCreateParams;
import com.booksmith.assist.api.MarketingAgent.ToolSpec;
import com.booksmith.assist.api.MarketingAgent.Turn;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ClaudeMarketingAgentTest {

    @Test
    void theConversationStartsAndEndsWithTheAuthorAndAlternates() {
        List<Turn> turns = ClaudeMarketingAgent.normalized(List.of(
                new Turn(false, "Resumo da semana"), new Turn(false, "Mais um"), new Turn(true, " "),
                new Turn(true, "Oi"), new Turn(true, "Tudo bem?"), new Turn(false, "Claro")));
        assertThat(turns).extracting(Turn::fromAuthor).containsExactly(true, false, true, false, true);
        assertThat(turns.get(1).text()).isEqualTo("Resumo da semana\n\nMais um");
        assertThat(turns.get(2).text()).isEqualTo("Oi\n\nTudo bem?");
        assertThat(ClaudeMarketingAgent.normalized(List.of())).hasSize(1).first().extracting(Turn::fromAuthor)
                .isEqualTo(true);
    }

    @Test
    void theRequestCarriesTheToolsAndTheWebSearchOnlyWhenAllowed() {
        List<ToolSpec> tools = List.of(new ToolSpec("propor_data_lancamento", "Propõe a data.",
                Map.of("data", Map.of("type", "string")), List.of("data")));
        List<Turn> history = List.of(new Turn(true, "Quando lanço?"));
        MessageCreateParams with = ClaudeMarketingAgent.params("claude-sonnet-5-5", "Instruções", history, tools, 3)
                .build();
        assertThat(with.tools().orElseThrow()).hasSize(2);
        assertThat(with.tools().orElseThrow().get(1).isWebSearchTool20260209()).isTrue();
        assertThat(with.tools().orElseThrow().get(1).asWebSearchTool20260209().maxUses()).contains(3L);
        assertThat(with.messages()).hasSize(1);
        // O começo do pedido fica no cache (as voltas das ferramentas e a próxima mensagem pagam 10% da entrada)
        assertThat(with.cacheControl()).isPresent();

        MessageCreateParams without = ClaudeMarketingAgent.params("claude-haiku-5-5", "Instruções", history, tools, 0)
                .build();
        assertThat(without.tools().orElseThrow()).hasSize(1);
        assertThat(without.tools().orElseThrow().getFirst().asTool().name()).isEqualTo("propor_data_lancamento");
    }

    @Test
    void theTextBeforeASearchIsNarrationAndLeavesTheAnswer() {
        var narration = text("Retorna string JSON; vou tratar.");
        var search = com.anthropic.models.messages.ContentBlock.ofServerToolUse(
                com.anthropic.models.messages.ServerToolUseBlock.builder().id("srv_1")
                        .caller(com.anthropic.models.messages.DirectCaller.builder().build())
                        .name(com.anthropic.models.messages.ServerToolUseBlock.Name.WEB_SEARCH)
                        .input(JsonValue.from(Map.of("query", "clube de leitura Ubatuba"))).build());
        var proposal = com.anthropic.models.messages.ContentBlock.ofToolUse(
                com.anthropic.models.messages.ToolUseBlock.builder().id("tu_1").name("propor_posts")
                        .caller(com.anthropic.models.messages.DirectCaller.builder().build())
                        .input(JsonValue.from(Map.of())).build());
        String answer = ClaudeMarketingAgent.answerText(
                List.of(narration, search, text("Achei um clube."), proposal, text("Propus 3 posts.")));
        assertThat(answer).isEqualTo("Achei um clube.\n\nPropus 3 posts.");
        assertThat(ClaudeMarketingAgent.answerText(List.of(text("Só isto.")))).isEqualTo("Só isto.");
    }

    private static com.anthropic.models.messages.ContentBlock text(String value) {
        return com.anthropic.models.messages.ContentBlock.ofText(
                com.anthropic.models.messages.TextBlock.builder().text(value).citations(List.of()).build());
    }

    @Test
    void aToolInputThatIsNotAnObjectBecomesEmpty() {
        assertThat(ClaudeMarketingAgent.input(JsonValue.from(Map.of("data", "2027-03-10")))).containsEntry("data",
                "2027-03-10");
        assertThat(ClaudeMarketingAgent.input(JsonValue.from("texto"))).isEmpty();
    }
}
