package com.booksmith.media.api;

/**
 * Arquivos que qualquer um pode abrir, mesmo sem conta: a Estante implementa (a capa e as imagens de uma obra
 * publicada). Todo o resto do bucket só abre para o dono.
 */
public interface PublicMedia {

    /** {@code key}: a chave no bucket ({@code <dono>/<tipo>/<arquivo>}). */
    boolean isPublic(String key);
}
