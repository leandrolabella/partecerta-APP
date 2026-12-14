package br.com.devleo.partecerta.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class LoginSessionTest {

    @Test
    void loginVence180DiasDepoisDoInicio() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        LoginSession.start(request, true, 1L, 0);
        Instant now = Instant.now();
        assertThat(LoginSession.isExpired(request.getSession(), now.plus(Duration.ofDays(179)))).isFalse();
        assertThat(LoginSession.isExpired(request.getSession(), now.plus(Duration.ofDays(181)))).isTrue();
    }
}
