/**
 * Authentication: an embedded OAuth2 authorization server issues client-credentials JWTs, and the API validates them as
 * a resource server. Nothing outside this module depends on it; {@link
 * io.github.crowbett.settle.security.ApiOperation} lists the scope each endpoint needs.
 */
@NullMarked
package io.github.crowbett.settle.security;

import org.jspecify.annotations.NullMarked;
