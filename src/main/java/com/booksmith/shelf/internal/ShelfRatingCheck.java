package com.booksmith.shelf.internal;

import com.booksmith.assist.api.ContentRatings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Confere a classificação indicativa de uma obra pelos capítulos publicados: o que já foi conferido sai do cache
 * ({@code shelf.rating_checks}, pelo hash do HTML); o resto vai para a IA. Sem IA (desligada ou falhou), o que faltou
 * fica sem conferência e é conferido na próxima publicação.
 */
@Slf4j
@Service
public class ShelfRatingCheck {

    /** A ordem das faixas para comparar, incluindo 18 (que a Estante recusa). */
    static final List<String> ORDER = List.of("L", "10", "12", "14", "16", "18", "BLOCKED");
    /** Muda quando os critérios da revisão mudam: as conferências antigas deixam de valer. */
    static final String CRITERIA = "v2-2026-11-29";
    private static final Pattern TAGS = Pattern.compile("<[^>]+>");

    private final JdbcClient jdbc;
    private final ContentRatings ratings;
    private final ShelfRatingStore store;

    ShelfRatingCheck(JdbcClient jdbc, ContentRatings ratings, ShelfRatingStore store) {
        this.jdbc = jdbc;
        this.ratings = ratings;
        this.store = store;
    }

    /**
     * @param required a faixa mínima indicada (a maior entre os capítulos conferidos; "L" se nada foi conferido)
     * @param warnings os avisos indicados, sem repetição
     * @param reasons  "Cap. 3: motivo" dos capítulos que pedem a faixa {@code required}
     * @param complete todos os capítulos foram conferidos
     */
    public record Outcome(String required, List<String> warnings, List<String> reasons, boolean complete) {
    }

    private record Chapter(int number, String title, String html, String hash) {
    }

    private record Verdict(String rating, List<String> warnings, String reason, Timestamp checkedAt) {
    }

    /** Confere os capítulos da obra; {@code reviewedAt}: conferências anteriores a esta data não valem (moderação). */
    @Transactional
    public Outcome check(UUID workId, String workTitle, Timestamp reviewedAt) {
        List<Chapter> chapters = new ArrayList<>();
        jdbc.sql("select title, html from shelf.chapters where work_id = :work order by position")
                .param("work", workId)
                .query(rs -> {
                    String html = rs.getString("html");
                    chapters.add(new Chapter(chapters.size() + 1, rs.getString("title"), html, sha256(CRITERIA + html)));
                });
        Map<String, Verdict> known = new HashMap<>();
        if (!chapters.isEmpty()) {
            jdbc.sql("select hash, rating, warnings, reason, checked_at from shelf.rating_checks where hash = any(:hashes)")
                    .param("hashes", chapters.stream().map(Chapter::hash).distinct().toArray(String[]::new))
                    .query(rs -> {
                        known.put(rs.getString("hash"), new Verdict(rs.getString("rating"),
                                ShelfPublishing.strings(rs, "warnings"), rs.getString("reason"), rs.getTimestamp("checked_at")));
                    });
        }
        List<Chapter> missing = chapters.stream().filter(c -> !known.containsKey(c.hash())).toList();
        boolean complete = true;
        if (!missing.isEmpty()) {
            Map<String, Chapter> byKey = new HashMap<>();
            List<ContentRatings.ChapterText> texts = new ArrayList<>();
            for (Chapter chapter : missing) {
                String key = "c" + chapter.number();
                byKey.put(key, chapter);
                texts.add(new ContentRatings.ChapterText(key, chapter.title(), plainText(chapter.html())));
            }
            var result = ratings.rate(workTitle, texts);
            if (result.isPresent()) {
                Timestamp now = new Timestamp(System.currentTimeMillis());
                for (ContentRatings.ChapterVerdict verdict : result.get()) {
                    Chapter chapter = byKey.get(verdict.key());
                    if (chapter != null) {
                        store.save(chapter.hash(), verdict.rating(), verdict.warnings(), verdict.reason());
                        known.put(chapter.hash(), new Verdict(verdict.rating(), verdict.warnings(), verdict.reason(), now));
                    }
                }
            }
            complete = missing.stream().allMatch(c -> known.containsKey(c.hash()));
        }
        String required = "L";
        Set<String> warnings = new LinkedHashSet<>();
        for (Chapter chapter : chapters) {
            Verdict verdict = known.get(chapter.hash());
            if (verdict == null || (reviewedAt != null && verdict.checkedAt().before(reviewedAt))) {
                continue;
            }
            warnings.addAll(verdict.warnings());
            if (ORDER.indexOf(verdict.rating()) > ORDER.indexOf(required)) {
                required = verdict.rating();
            }
        }
        List<String> reasons = new ArrayList<>();
        for (Chapter chapter : chapters) {
            Verdict verdict = known.get(chapter.hash());
            if (verdict != null && verdict.rating().equals(required) && !"L".equals(required)
                    && (reviewedAt == null || !verdict.checkedAt().before(reviewedAt))) {
                reasons.add("Cap. %d: %s".formatted(chapter.number(), verdict.reason()));
            }
        }
        if (!complete) {
            log.warn("Classificação da obra {} conferida em parte (IA indisponível)", workId);
        }
        return new Outcome(required, List.copyOf(warnings), reasons, complete);
    }

    /** O texto do capítulo sem as marcas do HTML (o que a IA lê). */
    static String plainText(String html) {
        String text = TAGS.matcher(html == null ? "" : html.replaceAll("</(p|h[1-6]|li|blockquote|div)>|<br\\s*/?>", "\n"))
                .replaceAll("");
        return text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&#160;", " ").replace("&amp;", "&").replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n")
                .strip();
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
