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
     */
    record Post(int day, String kind, String idea, String caption, List<String> hashtags, String time) {
    }
}
