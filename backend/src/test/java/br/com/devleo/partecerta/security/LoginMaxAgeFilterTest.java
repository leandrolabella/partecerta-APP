package br.com.devleo.partecerta.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class LoginMaxAgeFilterTest {

    private final LoginMaxAgeFilter filter = new LoginMaxAgeFilter(id -> Optional.of(0));

    @Test
    void rotaCodificadaDaApiTambemPassaPeloFiltro() {
        assertThat(filter.shouldNotFilter(request("/api/v1/me"))).isFalse();
        assertThat(filter.shouldNotFilter(request("/%61pi/v1/me"))).isFalse();
        assertThat(filter.shouldNotFilter(request("/api%2Fv1/me"))).isFalse();
        assertThat(filter.shouldNotFilter(request("//api/v1/me"))).isFalse();
        assertThat(filter.shouldNotFilter(request("/assets/index.js"))).isTrue();
    }

    @Test
    void loginDeAntesDaTrocaDeSenhaDeixaDeValer() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        LoginSession.start(request, false, 7L, 3);
        assertThat(LoginSession.isRevoked(request.getSession(), id -> Optional.of(3))).isFalse();
        assertThat(LoginSession.isRevoked(request.getSession(), id -> Optional.of(4))).isTrue();
        assertThat(LoginSession.isRevoked(request.getSession(), id -> Optional.empty())).isTrue();
        assertThat(LoginSession.isRevoked(new MockHttpServletRequest().getSession(), id -> Optional.of(9))).isFalse();
    }

    private static MockHttpServletRequest request(String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setRequestURI(uri);
        return request;
    }
}
