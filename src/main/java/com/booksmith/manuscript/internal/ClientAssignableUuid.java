package com.booksmith.manuscript.internal;

import org.hibernate.annotations.IdGeneratorType;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.EventType;
import org.hibernate.generator.EventTypeSets;
import org.hibernate.id.uuid.UuidVersion7Strategy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.EnumSet;

import static java.lang.annotation.ElementType.FIELD;

/**
 * Identificador UUID v7 gerado pelo servidor, ou o que o app já mandou: um capítulo criado sem internet nasce no
 * aparelho com o próprio id (o editor e o rascunho local já o usam) e chega ao servidor com ele quando a rede volta.
 */
@IdGeneratorType(ClientAssignableUuid.Generator.class)
@Retention(RetentionPolicy.RUNTIME)
@Target(FIELD)
@interface ClientAssignableUuid {

    final class Generator implements BeforeExecutionGenerator {

        @Override
        public Object generate(SharedSessionContractImplementor session, Object owner, Object currentValue,
                               EventType eventType) {
            return currentValue != null ? currentValue : UuidVersion7Strategy.INSTANCE.generateUuid(session);
        }

        @Override
        public EnumSet<EventType> getEventTypes() {
            return EventTypeSets.INSERT_ONLY;
        }

        @Override
        public boolean allowAssignedIdentifiers() {
            return true;
        }
    }
}
