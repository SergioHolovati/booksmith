package com.booksmith.assist.internal;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicException;
import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StructuredOutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.StructuredMessageCreateParams;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ThinkingConfigAdaptive;
import com.booksmith.common.error.ApiException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;

/**
 * A API do Claude (Anthropic), pelo SDK oficial, com saída estruturada: a resposta já vem como
 * {@link IdeaList}. Ligada com {@code booksmith.ai.provider=anthropic} e {@code ANTHROPIC_API_KEY}; os dados que
 * entram no pedido saem do computador. Se o modelo recusar o pedido, a API tenta de novo num modelo reserva
 * escolhido pelo servidor ({@code fallbacks: "default"}).
 */
@Slf4j
class ClaudeIdeas implements IdeaModel {

    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

    private final AnthropicClient client;
    private final String model;
    private final String scriptModel;
    /** O esforço do roteiro: alto no modelo do roteiro; nenhum no básico (o Haiku vai como no dia a dia). */
    private final OutputConfig.Effort scriptEffort;
    /** O modelo mais preciso (Sonnet) dos planos pagos; o mesmo de {@code model} se não houver. */
    private final String preciseModel;
    /** Onde vai o custo de cada chamada (null nos testes). */
    private final com.booksmith.common.costs.CostLedger ledger;

    ClaudeIdeas(AiProperties.Anthropic config) {
        this(config, null);
    }

