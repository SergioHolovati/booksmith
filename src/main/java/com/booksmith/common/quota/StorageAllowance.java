package com.booksmith.common.quota;

import java.util.UUID;

/**
 * Quanto cada conta pode guardar de arquivos (imagens e PDFs), pelo plano. Quem decide é o módulo de planos; quem
 * confere, na hora de gravar, é o de mídia (que não conhece os planos).
 */
public interface StorageAllowance {

    /** O teto de armazenamento da conta, em bytes. */
    long storageBytes(UUID ownerId);
}
