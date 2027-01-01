package com.booksmith.assist.api;

import java.util.List;
import java.util.UUID;

/**
 * Marketing do livro (29/12/2026): a IA lê o livro e monta o kit da marca (o que diz quem é o livro em poucas
 * palavras) e, a partir do kit, um calendário de posts para as redes. Nada é publicado aqui: o autor edita e posta.
 * Cada pedido gasta um uso de IA.
 */
public interface BookMarketing {

    int MAX_HOOKS = 5;
    int MAX_COMPARABLES = 5;
    int MAX_PALETTE = 5;
    int MIN_DAYS = 7;
    int MAX_DAYS = 30;

    /**
     * O kit da marca do livro. Nos planos pagos, o modelo mais preciso; no Grátis, o do dia a dia.
     *
     * @param wishes pedidos do autor ("mais sombrio", "foco no romance"), opcional
     * @throws com.booksmith.common.error.ApiException 429 sem cota de IA; 422 {@code book_empty}; 503 IA fora
     */
    Kit kit(UUID ownerId, UUID bookId, String wishes);

    /**
     * Os posts dos próximos dias, a partir do kit (o que o autor salvou).
     *
     * @param days de {@link #MIN_DAYS} a {@link #MAX_DAYS}
     * @throws com.booksmith.common.error.ApiException 429 sem cota de IA; 503 IA fora
     */
    List<Post> calendar(UUID ownerId, UUID bookId, Kit kit, int days);

    /**
     * Os textos do lançamento, a partir do kit: a descrição para a loja, palavras-chave e categorias, o release para a
     * imprensa e as mensagens para influenciadores e leitores. Nos planos pagos, o modelo mais preciso.
     *
     * @throws com.booksmith.common.error.ApiException 429 sem cota de IA; 503 IA fora
     */
    LaunchTexts launch(UUID ownerId, UUID bookId, Kit kit);

    /**
     * @param logline       uma frase: quem, o que quer, o que atrapalha
     * @param shortSynopsis um parágrafo, para bio e legenda
     * @param longSynopsis  até três parágrafos, para a página do livro
     * @param slogan        frase curta de capa ou de cartaz
     * @param hooks         frases que fazem querer ler (ganchos)
     * @param audience      para quem é o livro
     * @param comparables   "para quem gostou de…" (obras ou gêneros conhecidos)
     * @param tone          o tom de voz da marca nas redes
     * @param palette       cores da marca em hexadecimal (#1a2b3c)
     */
    record Kit(String logline, String shortSynopsis, String longSynopsis, String slogan, List<String> hooks,
               String audience, List<String> comparables, String tone, List<String> palette) {

        public static final int MAX_LINE = 300;
        public static final int MAX_SHORT = 700;
        public static final int MAX_LONG = 2_000;
        public static final int MAX_SLOGAN = 120;
        public static final int MAX_COMPARABLE = 120;

        /**
         * O kit dentro dos limites: textos aparados e cortados no tamanho, listas curtas e sem itens vazios, só cores
         * #rrggbb (minúsculas). Sem logline nem sinopse curta, o kit não serve: null.
         */
        public Kit cleaned() {
            String line = clip(logline, MAX_LINE);
            String brief = clip(shortSynopsis, MAX_SHORT);
            if (line.isEmpty() && brief.isEmpty()) {
                return null;
            }
            List<String> colors = new java.util.ArrayList<>();
            for (String color : texts(palette, MAX_PALETTE * 2, 7)) {
                if (color.matches("#[0-9a-fA-F]{6}") && colors.size() < MAX_PALETTE) {
                    colors.add(color.toLowerCase(java.util.Locale.ROOT));
                }
            }
            return new Kit(line, brief, clip(longSynopsis, MAX_LONG), clip(slogan, MAX_SLOGAN),
                    texts(hooks, MAX_HOOKS, MAX_LINE), clip(audience, MAX_LINE),
                    texts(comparables == null ? null : comparables.stream().map(c -> c == null ? null
                            : c.replaceFirst("(?i)^\\s*(para\\s+)?(quem\\s+gostou\\s+de|fans\\s+of)\\s*:?\\s*", ""))
                            .toList(), MAX_COMPARABLES, MAX_COMPARABLE),
                    clip(tone, MAX_LINE), List.copyOf(colors));
        }

        /** Todo o texto do kit, para a conferência de conteúdo antes de ir a público. */
        public String publicText() {
            return String.join("\n", logline, shortSynopsis, longSynopsis, slogan, String.join("\n", hooks),
                    audience, String.join(", ", comparables));
        }

        static List<String> texts(List<String> items, int max, int maxLength) {
            List<String> out = new java.util.ArrayList<>();
            if (items != null) {
                for (String item : items) {
                    String text = clip(item, maxLength);
                    if (!text.isEmpty() && out.size() < max) {
                        out.add(text);
                    }
                }
            }
            return List.copyOf(out);
        }

        static String clip(String text, int max) {
            if (text == null) {
                return "";
            }
            String clean = text.strip().replaceAll("[ \\t]+", " ");
            return clean.length() <= max ? clean : clean.substring(0, max).strip();
        }
    }

