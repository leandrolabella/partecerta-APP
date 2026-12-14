package br.com.devleo.partecerta.security;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;
import java.util.function.LongFunction;

import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Encerra o login que passou do prazo total ({@link LoginSession#MAX_AGE}) ou que é de antes da última troca de
 * senha ou ativação das duas etapas, antes de o Spring Security lê-lo.
 */
class LoginMaxAgeFilter extends OncePerRequestFilter {

    private static final UrlPathHelper PATHS = new UrlPathHelper();

    private final LongFunction<Optional<Integer>> credentialsVersion;

    LoginMaxAgeFilter(LongFunction<Optional<Integer>> credentialsVersion) {
        this.credentialsVersion = credentialsVersion;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Arquivos do frontend não usam a sessão: não vale buscá-la no banco. A rota é lida já decodificada e
        // normalizada, como o Spring MVC e o Spring Security a leem, para que "/%61pi/..." não escape.
        return !PATHS.getLookupPathForRequest(request).startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        if (session != null && (LoginSession.isExpired(session, Instant.now())
                || LoginSession.isRevoked(session, credentialsVersion))) {
            session.invalidate();
        }
        chain.doFilter(request, response);
    }
}
