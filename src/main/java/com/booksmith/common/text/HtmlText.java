package com.booksmith.common.text;

/** Texto de quem usa o app dentro de HTML montado no servidor (as prévias dos links para os robôs das redes). */
public final class HtmlText {

    private HtmlText() {
    }

    /** Escapa {@code & < > " '}: o texto vira só texto, nunca marcação. */
    public static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /** Uma etiqueta {@code <meta>} com o conteúdo escapado ({@code attribute} é "name" ou "property"). */
    public static String meta(String attribute, String name, String content) {
        return "<meta " + attribute + "=\"" + name + "\" content=\"" + escape(content) + "\">";
    }
}
