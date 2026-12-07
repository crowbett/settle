package io.github.crowbett.settle;

import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;

/** A registered client and its bearer token; every request it builds is authenticated as that client. */
public record ApiClient(String id, String token, MockMvcTester mvc) {

    public MockMvcRequestBuilder get(String uri, Object... variables) {
        return mvc.get().uri(uri, variables).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    public MockMvcRequestBuilder post(String uri, Object... variables) {
        return mvc.post().uri(uri, variables).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }
}
