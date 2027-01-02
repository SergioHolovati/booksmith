package com.booksmith.manuscript.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Os ornamentos de canto criados com IA (01/01/2027): a IA desenha no módulo assist e guarda aqui; o PDF (export) lê
 * o desenho. Na diagramação o livro guarda {@code custom:<id>} no lugar do nome de um ornamento da casa.
 */
public interface OrnamentLibrary {

    /** Guarda um ornamento novo na biblioteca da conta. @return o id */
    UUID save(UUID ownerId, UUID bookId, String name, String motif, OrnamentDrawing drawing);

    /** O desenho, também o de um ornamento apagado (o PDF e a Estante de quem já usa continuam). */
    Optional<OrnamentDrawing> drawing(UUID id);

    /** Se a conta pode escolher o ornamento: é dela ou da biblioteca da casa, e não foi apagado. */
    boolean usable(UUID ownerId, UUID id);
}
