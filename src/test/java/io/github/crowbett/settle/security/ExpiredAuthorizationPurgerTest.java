package io.github.crowbett.settle.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.crowbett.settle.ApiClient;
import io.github.crowbett.settle.ApiClients;
import io.github.crowbett.settle.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class ExpiredAuthorizationPurgerTest {

    @Autowired
    ApiClients clients;

    @Autowired
    ExpiredAuthorizationPurger purger;

    @Autowired
    JdbcClient jdbc;

    @Test
    void purgesAuthorizationsWhoseTokensExpiredAndKeepsLiveOnes() {
        ApiClient expired = clients.register("accounts:read");
        ApiClient live = clients.register("accounts:read");
        jdbc.sql("""
                update oauth2_authorization
                set access_token_expires_at = now() - interval '1 minute'
                where principal_name = ?
                """).param(expired.id()).update();

        purger.purge();

        assertThat(authorizations(expired)).isZero();
        assertThat(authorizations(live)).isOne();
    }

    private long authorizations(ApiClient client) {
        return jdbc.sql("select count(*) from oauth2_authorization where principal_name = ?")
                .param(client.id())
                .query(Long.class)
                .single();
    }
}
