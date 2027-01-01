package com.booksmith.marketing.internal;

import com.booksmith.assist.api.BookMarketing;
import com.booksmith.assist.api.BookMarketing.Kit;
import com.booksmith.assist.api.MarketingAgent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MarketingAgentServiceTest {

    @Test
    void proposedPostsFollowTheCalendarRules() {
        List<Object> posts = new ArrayList<>();
        posts.add(Map.of("dia", 2, "formato", "VIDEO", "legenda", "Dia dois", "hashtags", List.of("#Livro", "livro"),
                "horario", "19:30"));
        posts.add(Map.of("dia", 2, "legenda", "Repetido"));
        posts.add(Map.of("dia", 40, "legenda", "Fora do mês"));
        posts.add(Map.of("dia", "1", "formato", "outro", "legenda", "Dia um", "horario", "25:00"));
        posts.add(Map.of("dia", 3, "legenda", " "));
        var proposal = MarketingAgentService.postsProposal(Map.of("posts", posts)).orElseThrow();
        @SuppressWarnings("unchecked")
        List<BookMarketing.Post> clean = (List<BookMarketing.Post>) proposal.payload().get("posts");
        assertThat(clean).extracting(BookMarketing.Post::day).containsExactly(1, 2);
        assertThat(clean.get(0).kind()).isEqualTo("image");
        assertThat(clean.get(0).time()).isNull();
        assertThat(clean.get(1).kind()).isEqualTo("video");
        assertThat(clean.get(1).hashtags()).containsExactly("livro");
        assertThat(MarketingAgentService.postsProposal(Map.of("posts", "nada"))).isEmpty();
    }

    @Test
    void contactsNeedANameAndKeepOnlyHttpsSites() {
        List<Object> contacts = new ArrayList<>();
        contacts.add(Map.of("tipo", "podcast", "nome", "Papo de Livro", "site", "https://papodelivro.com.br",
                "cidade", "Campinas"));
        contacts.add(Map.of("tipo", "seita", "nome", "Clube X", "site", "http://clubex.com"));
        contacts.add(Map.of("tipo", "club", "nome", " "));
        var proposal = MarketingAgentService.contactsProposal(Map.of("contatos", contacts)).orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> clean = (List<Map<String, Object>>) proposal.payload().get("contacts");
        assertThat(clean).hasSize(2);
        assertThat(clean.get(0)).containsEntry("url", "https://papodelivro.com.br").containsEntry("city", "Campinas");
        assertThat(clean.get(1)).containsEntry("kind", "other").doesNotContainKey("url");
        assertThat(MarketingAgentService.url("https://exemplo")).isNull();
        assertThat(MarketingAgentService.url("https://a b.com")).isNull();
    }

    @Test
    void aKitChangeKeepsTheOtherFieldsAndTheLimits() {
        Kit saved = new Kit("Lia acende o farol.", "Curta", "Longa", "Toda luz chama alguém.", List.of("Gancho"),
                "Jovens", List.of("Outro livro"), "Sombrio", List.of("#112233"));
        Kit merged = MarketingAgentService.merge(saved, Map.of("slogan", "x".repeat(300), "hooks", List.of("Novo")));
        assertThat(merged.logline()).isEqualTo("Lia acende o farol.");
        assertThat(merged.slogan()).hasSize(Kit.MAX_SLOGAN);
        assertThat(merged.hooks()).containsExactly("Novo");
        assertThat(merged.palette()).containsExactly("#112233");

        var proposal = MarketingAgentService.kitProposal(Map.of("slogan", "Nova luz", "cores", List.of("#000000")))
                .orElseThrow();
        assertThat(proposal.payload()).isEqualTo(Map.of("kit", Map.of("slogan", "Nova luz")));
        assertThat(MarketingAgentService.kitProposal(Map.of("slogan", " "))).isEmpty();
    }

    @Test
    void theLaunchDateMustBeARealDate() {
        assertThat(MarketingAgentService.launchProposal(Map.of("data", "2027-03-10")).orElseThrow().payload())
                .containsEntry("date", "2027-03-10");
        assertThat(MarketingAgentService.launchProposal(Map.of("data", "10/03/2027"))).isEmpty();
        assertThat(MarketingAgentService.launchProposal(Map.of())).isEmpty();
    }

    @Test
    void theAgentHasTheFourProposalTools() {
        assertThat(MarketingAgentService.tools()).extracting(MarketingAgent.ToolSpec::name).containsExactly(
                MarketingAgentService.TOOL_POSTS, MarketingAgentService.TOOL_KIT, MarketingAgentService.TOOL_CONTACTS,
                MarketingAgentService.TOOL_LAUNCH);
        assertThat(MarketingAgentService.weekText(Map.of("views", 10), null)).contains("Primeiro resumo");
        assertThat(MarketingAgentService.weekText(Map.of("views", 10), Map.of("views", 4))).contains("anterior");
    }

    @Test
    void theAgentKnowsHowManySearchesItHas() {
        assertThat(MarketingAgentService.searchNote(3)).contains("até 3 buscas").contains("não diga que a busca parou");
        assertThat(MarketingAgentService.searchNote(0)).contains("acabaram");
    }
}
