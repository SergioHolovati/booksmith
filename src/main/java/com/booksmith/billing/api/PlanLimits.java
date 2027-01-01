package com.booksmith.billing.api;

import java.time.Duration;

/**
 * Os limites de um plano.
 *
 * @param books              livros (fora da lixeira); {@link #UNLIMITED} = sem limite
 * @param universes          universos (cada livro nasce com o seu)
 * @param charactersPerUniverse personagens em cada universo
 * @param aiUses             usos de IA (revisão, ideias, pergunte ao livro) na janela {@code aiWindow}
 * @param aiWindow           24 horas nos planos pagos; 7 dias no Grátis
 * @param illustrationsPerWeek ilustrações com IA nos últimos 7 dias (~4/semana = ~15/mês no Escritor)
 * @param epub               exportar em ePub
 * @param print              PDF para gráfica (PDF/X, CMYK) e capa completa para impressão
 * @param storageMb          espaço para imagens e PDFs enviados (os vídeos da novela ficam de fora: têm saldo próprio)
 * @param preciseReviewsPerWeek revisões com IA nos últimos 7 dias em que furos e continuidade usam o modelo mais
 *                           preciso (Sonnet); 0 = sempre o do dia a dia (Haiku)
 * @param rewritesPerWeek    "Reescrever o capítulo inteiro" (Sonnet) nos últimos 7 dias; 0 = não tem
 * @param writerTools        ferramentas dos planos pagos (21/12/2026): pontuar o ditado com IA, transcrever fotos do
 *                           caderno, sugestões da IA na linha do tempo, agrupamentos (universo, série, coleção) e o
 *                           backup automático no Google Drive
 * @param aiCover            temas de capa pela IA a partir de um capítulo (só Autor)
 * @param marketing          o Divulgar (kit, página, posts, lançamento) e o agente de marketing (01/01/2027: só Autor+)
 */
public record PlanLimits(int books, int universes, int charactersPerUniverse, int aiUses, Duration aiWindow,
                         int illustrationsPerWeek, boolean epub, boolean print, int storageMb,
                         int preciseReviewsPerWeek, int rewritesPerWeek, boolean writerTools, boolean aiCover,
                         boolean marketing) {

    public static final int UNLIMITED = Integer.MAX_VALUE;

    /** Tetos técnicos de cada conta, valem mesmo onde o plano não tem limite (protegem o servidor de abuso). */
    public static final int MAX_BOOKS = 100;
    public static final int MAX_UNIVERSES = 30;
    public static final int MAX_CHARACTERS_PER_UNIVERSE = 500;
}
