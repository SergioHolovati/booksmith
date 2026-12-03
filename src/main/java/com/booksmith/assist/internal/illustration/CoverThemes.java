package com.booksmith.assist.internal.illustration;

/** A conferência de palavras barradas da ilustração (nudez, sensualidade…), para os temas de capa sugeridos pela IA. */
public final class CoverThemes {

    private CoverThemes() {
    }

    public static boolean blocked(String text) {
        return text != null && TraitCheck.blocked(text);
    }
}
