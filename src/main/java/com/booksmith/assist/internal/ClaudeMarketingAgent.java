package com.booksmith.assist.internal;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicException;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.ThinkingConfigAdaptive;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.UserLocation;
import com.anthropic.models.messages.WebSearchTool20260209;
import com.booksmith.assist.api.MarketingAgent;
import com.booksmith.common.costs.ClaudePrices;
import com.booksmith.common.costs.CostLedger;
import com.booksmith.common.error.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * O agente de marketing pela API do Claude, no modelo mais preciso (Sonnet): ferramentas do marketing (cada uma só
 * registra uma proposta) e a busca na internet do próprio Claude, com no máximo {@code webSearches} buscas por
 * resposta. Roda na vez da fila lenta (uma resposta por autor de cada vez). O custo vai para o livro-caixa: tokens e
 * buscas. Sem a chave da Anthropic, fica desligado.
 */
@Slf4j
@Component
class ClaudeMarketingAgent implements MarketingAgent {

    static final String KIND = "marketing-agent";
    static final String TOOL_RECORDED = "Proposta registrada. O autor vê um botão para aceitar ou dispensar; não repita "
            + "a proposta no texto, só diga em uma frase o que propôs.";
    private static final long MAX_TOKENS = 16_000L;
    private static final int MAX_SOURCES = 12;

    private final AnthropicClient client;
    private final String model;
    private final CostLedger ledger;
    private final AiQueue queue;

    ClaudeMarketingAgent(AiProperties properties, CostLedger ledger, AiQueue queue) {
        this.ledger = ledger;
        this.queue = queue;
        AiProperties.Anthropic config = properties.anthropic();
        boolean on = "anthropic".equalsIgnoreCase(properties.provider()) && config != null
                && config.apiKey() != null && !config.apiKey().isBlank();
        if (on) {
            var builder = AnthropicOkHttpClient.builder().apiKey(config.apiKey());
            if (config.baseUrl() != null && !config.baseUrl().isBlank()) {
                builder.baseUrl(config.baseUrl());
            }
            this.client = builder.build();
            this.model = config.preciseModelOrDefault();
        } else {
            this.client = null;
            this.model = "";
        }
    }

    @Override
    public boolean enabled() {
        return client != null;
    }

