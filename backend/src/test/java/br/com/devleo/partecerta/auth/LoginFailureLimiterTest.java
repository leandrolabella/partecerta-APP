package br.com.devleo.partecerta.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import br.com.devleo.partecerta.common.error.ApiException;

class LoginFailureLimiterTest {

    @Test
    void travaAContaDepoisDeErrosVindosDeQualquerLugar() {
        LoginFailureLimiter limiter = new LoginFailureLimiter(true, 3);
        for (int i = 0; i < 3; i++) {
            assertThatCode(() -> limiter.check("Ana@Example.test")).doesNotThrowAnyException();
            limiter.recordFailure("ana@example.test ");
        }
        assertThatThrownBy(() -> limiter.check("ana@example.test")).isInstanceOf(ApiException.class);
        assertThatCode(() -> limiter.check("outra@example.test")).doesNotThrowAnyException();
    }
}
