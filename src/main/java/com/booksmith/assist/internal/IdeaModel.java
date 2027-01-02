package com.booksmith.assist.internal;

import java.util.List;

/**
 * O modelo de linguagem por trás das sugestões e da revisão. Trocar de provedor é trocar a implementação
 * (configuração), sem mexer nas telas nem nos textos de instrução.
 */
public interface IdeaModel {

    /** Nome curto do provedor ({@code anthropic} ou {@code off}). */
    String provider();

    /** O modelo usado, para o registro de uso e a tela. */
    String model();

    /** {@code true} quando o texto não sai do computador (aviso de privacidade na tela). */
    boolean local();

    /**
     * O mesmo provedor com o roteiro da novela (roteiro, cenas, momentos e mundo) no modelo do dia a dia (Haiku), para
     * o plano Grátis; os planos pagos usam o modelo do roteiro.
     */
    default IdeaModel basicScript() {
        return this;
    }

    /**
     * O mesmo provedor com o modelo mais preciso (Sonnet), para os planos pagos: furos, continuidade e reescrever o
     * capítulo inteiro. Sem modelo mais preciso configurado, ele mesmo.
     */
    default IdeaModel precise() {
        return this;
    }

    /** Pede as ideias. Falha do provedor → {@code ApiException} 503 com mensagem para o autor. */
    List<Idea> ideas(Prompt prompt);

    /** Pede os apontamentos da revisão de um trecho. Falha do provedor → {@code ApiException} 503. */
    List<Finding> findings(Prompt prompt);

    /** Responde uma pergunta do autor sobre o livro, com os trechos de origem. Falha → {@code ApiException} 503. */
    Answer answer(Prompt prompt);

    /** Classificação indicativa de capítulos (Estante). Falha → {@code ApiException} 503. */
    List<Rating> ratings(Prompt prompt);

    /**
     * A classificação de um capítulo (saída estruturada).
     *
     * @param key      o identificador do capítulo, como veio no pedido
     * @param rating   L, 10, 12, 14, 16 ou 18
     * @param warnings avisos de conteúdo, da lista do pedido
     * @param reason   o motivo em uma frase, sem citar trechos explícitos
     */
    record Rating(String key, String rating, List<String> warnings, String reason) {
    }

    /** Formato pedido ao modelo na classificação (saída estruturada). */
    record RatingList(List<Rating> chapters) {
    }

    /** Personagens do livro que ainda não têm ficha (saída estruturada). Falha → {@code ApiException} 503. */
    List<FoundCharacter> characters(Prompt prompt);

    /**
     * Um personagem achado no texto.
     *
     * @param name       o nome principal (o mais usado no texto)
     * @param aliases    outros nomes e apelidos que apareceram nos trechos (podem juntar dois candidatos)
     * @param role       protagonist, antagonist, supporting ou minor
     * @param age        a idade, se o texto disser; vazio se não
     * @param occupation a ocupação, se o texto disser; vazio se não
     * @param summary    quem é, em uma ou duas frases, só com o que está nos trechos
     * @param appearance só o que os trechos dizem da aparência, campo do formulário → valor
     */
    record FoundCharacter(String name, List<String> aliases, String role, String age, String occupation,
                          String summary, List<Trait> appearance) {
    }

    /** {@code field}: a chave do campo da aparência (eyeColor, hairColor…). */
    record Trait(String field, String value) {
    }

    record CharacterList(List<FoundCharacter> characters) {
    }

    /** O roteiro da novela em vídeo (saída estruturada). Falha → {@code ApiException} 503. */
    List<ScriptEpisode> script(Prompt prompt);

    /** Um episódio: título curto, sinopse em uma frase e as cenas de 5 segundos, na ordem. */
    record ScriptEpisode(String title, String synopsis, List<ScriptScene> scenes) {
    }

    /**
     * @param description o que a câmera mostra, um momento só
     * @param narration   a fala ou narração da cena (vira legenda)
     * @param characters  os nomes do elenco que aparecem
     * @param speaker     quem diz a narração em voz: um nome do elenco, ou vazio para o narrador (voz em off)
     * @param voice       como é a voz (ex.: "voz de menina de 8 anos", "homem grave, cansado"); vazio = a da pessoa
     */
    record ScriptScene(String description, String narration, List<String> characters, String speaker, String voice,
                       String shot, String camera, String lighting, Integer seconds) {

        ScriptScene(String description, String narration, List<String> characters, String speaker, String voice,
                    String shot, String camera, String lighting) {
            this(description, narration, characters, speaker, voice, shot, camera, lighting, null);
        }

        ScriptScene(String description, String narration, List<String> characters) {
            this(description, narration, characters, null, null);
        }

        ScriptScene(String description, String narration, List<String> characters, String speaker, String voice) {
            this(description, narration, characters, speaker, voice, null, null, null);
        }
    }