    ClaudeIdeas(AiProperties.Anthropic config, com.booksmith.common.costs.CostLedger ledger) {
        this.ledger = ledger;
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            throw new IllegalStateException("booksmith.ai.provider=anthropic exige ANTHROPIC_API_KEY");
        }
        var client = AnthropicOkHttpClient.builder().apiKey(config.apiKey());
        if (config.baseUrl() != null && !config.baseUrl().isBlank()) {
            client.baseUrl(config.baseUrl());
        }
        this.client = client.build();
        this.model = config.model();
        this.scriptModel = config.scriptModelOrDefault();
        this.scriptEffort = OutputConfig.Effort.HIGH;
        this.preciseModel = config.preciseModelOrDefault();
    }

    /** A mesma conexão, com outro modelo do dia a dia. */
    private ClaudeIdeas(ClaudeIdeas base, String model) {
        this.client = base.client;
        this.ledger = base.ledger;
        this.model = model;
        this.scriptModel = base.scriptModel;
        this.scriptEffort = base.scriptEffort;
        this.preciseModel = model;
    }

    /** A mesma conexão, com o roteiro da novela no modelo do dia a dia (o básico, do plano Grátis). */
    private ClaudeIdeas(ClaudeIdeas base) {
        this.client = base.client;
        this.ledger = base.ledger;
        this.model = base.model;
        this.scriptModel = base.model;
        this.scriptEffort = null;
        this.preciseModel = base.preciseModel;
    }

    @Override
    public IdeaModel basicScript() {
        return scriptModel.equals(model) && scriptEffort == null ? this : new ClaudeIdeas(this);
    }

    @Override
    public IdeaModel precise() {
        return preciseModel.equals(model) ? this : new ClaudeIdeas(this, preciseModel);
    }

    @Override
    public String provider() {
        return "anthropic";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public boolean local() {
        return false;
    }

    @Override
    public List<Idea> ideas(Prompt prompt) {
        List<Idea> ideas = new ArrayList<>();
        ask(prompt, IdeaList.class).forEach(list -> ideas.addAll(list.suggestions()));
        return ideas;
    }

    @Override
    public List<Finding> findings(Prompt prompt) {
        List<Finding> findings = new ArrayList<>();
        // Pensando, a resposta precisa de espaço para o raciocínio e para a lista
        boolean think = prompt.think() && supportsAdaptiveThinking(model);
        ask(prompt, FindingList.class, model, think ? 32_000L : 16_000L, think ? OutputConfig.Effort.MEDIUM : null)
                .forEach(list -> findings.addAll(list.findings()));
        return findings;
    }

    /** O raciocínio adaptativo é dos modelos novos; o Haiku segue sem ele. */
    static boolean supportsAdaptiveThinking(String model) {
        return !model.contains("haiku");
    }

    /**
     * O modelo reserva do servidor ({@code fallbacks}) só existe para Opus 5.5, Sonnet 5.5 e Fable; o Haiku
     * recusaria o pedido inteiro com esse campo.
     */
    static boolean supportsFallback(String model) {
        return model.startsWith("claude-opus-5-5") || model.startsWith("claude-sonnet-5-5")
                || model.startsWith("claude-fable-");
    }

    @Override
    public List<Rating> ratings(Prompt prompt) {
        List<Rating> ratings = new ArrayList<>();
        ask(prompt, RatingList.class).forEach(list -> ratings.addAll(list.chapters()));
        return ratings;
    }

    @Override
    public List<FoundCharacter> characters(Prompt prompt) {
        List<FoundCharacter> found = new ArrayList<>();
        ask(prompt, CharacterList.class).forEach(list -> found.addAll(list.characters()));
        return found;
    }

    @Override
    public List<ScriptEpisode> script(Prompt prompt) {
        List<ScriptEpisode> episodes = new ArrayList<>();
        careful(prompt, Script.class).forEach(s -> episodes.addAll(s.episodes()));
        return episodes;
    }

    @Override
    public List<ScreenplayEpisode> screenplay(Prompt prompt) {
        List<ScreenplayEpisode> episodes = new ArrayList<>();
        careful(prompt, Screenplay.class).forEach(s -> episodes.addAll(s.episodes()));
        return episodes;
    }

    @Override
    public List<Rewritten> rewrite(Prompt prompt) {
        List<Rewritten> paragraphs = new ArrayList<>();
        ask(prompt, RewriteList.class).forEach(list -> paragraphs.addAll(list.paragraphs()));
        return paragraphs;
    }

    /** O capítulo inteiro volta na resposta: espaço para um capítulo longo (~60 mil caracteres). */
    @Override
    public ChapterDraft rewriteChapter(Prompt prompt) {
        return ask(prompt, ChapterDraft.class, model, 32_000L, null).stream().findFirst()
                .orElse(new ChapterDraft(List.of(), ""));
    }

    @Override
    public com.booksmith.assist.api.BookMarketing.Kit brandKit(Prompt prompt) {
        return ask(prompt, com.booksmith.assist.api.BookMarketing.Kit.class, model, 8_000L, null).stream().findFirst()
                .orElse(null);
    }

    @Override
    public com.booksmith.assist.api.BookMarketing.LaunchTexts launchTexts(Prompt prompt) {
        return ask(prompt, com.booksmith.assist.api.BookMarketing.LaunchTexts.class, model, 10_000L, null).stream()
                .findFirst().orElse(null);
    }

    @Override
    public PostPlan postPlan(Prompt prompt) {
        return ask(prompt, PostPlan.class, model, 12_000L, null).stream().findFirst()
                .orElse(new PostPlan(List.of()));
    }

    @Override
    public Skeleton skeleton(Prompt prompt) {
        return ask(prompt, Skeleton.class, model, 24_000L, null).stream().findFirst()
                .orElse(new Skeleton(List.of(), ""));
    }

    @Override
    public List<FoundMoment> moments(Prompt prompt) {
        List<FoundMoment> moments = new ArrayList<>();
        careful(prompt, MomentList.class).forEach(m -> moments.addAll(m.moments()));
        return moments;
    }

    /** O modelo mais preciso, pensando antes: desenhar coordenadas pede mais raciocínio que texto. */
    @Override
    public List<OrnamentIdea> ornaments(Prompt prompt) {
        List<OrnamentIdea> designs = new ArrayList<>();
        ask(prompt.thinking(), OrnamentIdeaList.class, preciseModel, 16_000L, null)
                .forEach(list -> designs.addAll(list.designs() == null ? List.of() : list.designs()));
        return designs;
    }

    @Override
    public List<FoundWorldItem> world(Prompt prompt) {
        List<FoundWorldItem> items = new ArrayList<>();
        ask(prompt, WorldList.class).forEach(w -> items.addAll(w.items()));
        return items;
    }

    @Override
    public List<FoundEvent> timeline(Prompt prompt) {
        List<FoundEvent> events = new ArrayList<>();
        ask(prompt, TimelineList.class).forEach(t -> events.addAll(t.events()));
        return events;
    }

    @Override
    public Transcript transcribe(Prompt prompt, List<Photo> photos) {
        return ask(prompt, Transcript.class, model, 16_000L, null, photos).stream().findFirst()
                .orElse(new Transcript("", List.of()));
    }

    @Override
    public Answer answer(Prompt prompt) {
        return ask(prompt, Answer.class).stream().findFirst().orElse(new Answer("", List.of()));
    }

    /** Resposta curta: só a ação e os números dos capítulos. */
    @Override
    public VoiceAction voiceCommand(Prompt prompt) {
        return ask(prompt, VoiceAction.class, model, 1_000L, null).stream().findFirst()
                .orElse(new VoiceAction("unknown", null, null));
    }

    /** Um pedido com saída estruturada no formato {@code type}; devolve cada bloco de texto já convertido. */
    private <T> List<T> ask(Prompt prompt, Class<T> type) {
        return ask(prompt, type, model, 16_000L, null);
    }

    /**
     * O roteiro e os momentos da novela: o modelo mais preciso, pensando com esforço alto. Um personagem trocado na
     * cena vira um quadro e um vídeo errados, que custam bem mais que o pedido.
     */
    private <T> List<T> careful(Prompt prompt, Class<T> type) {
        return ask(prompt, type, scriptModel, 32_000L, scriptEffort);
    }

    private <T> List<T> ask(Prompt prompt, Class<T> type, String modelName, long maxTokens, OutputConfig.Effort effort) {
        return ask(prompt, type, modelName, maxTokens, effort, List.of());
    }

    /** {@code photos}: imagens que vão antes do pedido, na mesma mensagem (vazio = só texto). */
    private <T> List<T> ask(Prompt prompt, Class<T> type, String modelName, long maxTokens, OutputConfig.Effort effort,
                            List<Photo> photos) {
        var builder = MessageCreateParams.builder()
                .model(modelName)
                .maxTokens(maxTokens)
                .system(AnswerLanguage.adapt(prompt.system()));
        String user = prompt.user();
        int cut = Math.min(prompt.cacheUpTo(), user.length());
        if (photos.isEmpty() && cut > 0) {
            // O começo (material e capítulo) se repete nas revisões do mesmo capítulo: vai para o cache, e só a
            // tarefa, no fim, muda de um pedido para o outro
            builder.addUserMessageOfContentBlockParams(List.of(
                    ContentBlockParam.ofText(TextBlockParam.builder().text(user.substring(0, cut))
                            .cacheControl(CacheControlEphemeral.builder().build()).build()),
                    ContentBlockParam.ofText(TextBlockParam.builder().text(user.substring(cut)).build())));
        } else if (photos.isEmpty()) {
            builder.addUserMessage(user);
        } else {
            List<ContentBlockParam> blocks = new ArrayList<>();
            for (Photo photo : photos) {
                blocks.add(ContentBlockParam.ofImage(Base64ImageSource.builder()
                        .data(java.util.Base64.getEncoder().encodeToString(photo.data()))
                        .mediaType(Base64ImageSource.MediaType.of(photo.mediaType()))
                        .build()));
            }
            blocks.add(ContentBlockParam.ofText(prompt.user()));
            builder.addUserMessageOfContentBlockParams(blocks);
        }
        if (supportsFallback(modelName)) {
            builder.putAdditionalHeader("anthropic-beta", FALLBACK_BETA)
                    .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"));
        }
        if (prompt.think() && supportsAdaptiveThinking(modelName)) {
            builder.thinking(ThinkingConfigAdaptive.builder().build());
        }
        var output = StructuredOutputConfig.<T>builder().format(type);
        if (effort != null) {
            output.effort(effort);
        }
        StructuredMessageCreateParams<T> params = builder.outputConfig(type).outputConfig(output.build()).build();
        try {
            var message = client.messages().create(params);
            var usage = message.usage();
            // Os tokens de cada pedido, para medir o custo real (entrada, saída com o raciocínio, cache lido)
            log.info("Claude {}: {} tokens de entrada, {} de saída, {} do cache", message.model().asString(),
                    usage.inputTokens(), usage.outputTokens(), usage.cacheReadInputTokens().orElse(0L));
            charge(message.model().asString(), kindOf(type), usage.inputTokens(), usage.outputTokens(),
                    usage.cacheReadInputTokens().orElse(0L), usage.cacheCreationInputTokens().orElse(0L));
            if (message.stopReason().map(StopReason.REFUSAL::equals).orElse(false)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "ai_refused",
                        "A IA não quis responder a este pedido. Tente com outras palavras.");
            }
            return message.content().stream()
                    .flatMap(block -> block.text().stream())
                    .map(typed -> typed.text())
                    .toList();
        } catch (com.anthropic.errors.RateLimitException e) {
            // Limite de pedidos da conta na Anthropic (o SDK já tentou de novo): a fila avisa a equipe
            log.warn("API do Claude recusou por limite da conta: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, AiQueue.PROVIDER_LIMIT,
                    "A IA está muito procurada agora. Tente de novo em um minuto.").causedBy(e);
        } catch (AnthropicException e) {
            log.warn("API do Claude falhou: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai_unavailable",
                    "A IA está indisponível agora. Tente de novo em instantes.").causedBy(e);
        }
    }

    /** O uso, pelo formato pedido: o que a aba Custos mostra. */
    static String kindOf(Class<?> type) {
        return switch (type.getSimpleName()) {
            case "IdeaList" -> "ideas";
            case "FindingList" -> "review";
            case "RewriteList" -> "rewrite";
            case "ChapterDraft" -> "rewrite-chapter";
            case "RatingList" -> "rating";
            case "CharacterList" -> "characters";
            case "Script" -> "script";
            case "Screenplay" -> "screenplay";
            case "MomentList" -> "moments";
            case "WorldList" -> "world";
            case "TimelineList" -> "timeline";
            case "Transcript" -> "transcribe";
            case "Answer" -> "ask";
            case "OrnamentIdeaList" -> "ornaments";
            default -> type.getSimpleName();
        };
    }

    /** O custo da chamada no livro-caixa, na conta de quem pediu ({@link AiCallContext}). */
    private void charge(String answeredBy, String kind, long input, long output, long cacheRead, long cacheWrite) {
        if (ledger == null) {
            return;
        }
        double usd = com.booksmith.common.costs.ClaudePrices.usd(answeredBy, input, output, cacheRead, cacheWrite);
        ledger.record("anthropic", answeredBy, kind, AiCallContext.owner(), input + output + cacheRead + cacheWrite,
                "tokens", usd, false);
    }
}
