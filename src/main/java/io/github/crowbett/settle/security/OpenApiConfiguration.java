package io.github.crowbett.settle.security;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Documents the client-credentials flow so Swagger UI can fetch a token and call the API. */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

    static final String SCHEME = "client-credentials";

    @Bean
    OpenAPI openApi() {
        Scopes scopes = new Scopes()
                .addString("accounts:read", "Read your accounts, statements and transfers")
                .addString("accounts:write", "Open customer accounts")
                .addString("accounts:system", "Open system accounts, which may go negative (with accounts:write)")
                .addString("transfers:write", "Move money out of your accounts")
                .addString("admin", "Open system accounts and read cross-client reports")
                .addString("metrics:read", "Scrape /actuator/prometheus");
        SecurityScheme scheme = new SecurityScheme()
                .type(SecurityScheme.Type.OAUTH2)
                .flows(new OAuthFlows()
                        .clientCredentials(
                                new OAuthFlow().tokenUrl("/oauth2/token").scopes(scopes)));
        return new OpenAPI()
                .info(new Info().title("settle").description("Double-entry ledger and payments API"))
                .components(new Components().addSecuritySchemes(SCHEME, scheme))
                .addSecurityItem(new SecurityRequirement().addList(SCHEME));
    }
}