    record Script(List<ScriptEpisode> episodes) {
    }

    /** O roteiro em texto de cada episódio, a etapa antes das cenas (saída estruturada). Falha → 503. */
    List<ScreenplayEpisode> screenplay(Prompt prompt);

    /** Um episódio: título, sinopse em uma frase e o roteiro em texto (lugares, ação, falas, gancho). */
    record ScreenplayEpisode(String title, String synopsis, String screenplay) {
    }

    record Screenplay(List<ScreenplayEpisode> episodes) {
    }

    /**
     * "Melhorar o capítulo": os parágrafos que a IA reescreveu, melhorando a escrita sem mudar a história (saída
     * estruturada). O autor aprova um por um. Falha → {@code ApiException} 503.
     */
    List<Rewritten> rewrite(Prompt prompt);

    /**
     * @param paragraph o número do parágrafo, como veio no pedido ("[3]")
     * @param text      o parágrafo inteiro, reescrito
     * @param why       em poucas palavras, o que melhorou
     */
    record Rewritten(int paragraph, String text, String why) {
    }

    record RewriteList(List<Rewritten> paragraphs) {
    }

    /**
     * "Reescrever o capítulo inteiro": o capítulo novo, parágrafo por parágrafo, no tom e com o que o autor pediu
     * (saída estruturada). O autor compara lado a lado e aceita ou não. Falha → {@code ApiException} 503.
     */
    ChapterDraft rewriteChapter(Prompt prompt);

    /**
     * "Montar o esqueleto": os capítulos do livro, cada um com título e o que acontece nele (saída estruturada), a
     * partir da premissa e do que o livro já tem. Nada é criado: o autor revisa e escolhe. Falha → 503.
     */
    Skeleton skeleton(Prompt prompt);

    /**
     * Comando por voz em frase livre ("lê pra mim os dois últimos capítulos"): uma ação de uma lista fechada e os
     * capítulos (números, começando em 1). Nada é executado no servidor: o app confere e faz. Falha → 503.
     */
    VoiceAction voiceCommand(Prompt prompt);

    /**
     * @param action read, stop, pause, resume, next, previous, open ou unknown
     * @param from   primeiro capítulo (1 = o primeiro do livro); null quando a ação não usa capítulo
     * @param to     último capítulo, inclusive; null = só {@code from}
     */
    record VoiceAction(String action, Integer from, Integer to) {
    }

    /** O kit da marca do livro (saída estruturada). Falha → {@code ApiException} 503. */
    com.booksmith.assist.api.BookMarketing.Kit brandKit(Prompt prompt);

    /** Os posts do calendário (saída estruturada). Falha → {@code ApiException} 503. */
    PostPlan postPlan(Prompt prompt);

    record PostPlan(List<com.booksmith.assist.api.BookMarketing.Post> posts) {
    }

    /** Os textos do lançamento do livro (saída estruturada). Falha → {@code ApiException} 503. */
    com.booksmith.assist.api.BookMarketing.LaunchTexts launchTexts(Prompt prompt);

    /** {@code plan}: o que acontece no capítulo, em 2 a 4 frases. */
    record PlannedChapter(String title, String plan) {
    }

    /** {@code note}: em uma ou duas frases, a lógica da estrutura (onde ficam a virada, o clímax…). */
    record Skeleton(List<PlannedChapter> chapters, String note) {
    }

    /**
     * @param paragraphs o capítulo inteiro reescrito, um parágrafo por item, na ordem
     * @param summary    em duas ou três frases, o que mudou (tom, o que entrou e onde)
     */
    record ChapterDraft(List<String> paragraphs, String summary) {
    }

    /** Os momentos do livro que rendem cena na novela (saída estruturada). Falha → {@code ApiException} 503. */
    List<FoundMoment> moments(Prompt prompt);

    /** Ornamentos de canto com o tema do livro (01/01/2027): cada um em traços, conferidos depois. */
    List<OrnamentIdea> ornaments(Prompt prompt);

    /** Um ornamento proposto: nome curto, o motivo e os traços da metade de cima do canto. */
    record OrnamentIdea(String name, String motif, List<com.booksmith.manuscript.api.OrnamentDrawing.Stroke> strokes) {
    }

    record OrnamentIdeaList(List<OrnamentIdea> designs) {
    }

    /**
     * @param chapter    o número do capítulo (como no material: "Capítulo N")
     * @param excerpt    um trecho curto do livro, copiado, que mostra o momento
     * @param characters os nomes do elenco que aparecem
     */
    record FoundMoment(int chapter, String title, String summary, String excerpt, List<String> characters) {
    }

