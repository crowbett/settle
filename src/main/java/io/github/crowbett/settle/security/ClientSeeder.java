package io.github.crowbett.settle.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.stereotype.Component;

/** Registers (or updates) the clients in {@link ClientProperties} as client-credentials clients. */
@Component
class ClientSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ClientSeeder.class);

    private final ClientProperties properties;
    private final RegisteredClientRepository clients;
    private final PasswordEncoder passwordEncoder;

    ClientSeeder(ClientProperties properties, RegisteredClientRepository clients, PasswordEncoder passwordEncoder) {
        this.properties = properties;
        this.clients = clients;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        properties.clients().forEach((clientId, client) -> {
            clients.save(RegisteredClient.withId(clientId)
                    .clientId(clientId)
                    .clientName(clientId)
                    .clientSecret(passwordEncoder.encode(client.secret()))
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                    .scopes(scopes -> scopes.addAll(client.scopes()))
                    .build());
            log.info("Registered client {} with scopes {}", clientId, client.scopes());
        });
    }
}
