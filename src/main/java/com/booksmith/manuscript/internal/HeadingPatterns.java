package com.booksmith.manuscript.internal;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * As palavras e formas que marcam um título no texto importado (parte, capítulo, página sem número, dedicatória,
 * subcapítulo numerado, sumário, linha decorativa). Tudo comparado com {@link #key} (sem acento, minúsculo).
 */
final class HeadingPatterns {

    private static final Pattern TOC = Pattern.compile("^(sumario|indice|conteudo|table of contents|contents)$");
    private static final Pattern PART = Pattern.compile(
            "^(parte|part|livro)\\s+([ivxlc]+|\\d+|um|dois|tres|quatro|cinco|seis|sete|oito|nove|dez|"
                    + "primeira|segunda|terceira|quarta|quinta|sexta|setima|oitava|nona|decima)\\b.*");
    private static final Pattern CHAPTER = Pattern.compile(
            "^(capitulo|cap\\.|chapter|licao|aula|modulo|unidade|lesson|dia|semana|devocional|estudo|encontro)"
                    + "\\s*([ivxlc]+|\\d+|um|dois|tres|quatro|cinco|seis|sete|oito|nove|dez)\\b.*");
    private static final Pattern UNNUMBERED = Pattern.compile(
            "^(apresentacao|introducao|prefacio|prologo|nota do autor|nota da autora|palavra do autor|"
                    + "palavra da autora|como usar este livro|antes de comecar|conclusao|consideracoes finais|"
                    + "palavras finais|epilogo|posfacio|oracao final|apendice|anexo|glossario|referencias|"
                    + "bibliografia|agradecimentos|sobre o autor|sobre a autora|prologue|epilogue|introduction|"
                    + "foreword|preface|conclusion)\\b.{0,60}$");
    private static final Pattern DEDICATION = Pattern.compile("^(dedicatoria|dedico este livro|dedicado a)\\b.*");
    /** "1.1 Título", "2.3 - Título": subcapítulo numerado. */
    private static final Pattern NUMBERED_SECTION = Pattern.compile("^\\d{1,4}\\.\\d{1,4}(\\.\\d{1,4}){0,4}\\.?\\s*[-.)–:]?\\s*\\S.*");
    /** "3 - Título": item numerado de um sumário. */
    private static final Pattern NUMBERED_LINE = Pattern.compile("^\\d{1,4}(\\.\\d{1,4}){0,4}\\.?\\s*[-.)–—:]\\s*\\S.*");
    /** Linha só de símbolos ("____", "* * *"): decorativa. */
    private static final Pattern DECORATIVE = Pattern.compile("^[\\s*#~•·⁂§◇◆✦○●=_—–.-]+$");

    private HeadingPatterns() {
    }

    static boolean isToc(String norm) {
        return TOC.matcher(norm).matches();
    }

    static boolean isPart(String norm) {
        return PART.matcher(norm).matches();
    }

    static boolean isChapterLabel(String norm) {
        return CHAPTER.matcher(norm).matches();
    }

    static boolean isUnnumbered(String norm) {
        return UNNUMBERED.matcher(norm).matches();
    }

    static boolean isDedication(String norm) {
        return DEDICATION.matcher(norm).matches();
    }

    static boolean isNumberedSection(String norm) {
        return NUMBERED_SECTION.matcher(norm).matches();
    }

    /** Item numerado de sumário ("3 - Título"), no texto como está (não normalizado). */
    static boolean isNumberedLine(String text) {
        return NUMBERED_LINE.matcher(text).matches();
    }

    static boolean isDecorative(String text) {
        return DECORATIVE.matcher(text).matches();
    }

    /** Sem acento, minúsculo, espaços simples: "Introdução " e "INTRODUCAO" são o mesmo título. */
    static String key(String text) {
        String plain = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return plain.toLowerCase(Locale.ROOT).replaceAll("[\\s ]+", " ").replaceAll("[:.\\s]+$", "").strip();
    }
}
