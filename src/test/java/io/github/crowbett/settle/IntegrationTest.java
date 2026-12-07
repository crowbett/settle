package io.github.crowbett.settle;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/** One shared application context and Postgres container for every integration test. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        properties = {
            "settle.security.clients.seeded-client.secret=seeded-secret",
            "settle.security.clients.seeded-client.scopes=accounts:read"
        })
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, ApiClients.class})
public @interface IntegrationTest {}
