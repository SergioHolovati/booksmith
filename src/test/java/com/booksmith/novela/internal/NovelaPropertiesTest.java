package com.booksmith.novela.internal;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NovelaPropertiesTest {

    @Test
    void withoutAListEveryoneSeesTheNovela() {
        assertThat(new NovelaProperties(null, null, null).allowed(UUID.randomUUID())).isTrue();
    }

    @Test
    void withAListOnlyThoseAccountsSeeIt() {
        UUID me = UUID.randomUUID();
        NovelaProperties testing = new NovelaProperties(Set.of(me), null, null);
        assertThat(testing.allowed(me)).isTrue();
        assertThat(testing.allowed(UUID.randomUUID())).isFalse();
    }

    @Test
    void withoutItsOwnListTheNovelaFollowsTheIllustrationsThenTheUnlimitedAccounts() {
        UUID owner = UUID.randomUUID();
        UUID tester = UUID.randomUUID();
        // As ilustrações ainda fechadas: a novela segue a lista delas
        assertThat(new NovelaProperties(Set.of(), Set.of(tester), Set.of(owner)).allowed(owner)).isFalse();
        // Ilustrações liberadas para todos (lista vazia): a novela fica com a conta do dono, não abre junto
        NovelaProperties freed = new NovelaProperties(Set.of(), Set.of(), Set.of(owner));
        assertThat(freed.allowed(owner)).isTrue();
        assertThat(freed.allowed(tester)).isFalse();
        // A lista da novela vale sobre as outras
        assertThat(new NovelaProperties(Set.of(tester), Set.of(), Set.of(owner)).allowed(owner)).isFalse();
    }
}
