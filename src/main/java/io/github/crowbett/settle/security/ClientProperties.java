package io.github.crowbett.settle.security;

import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Machine clients to register at startup, keyed by client id. Meant for local development and demos; real clients
 * would be provisioned out of band. Secrets are hashed before they are stored.
 */
@ConfigurationProperties("settle.security")
record ClientProperties(@DefaultValue Map<String, Client> clients) {

    record Client(String secret, Set<String> scopes) {}
}
