package br.com.devleo.partecerta.auth;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.security.FixedWindowRateLimiter;
import br.com.devleo.partecerta.user.User;

/**
 * Limite de senhas erradas por CONTA (o AuthRateLimitFilter limita por IP). Quem troca de IP a cada tentativa
 * continua preso a {@code failuresPerHour} chutes por hora em cada conta. Só erros contam: quem acerta a senha
 * não gasta nada. O preço: quem errar de propósito pode travar o login de uma conta por até uma hora.
 */
@Component
class LoginFailureLimiter {

    private final boolean enabled;
    private final FixedWindowRateLimiter failures;

    LoginFailureLimiter(@Value("${partecerta.rate-limit.enabled:true}") boolean enabled,
            @Value("${partecerta.rate-limit.login-failures-per-hour:20}") int failuresPerHour) {
        this.enabled = enabled;
        this.failures = new FixedWindowRateLimiter(failuresPerHour, Duration.ofHours(1), Clock.systemUTC());
    }

    void check(String email) {
        if (enabled && failures.isExhausted(key(email))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_LOGIN_FAILURES",
                    "Muitas tentativas com senha errada nesta conta. Aguarde e tente de novo, ou redefina a senha.");
        }
    }

    void recordFailure(String email) {
        if (enabled) {
            failures.tryAcquire(key(email));
        }
    }

    private static String key(String email) {
        return User.normalizeEmail(email);
    }
}
