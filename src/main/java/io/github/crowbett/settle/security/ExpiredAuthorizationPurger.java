package io.github.crowbett.settle.security;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes authorizations whose tokens have all expired. The authorization server writes one row per issued token and
 * never removes it; an expired token can be neither used nor introspected, so its row is dead weight. Safe to run on
 * every instance at once: the delete is idempotent.
 */
@Component
class ExpiredAuthorizationPurger {

    private static final Logger log = LoggerFactory.getLogger(ExpiredAuthorizationPurger.class);

    private final JdbcClient jdbc;
    private final Clock clock;

    ExpiredAuthorizationPurger(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${settle.security.authorization-purge-interval:PT1H}")
    int purge() {
        int purged = jdbc.sql("""
                delete from oauth2_authorization
                where access_token_expires_at < :now
                  and (refresh_token_expires_at is null or refresh_token_expires_at < :now)
                """)
                .param("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                .update();
        if (purged > 0) {
            log.info("Purged {} expired authorizations", purged);
        }
        return purged;
    }
}
