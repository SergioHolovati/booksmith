package com.booksmith.shelf.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Grava a conferência numa transação própria: ela fica mesmo se a publicação for recusada. */
@Service
class ShelfRatingStore {

    private final JdbcClient jdbc;

    ShelfRatingStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void save(String hash, String rating, List<String> warnings, String reason) {
        jdbc.sql("""
                        insert into shelf.rating_checks (hash, rating, warnings, reason) values (:hash, :rating, :warnings, :reason)
                        on conflict (hash) do update set rating = excluded.rating, warnings = excluded.warnings,
                               reason = excluded.reason, checked_at = now()
                        """)
                .param("hash", hash).param("rating", rating).param("warnings", warnings.toArray(String[]::new))
                .param("reason", reason == null ? "" : reason)
                .update();
    }
}
