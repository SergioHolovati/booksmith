package com.booksmith.marketing.web;

import com.booksmith.assist.api.BookMarketing;
import com.booksmith.assist.api.BookMarketing.Kit;
import com.booksmith.identity.api.CurrentUser;
import com.booksmith.marketing.internal.MarketingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** O marketing do livro (só o autor) e a página pública do livro (qualquer um). */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
class MarketingController {

    private static final String BASE = "/books/{bookId}/marketing";

    private final MarketingService marketing;
    private final com.booksmith.marketing.internal.MarketingShare share;
    private final CurrentUser currentUser;

    record Access(boolean enabled) {
    }

    /** Se a conta vê o marketing (o app esconde o botão quando não). */
    @GetMapping("/marketing/access")
    Access access() {
        return new Access(marketing.available(currentUser.id()));
    }

    @GetMapping(BASE)
    MarketingService.State state(@PathVariable UUID bookId) {
        return marketing.state(currentUser.id(), bookId);
    }

    record KitRequest(String wishes) {
    }

    /** A IA monta o kit da marca (um uso de IA); ele já volta salvo. */
    @PostMapping(BASE + "/kit/generate")
    Kit generateKit(@PathVariable UUID bookId, @RequestBody(required = false) KitRequest body) {
        return marketing.generateKit(currentUser.id(), bookId, body == null ? null : body.wishes());
    }

    @PutMapping(BASE + "/kit")
    Kit saveKit(@PathVariable UUID bookId, @RequestBody Kit kit) {
        return marketing.saveKit(currentUser.id(), bookId, kit);
    }

    /** Os campos novos (30/12) podem faltar: o app antigo não manda, e vale "não". */
    record PageRequest(String slug, List<MarketingService.Link> links, Boolean published, Boolean sample,
                       List<MarketingService.Praise> praise, Boolean leadsOpen) {
    }

    @PutMapping(BASE + "/page")
    MarketingService.Page savePage(@PathVariable UUID bookId, @RequestBody PageRequest body) {
        return marketing.savePage(currentUser.id(), bookId, new MarketingService.PageChange(body.slug(), body.links(),
                Boolean.TRUE.equals(body.published()), Boolean.TRUE.equals(body.sample()), body.praise(),
                Boolean.TRUE.equals(body.leadsOpen())));
    }

    /** Quem pediu aviso do lançamento na página (o app monta a planilha). */
    @GetMapping(BASE + "/leads")
    List<MarketingService.Lead> leads(@PathVariable UUID bookId) {
        return marketing.leads(currentUser.id(), bookId);
    }

    @DeleteMapping(BASE + "/leads/{leadId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeLead(@PathVariable UUID bookId, @PathVariable UUID leadId) {
        marketing.removeLead(currentUser.id(), bookId, leadId);
    }

    record LaunchRequest(String launchDate, List<String> done) {
    }

    @PutMapping(BASE + "/launch")
    MarketingService.Launch saveLaunch(@PathVariable UUID bookId, @RequestBody LaunchRequest body) {
        return marketing.saveLaunch(currentUser.id(), bookId, body.launchDate(), body.done());
    }

    /** A IA monta os textos do lançamento (um uso de IA); eles já voltam salvos. */
    @PostMapping(BASE + "/launch/generate")
    BookMarketing.LaunchTexts generateLaunch(@PathVariable UUID bookId) {
        return marketing.generateLaunch(currentUser.id(), bookId);
    }

    @PutMapping(BASE + "/launch/texts")
    BookMarketing.LaunchTexts saveLaunchTexts(@PathVariable UUID bookId, @RequestBody BookMarketing.LaunchTexts body) {
        return marketing.saveLaunchTexts(currentUser.id(), bookId, body);
    }

    record CalendarRequest(Integer days) {
    }

    /** A IA monta os posts dos próximos dias a partir do kit (um uso de IA); troca o calendário anterior. */
    @PostMapping(BASE + "/calendar")
    List<MarketingService.Post> calendar(@PathVariable UUID bookId, @RequestBody(required = false) CalendarRequest body) {
        int days = body == null || body.days() == null ? 30 : body.days();
        return marketing.generateCalendar(currentUser.id(), bookId, days);
    }

    @DeleteMapping(BASE + "/calendar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void clearCalendar(@PathVariable UUID bookId) {
        marketing.clearCalendar(currentUser.id(), bookId);
    }

    record PostedRequest(boolean posted) {
    }

    record CardRequest(String text) {
    }

    @PutMapping(BASE + "/posts/{postId}/card")
    MarketingService.Post card(@PathVariable UUID bookId, @PathVariable UUID postId, @RequestBody CardRequest body) {
        return marketing.saveCardText(currentUser.id(), bookId, postId, body.text());
    }

    @PutMapping(BASE + "/posts/{postId}/posted")
    MarketingService.Post posted(@PathVariable UUID bookId, @PathVariable UUID postId, @RequestBody PostedRequest body) {
        return marketing.markPosted(currentUser.id(), bookId, postId, body.posted());
    }

    /** A página publicada do livro, sem conta. Conta uma visita. */
    @GetMapping("/marketing/pages/{slug}")
    MarketingService.PublicPage publicPage(@PathVariable String slug) {
        return marketing.publicPage(slug);
    }

    /** O primeiro capítulo da página, para ler ali, sem conta. */
    @GetMapping("/marketing/pages/{slug}/sample")
    MarketingService.Sample sample(@PathVariable String slug) {
        return marketing.publicSample(slug);
    }

    /** {@code website} é o campo-isca: escondido na página, só robô preenche. */
    record LeadRequest(String email, Boolean consent, String website) {
    }

    /** "Me avise do lançamento", sem conta. */
    @PostMapping("/marketing/pages/{slug}/leads")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void lead(@PathVariable String slug, @RequestBody LeadRequest body) {
        marketing.addLead(slug, body.email(), Boolean.TRUE.equals(body.consent()), body.website());
    }

    /** A prévia do link para os robôs das redes (o Caddy manda só eles para cá). Não conta visita. */
    @GetMapping(value = "/marketing/pages/{slug}/preview", produces = "text/html;charset=UTF-8")
    org.springframework.http.ResponseEntity<String> preview(@PathVariable String slug) {
        return org.springframework.http.ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofMinutes(5)).cachePublic())
                .body(share.page(slug));
    }

    /** Um clique num link de loja da página (o app chama antes de abrir a loja). */
    @GetMapping("/marketing/pages/{slug}/click")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void click(@PathVariable String slug, @RequestParam String store) {
        marketing.click(slug, store);
    }
}