    @Override
    public Reply reply(UUID ownerId, String system, List<Turn> history, List<ToolSpec> tools, int webSearches) {
        if (!enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_disabled",
                    "As sugestões de IA estão desligadas neste servidor.");
        }
        return queue.run(ownerId, KIND, () -> loop(ownerId, params(model, system, history, tools, webSearches)));
    }

    private Reply loop(UUID ownerId, MessageCreateParams.Builder params) {
        StringBuilder text = new StringBuilder();
        StringBuilder everything = new StringBuilder();
        List<Call> calls = new ArrayList<>();
        Map<String, Source> sources = new LinkedHashMap<>();
        int searches = 0;
        try {
            for (int round = 0; round < MAX_ROUNDS; round++) {
                Message message = client.messages().create(params.build());
                searches += charge(ownerId, message);
                if (message.stopReason().map(StopReason.REFUSAL::equals).orElse(false)) {
                    throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "ai_refused",
                            "A IA não quis responder a este pedido. Tente com outras palavras.");
                }
                List<ContentBlockParam> results = new ArrayList<>();
                append(text, answerText(message.content()));
                message.content().forEach(b -> b.text().ifPresent(t -> append(everything, t.text())));
                for (ContentBlock block : message.content()) {
                    block.webSearchToolResult().flatMap(r -> r.content().resultBlocks()).ifPresent(found -> found
                            .forEach(s -> {
                                if (sources.size() < MAX_SOURCES && s.url() != null && s.url().startsWith("https://")) {
                                    sources.putIfAbsent(s.url(), new Source(s.title(), s.url()));
                                }
                            }));
                    block.toolUse().ifPresent(use -> {
                        calls.add(new Call(use.name(), input(use._input())));
                        results.add(ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                                .toolUseId(use.id()).content(TOOL_RECORDED).build()));
                    });
                }
                StopReason stop = message.stopReason().orElse(StopReason.END_TURN);
                if (StopReason.TOOL_USE.equals(stop) && !results.isEmpty()) {
                    params.addMessage(message);
                    params.addUserMessageOfContentBlockParams(results);
                } else if (StopReason.PAUSE_TURN.equals(stop)) {
                    // A busca do servidor parou no meio: manda de volta para continuar
                    params.addMessage(message);
                } else {
                    break;
                }
            }
        } catch (com.anthropic.errors.RateLimitException e) {
            log.warn("API do Claude recusou o agente de marketing por limite da conta: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, AiQueue.PROVIDER_LIMIT,
                    "A IA está muito procurada agora. Tente de novo em um minuto.").causedBy(e);
        } catch (AnthropicException e) {
            log.warn("API do Claude falhou no agente de marketing: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_unavailable",
                    "A IA está indisponível agora. Tente de novo em instantes.").causedBy(e);
        }
        // Só narração (raro): melhor mostrar tudo do que uma resposta vazia
        String answer = text.isEmpty() ? everything.toString() : text.toString();
        return new Reply(answer.strip(), List.copyOf(calls), List.copyOf(sources.values()), searches);
    }

    /**
     * O pedido: instruções, a conversa (começa e termina no autor; falas seguidas do mesmo lado viram uma), as
     * ferramentas e, com {@code webSearches > 0}, a busca na internet localizada no Brasil. O cache automático guarda
     * o começo do pedido (ferramentas, instruções, livro e conversa até a última fala): as voltas das ferramentas e a
     * próxima mensagem do autor leem do cache, a 10% do preço da entrada.
     */
    static MessageCreateParams.Builder params(String model, String system, List<Turn> history, List<ToolSpec> tools,
                                              int webSearches) {
        var builder = MessageCreateParams.builder().model(model).maxTokens(MAX_TOKENS)
                .system(AnswerLanguage.adapt(system))
                .thinking(ThinkingConfigAdaptive.builder().build())
                .cacheControl(CacheControlEphemeral.builder().build());
        for (Turn turn : normalized(history)) {
            if (turn.fromAuthor()) {
                builder.addUserMessage(turn.text());
            } else {
                builder.addAssistantMessage(turn.text());
            }
        }
        for (ToolSpec spec : tools) {
            var properties = Tool.InputSchema.Properties.builder();
            spec.properties().forEach((name, schema) -> properties.putAdditionalProperty(name, JsonValue.from(schema)));
            builder.addTool(Tool.builder().name(spec.name()).description(spec.description())
                    .inputSchema(Tool.InputSchema.builder().properties(properties.build()).required(spec.required())
                            .build())
                    .build());
        }
        if (webSearches > 0) {
            builder.addTool(WebSearchTool20260209.builder().maxUses(webSearches)
                    .userLocation(UserLocation.builder().country("BR").timezone("America/Sao_Paulo").build())
                    .build());
        }
        if (ClaudeIdeas.supportsFallback(model)) {
            builder.putAdditionalHeader("anthropic-beta", ClaudeIdeas.FALLBACK_BETA)
                    .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
        }
        return builder;
    }

    /** A conversa no formato da API: sem falas vazias, lados alternados, começando e terminando no autor. */
    static List<Turn> normalized(List<Turn> history) {
        List<Turn> out = new ArrayList<>();
        for (Turn turn : history) {
            if (turn == null || turn.text() == null || turn.text().isBlank()) {
                continue;
            }
            if (!out.isEmpty() && out.getLast().fromAuthor() == turn.fromAuthor()) {
                Turn last = out.removeLast();
                out.add(new Turn(last.fromAuthor(), last.text() + "\n\n" + turn.text()));
            } else {
                out.add(turn);
            }
        }
        if (out.isEmpty() || !out.getFirst().fromAuthor()) {
            out.addFirst(new Turn(true, "(Começo da conversa sobre a divulgação do livro.)"));
        }
        if (!out.getLast().fromAuthor()) {
            out.add(new Turn(true, "Continue."));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> input(JsonValue value) {
        try {
            Map<String, Object> map = value.convert(Map.class);
            return map == null ? Map.of() : map;
        } catch (RuntimeException e) {
            log.warn("Entrada de ferramenta que não é um objeto: {}", e.getMessage());
            return Map.of();
        }
    }

    /**
     * O texto para o autor: o que vem antes de uma busca ("Vou pesquisar...", rascunhos do filtro da busca) é narração
     * e sai; o que vem antes de uma proposta ou no fim da resposta fica.
     */
    static String answerText(List<ContentBlock> content) {
        StringBuilder kept = new StringBuilder();
        StringBuilder pending = new StringBuilder();
        for (ContentBlock block : content) {
            if (block.isText()) {
                append(pending, block.asText().text());
            } else if (block.isToolUse()) {
                append(kept, pending.toString());
                pending.setLength(0);
            } else if (!block.isThinking() && !block.isRedactedThinking()) {
                pending.setLength(0);
            }
        }
        append(kept, pending.toString());
        return kept.toString();
    }

    private static void append(StringBuilder text, String part) {
        if (part == null || part.isBlank()) {
            return;
        }
        if (!text.isEmpty()) {
            text.append("\n\n");
        }
        text.append(part.strip());
    }

    /** Tokens e buscas no livro-caixa; devolve quantas buscas a rodada fez. */
    private int charge(UUID ownerId, Message message) {
        var usage = message.usage();
        String answeredBy = message.model().asString();
        long cacheRead = usage.cacheReadInputTokens().orElse(0L);
        long cacheWrite = usage.cacheCreationInputTokens().orElse(0L);
        int searches = (int) usage.serverToolUse().map(s -> s.webSearchRequests()).orElse(0L).longValue();
        log.info("Claude {} (agente de marketing): {} tokens de entrada, {} de saída, {} buscas", answeredBy,
                usage.inputTokens(), usage.outputTokens(), searches);
        if (ledger != null) {
            double usd = ClaudePrices.usd(answeredBy, usage.inputTokens(), usage.outputTokens(), cacheRead, cacheWrite);
            ledger.record("anthropic", answeredBy, KIND, ownerId,
                    usage.inputTokens() + usage.outputTokens() + cacheRead + cacheWrite, "tokens", usd, false);
            if (searches > 0) {
                ledger.record("anthropic", "web-search", KIND, ownerId, searches, "buscas",
                        searches * ClaudePrices.WEB_SEARCH_USD, false);
            }
        }
        return searches;
    }
}