    record MomentList(List<FoundMoment> moments) {
    }

    /** Os cenários e objetos que se repetem no roteiro da novela (saída estruturada). Falha → {@code ApiException} 503. */
    List<FoundWorldItem> world(Prompt prompt);

    /**
     * @param kind        {@code location} (cenário) ou {@code prop} (objeto)
     * @param description como ele é, para desenhar a folha (sem gente)
     * @param scenes      os números das cenas em que aparece (como no material: "Cena N")
     */
    record FoundWorldItem(String kind, String name, String description, List<Integer> scenes) {
    }

    record WorldList(List<FoundWorldItem> items) {
    }

    /** Os acontecimentos do livro para a linha do tempo (saída estruturada). Falha → {@code ApiException} 503. */
    List<FoundEvent> timeline(Prompt prompt);

    /**
     * @param chapter    o número do capítulo (como no material: "Capítulo N")
     * @param when       quando acontece, como o texto diz ("na manhã seguinte", "Ano 312"); vazio se não diz
     * @param characters os nomes (da lista de personagens) de quem participa
     * @param place      o nome do lugar (da lista de lugares) ou vazio
     */
    record FoundEvent(int chapter, String title, String when, String description, List<String> characters,
                      String place) {
    }

    record TimelineList(List<FoundEvent> events) {
    }

    /**
     * O texto das fotos (páginas de caderno, folhas impressas), na ordem das fotos (saída estruturada). Falha →
     * {@code ApiException} 503.
     */
    Transcript transcribe(Prompt prompt, List<Photo> photos);

    /** Uma foto: JPEG ou PNG ({@code mediaType} image/jpeg ou image/png), já reduzida pelo app. */
    record Photo(byte[] data, String mediaType) {
    }

    /**
     * @param text   o texto em Markdown: {@code #} para o título de cada poema ou capítulo, uma linha por verso e linha
     *               em branco entre estrofes ou parágrafos
     * @param doubts trechos que a IA não conseguiu ler com certeza (como aparecem no texto)
     */
    record Transcript(String text, List<String> doubts) {
    }

    /**
     * Instrução fixa ({@code system}), o pedido com os dados do autor ({@code user}) e a temperatura para o
     * modelo local (baixa na revisão, para não inventar; o Claude usa a dele).
     */
    /**
     * @param cacheUpTo os primeiros caracteres de {@code user} que se repetem entre pedidos (o material do livro e o
     *                  capítulo, iguais nas revisões de história): vão num bloco marcado para o cache do provedor.
     *                  0 = sem cache
     * @param think     pensar antes de responder (raciocínio adaptativo), nas revisões precisas
     */
    record Prompt(String system, String user, double temperature, int cacheUpTo, boolean think) {

        public Prompt(String system, String user, double temperature) {
            this(system, user, temperature, 0, false);
        }

        public Prompt(String system, String user) {
            this(system, user, 0.6);
        }

        /** O mesmo pedido, pensando antes de responder. */
        Prompt thinking() {
            return new Prompt(system, user, temperature, cacheUpTo, true);
        }
    }

    record Idea(String title, String text) {
    }

    /** Formato pedido ao modelo nas sugestões (saída estruturada). */
    record IdeaList(List<Idea> suggestions) {
    }

    /**
     * Um apontamento da revisão.
     *
     * @param quote      o trecho exato do texto ao qual se refere (pode ficar vazio, no capítulo inteiro)
     * @param evidence   nas revisões de história, o trecho exato do material (outro capítulo, ficha, nota) que
     *                   sustenta o apontamento; vem antes do problema para a IA achar a prova antes de concluir. O
     *                   servidor confere se ele existe; vazio nas outras revisões
     * @param problem    o que está errado ou poderia melhorar
     * @param suggestion na ortografia, como fica corrigido; nos outros, o que o autor pode conferir ou mudar
     */
    record Finding(String quote, String evidence, String problem, String suggestion) {

        public Finding(String quote, String problem, String suggestion) {
            this(quote, "", problem, suggestion);
        }
    }

    /** Formato pedido ao modelo na revisão (saída estruturada). */
    record FindingList(List<Finding> findings) {
    }

    /**
     * Resposta a "Pergunte ao seu livro" (saída estruturada).
     *
     * @param answer  a resposta, curta, só com o que está no material
     * @param sources os trechos do texto que sustentam a resposta
     */
    record Answer(String answer, List<Source> sources) {
    }

    /**
     * @param chapter o número do capítulo de onde veio o trecho
     * @param quote   o trecho copiado do texto, palavra por palavra
     */
    record Source(int chapter, String quote) {
    }
}