    /**
     * @param day      o dia do calendário (1 = o primeiro)
     * @param kind     image, carousel, video, quote ou behind (bastidores)
     * @param idea     o que o post mostra (para o autor montar a imagem ou o vídeo)
     * @param caption  a legenda pronta
     * @param hashtags sem o "#"
     * @param time     o melhor horário (HH:mm)
     * @param cardText a frase curta que vai escrita na imagem do post
     */
    record Post(int day, String kind, String idea, String caption, List<String> hashtags, String time,
                String cardText) {

        public static final int MAX_CARD = 160;
        public static final int MAX_IDEA = 300;
        public static final int MAX_CAPTION = 1_500;
        public static final int MAX_HASHTAGS = 8;
        public static final java.util.Set<String> KINDS = java.util.Set.of("image", "carousel", "video", "quote",
                "behind");
        private static final java.util.regex.Pattern TIME = java.util.regex.Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");

        /**
         * Os posts dentro das regras: dia de 1 a {@code maxDay} (sem repetir), legenda obrigatória, formato da lista
         * {@link #KINDS} (senão "image"), até {@link #MAX_HASHTAGS} hashtags sem "#", horário HH:mm ou nenhum. Em
         * ordem de dia.
         */
        public static List<Post> cleaned(List<Post> posts, int maxDay) {
            List<Post> out = new java.util.ArrayList<>();
            if (posts == null) {
                return out;
            }
            java.util.Set<Integer> seen = new java.util.HashSet<>();
            for (Post post : posts) {
                if (post == null || post.day() < 1 || post.day() > maxDay || !seen.add(post.day())) {
                    continue;
                }
                String caption = Kit.clip(post.caption(), MAX_CAPTION);
                if (caption.isEmpty()) {
                    continue;
                }
                String kind = post.kind() == null ? "" : post.kind().strip().toLowerCase(java.util.Locale.ROOT);
                List<String> tags = new java.util.ArrayList<>();
                for (String tag : Kit.texts(post.hashtags(), MAX_HASHTAGS * 2, 40)) {
                    String t = tag.replace("#", "").replaceAll("\\s+", "").toLowerCase(java.util.Locale.ROOT);
                    if (!t.isEmpty() && !tags.contains(t) && tags.size() < MAX_HASHTAGS) {
                        tags.add(t);
                    }
                }
                String time = post.time() != null && TIME.matcher(post.time().strip()).matches()
                        ? post.time().strip() : null;
                String card = Kit.clip(post.cardText(), MAX_CARD);
                out.add(new Post(post.day(), KINDS.contains(kind) ? kind : "image", Kit.clip(post.idea(), MAX_IDEA),
                        caption, List.copyOf(tags), time, card.isEmpty() ? null : card));
            }
            out.sort(java.util.Comparator.comparingInt(Post::day));
            return out;
        }
    }

    /**
     * @param storeDescription  a descrição para a página da loja (Amazon e outras), em parágrafos
     * @param keywords          palavras-chave de busca da loja (até 7)
     * @param categories        categorias sugeridas da loja (até 3)
     * @param pressRelease      o release para a imprensa e blogs
     * @param influencerMessage a mensagem para convidar influenciadores de livros
     * @param readerMessage     o aviso para quem pediu na página ("o livro saiu")
     */
    record LaunchTexts(String storeDescription, List<String> keywords, List<String> categories, String pressRelease,
                       String influencerMessage, String readerMessage) {

        public static final int MAX_DESCRIPTION = 4_000;
        public static final int MAX_KEYWORDS = 7;
        public static final int MAX_KEYWORD = 50;
        public static final int MAX_CATEGORIES = 3;
        public static final int MAX_CATEGORY = 150;
        public static final int MAX_RELEASE = 5_000;
        public static final int MAX_MESSAGE = 1_500;

        /** Os textos nos limites; sem a descrição da loja, não servem: null. */
        public LaunchTexts cleaned() {
            String description = Kit.clip(storeDescription, MAX_DESCRIPTION);
            if (description.isEmpty()) {
                return null;
            }
            return new LaunchTexts(description, Kit.texts(keywords, MAX_KEYWORDS, MAX_KEYWORD),
                    Kit.texts(categories, MAX_CATEGORIES, MAX_CATEGORY), Kit.clip(pressRelease, MAX_RELEASE),
                    Kit.clip(influencerMessage, MAX_MESSAGE), Kit.clip(readerMessage, MAX_MESSAGE));
        }

        /** Todo o texto, para a conferência de conteúdo. */
        public String publicText() {
            return String.join("\n", storeDescription, String.join(", ", keywords), String.join(", ", categories),
                    pressRelease, influencerMessage, readerMessage);
        }
    }
}
