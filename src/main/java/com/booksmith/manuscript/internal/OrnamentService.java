package com.booksmith.manuscript.internal;

import com.booksmith.common.error.ApiException;
import com.booksmith.manuscript.api.OrnamentDrawing;
import com.booksmith.manuscript.api.OrnamentLibrary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A biblioteca de ornamentos: os da conta ("Meus ornamentos") e os da casa, que a equipe escolhe entre os criados
 * (sem o motivo, que fala do livro de quem criou). Os ornamentos desenhados à mão (clássico, floral…) continuam
 * fixos no {@link com.booksmith.manuscript.api.BookLayout#ORNAMENTS}.
 */
@Service
public class OrnamentService implements OrnamentLibrary {

    /** Quantos "Meus ornamentos" a tela mostra (os mais novos). */
    static final int MINE_LIMIT = 60;
    static final int HOUSE_LIMIT = 60;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public OrnamentService(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Um ornamento na lista; {@code motif} vazio nos da casa que não são da conta. */
    public record Ornament(UUID id, String name, String motif, boolean house, boolean mine, Instant createdAt) {
    }

    public record Library(List<Ornament> mine, List<Ornament> house) {
    }

    @Override
    public UUID save(UUID ownerId, UUID bookId, String name, String motif, OrnamentDrawing drawing) {
        if (drawing == null || drawing.empty()) {
            throw ApiException.unprocessable("ornament_empty", "O desenho veio vazio.");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into manuscript.ornaments (id, owner_id, book_id, name, motif, strokes)
                        values (:id, :owner, :book, :name, :motif, cast(:strokes as jsonb))
                        """)
                .param("id", id).param("owner", ownerId).param("book", bookId)
                .param("name", cut(name, 60, "Ornamento")).param("motif", cut(motif, 300, ""))
                .param("strokes", json.writeValueAsString(drawing))
                .update();
        return id;
    }

    @Override
    public Optional<OrnamentDrawing> drawing(UUID id) {
        return jdbc.sql("select strokes::text from manuscript.ornaments where id = :id").param("id", id)
                .query(String.class).optional().map(raw -> json.readValue(raw, OrnamentDrawing.class));
    }

    @Override
    public boolean usable(UUID ownerId, UUID id) {
        return jdbc.sql("""
                        select exists(select 1 from manuscript.ornaments
                                      where id = :id and deleted_at is null and (owner_id = :owner or house))
                        """)
                .param("id", id).param("owner", ownerId).query(Boolean.class).single();
    }

    public Library library(UUID ownerId) {
        List<Ornament> mine = jdbc.sql("""
                        select id, name, motif, house, true as mine, created_at from manuscript.ornaments
                        where owner_id = :owner and deleted_at is null order by created_at desc limit :limit
                        """)
                .param("owner", ownerId).param("limit", MINE_LIMIT).query((rs, n) -> row(rs)).list();
        List<Ornament> house = jdbc.sql("""
                        select id, name, '' as motif, true as house, false as mine, created_at from manuscript.ornaments
                        where house and deleted_at is null and owner_id <> :owner order by created_at desc limit :limit
                        """)
                .param("owner", ownerId).param("limit", HOUSE_LIMIT).query((rs, n) -> row(rs)).list();
        return new Library(mine, house);
    }

    /** Tira da biblioteca da conta (e da casa, se estava lá); quem já usa no livro ou na Estante continua vendo. */
    public void delete(UUID ownerId, UUID id) {
        int changed = jdbc.sql("""
                        update manuscript.ornaments set deleted_at = now(), house = false
                        where id = :id and owner_id = :owner and deleted_at is null
                        """)
                .param("id", id).param("owner", ownerId).update();
        if (changed == 0) {
            throw ApiException.notFound("ornament_not_found", "Ornamento não encontrado.");
        }
    }

    /** Backoffice: os criados por último, para a equipe escolher os da casa. */
    public List<Ornament> recent(int limit) {
        return jdbc.sql("""
                        select id, name, motif, house, false as mine, created_at from manuscript.ornaments
                        where deleted_at is null order by created_at desc limit :limit
                        """)
                .param("limit", Math.max(1, Math.min(limit, 200))).query((rs, n) -> row(rs)).list();
    }

    /** Backoffice: põe ou tira da biblioteca da casa. */
    public Ornament setHouse(UUID id, boolean house) {
        int changed = jdbc.sql("update manuscript.ornaments set house = :house where id = :id and deleted_at is null")
                .param("id", id).param("house", house).update();
        if (changed == 0) {
            throw ApiException.notFound("ornament_not_found", "Ornamento não encontrado.");
        }
        return jdbc.sql("select id, name, motif, house, false as mine, created_at from manuscript.ornaments where id = :id")
                .param("id", id).query((rs, n) -> row(rs)).single();
    }

    private static Ornament row(ResultSet rs) throws SQLException {
        return new Ornament(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("motif"),
                rs.getBoolean("house"), rs.getBoolean("mine"), rs.getTimestamp("created_at").toInstant());
    }

    private static String cut(String value, int max, String fallback) {
        String clean = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (clean.isEmpty()) {
            return fallback;
        }
        return clean.length() <= max ? clean : clean.substring(0, max - 1) + "…";
    }
}
