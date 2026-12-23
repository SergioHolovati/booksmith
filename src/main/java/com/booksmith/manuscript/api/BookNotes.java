package com.booksmith.manuscript.api;

import java.util.List;
import java.util.UUID;

/**
 * As notas do livro. A IA guarda aqui cada resposta sobre o texto, na hora em que sai: o autor não perde a sugestão
 * se fechar a tela.
 */
public interface BookNotes {

    /** De onde veio a nota. */
    String AUTHOR = "author";
    String ASK = "ask";
    String REVIEW = "review";
    String IDEAS = "ideas";

    /**
     * Guarda uma resposta da IA. Nunca falha para quem chama: se não der para guardar, só fica no registro (a resposta
     * continua indo para a tela).
     *
     * @param source    {@link #ASK}, {@link #REVIEW} ou {@link #IDEAS}
     * @param chapterId o capítulo de que a resposta fala, ou null
     */
    void saveAi(UUID ownerId, UUID bookId, String source, String title, String body, UUID chapterId);

    /**
     * Os plots em aberto do livro: notas que o autor marcou como ponta solta ou contradição de propósito, que a
     * história ainda vai resolver. Vão no material da IA para ela não apontar como furo. Uma linha por nota.
     */
    List<String> openPlots(UUID ownerId, UUID bookId);
}
