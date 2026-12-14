package br.com.devleo.partecerta.security;

import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.savedrequest.NullRequestCache;

import br.com.devleo.partecerta.user.UserRepository;

/**
 * Autenticação por sessão: cookie SESSION (HttpOnly) com a sessão guardada no Postgres (Spring Session JDBC).
 *
 * <p>O login não usa o formLogin padrão (que espera form-urlencoded e faz redirect): é um endpoint JSON em
 * {@code AuthController}, que autentica com o {@link AuthenticationManager} abaixo e grava o SecurityContext
 * na sessão explicitamente.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            ProblemDetailSecurityHandlers handlers,
            CsrfTokenRepository csrfTokenRepository,
            SecurityContextRepository securityContextRepository, UserRepository users) throws Exception {
        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                        "/api/v1/auth/login/2fa", "/api/v1/auth/login/2fa/resend",
                        "/api/v1/auth/password/forgot", "/api/v1/auth/password/reset").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                .requestMatchers("/api/**").authenticated()
                // fora de /api/** fica o frontend (arquivos estáticos), quando ele existir
                .anyRequest().permitAll())
            // Por que CSRF numa API JSON? Porque a autenticação é por cookie: o navegador manda o cookie de sessão
            // sozinho, até em requisições disparadas por outro site. spa() grava o token no cookie XSRF-TOKEN
            // (legível por JS) e aceita o valor de volta no header X-XSRF-TOKEN.
            .csrf(csrf -> csrf
                .spa()
                .csrfTokenRepository(csrfTokenRepository))
            .addFilterBefore(new LoginMaxAgeFilter(users::findCredentialsVersion), SecurityContextHolderFilter.class)
            .securityContext(ctx -> ctx.securityContextRepository(securityContextRepository))
            // Sem "requisição salva": o padrão guarda na sessão a URL que deu 401 para voltar a ela depois do
            // login, e para isso cria uma sessão no Postgres a cada acesso anônimo (que duraria 30 dias). Uma SPA
            // não precisa disso, e assim ninguém enche a tabela de sessões só chamando a API sem login.
            .requestCache(cache -> cache.requestCache(new NullRequestCache()))
            // CSP: o frontend só carrega arquivos do próprio domínio. blob: em img-src é a prévia da foto do
            // comprovante antes do envio. O download do comprovante manda a própria CSP (ver ReceiptController).
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                        + "img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; object-src 'none'; "
                        + "base-uri 'self'; form-action 'self'; frame-ancestors 'none'"))
                .referrerPolicy(ref -> ref.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                        "camera=(), microphone=(), geolocation=(), payment=()")))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(handlers.entryPoint())
                .accessDeniedHandler(handlers.accessDeniedHandler()))
            .logout(logout -> logout
                .logoutUrl("/api/v1/auth/logout")   // POST, exige CSRF
                .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable);
        return http.build();
    }

    /** Cookie XSRF-TOKEN legível pelo JS (por isso httpOnly=false). */
    @Bean
    public CsrfTokenRepository csrfTokenRepository() {
        return CookieCsrfTokenRepository.withHttpOnlyFalse();
    }

    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /**
     * Ao entrar: troca o id da sessão (proteção contra session fixation) e gera um token CSRF novo.
     * O formLogin faria isso sozinho; como o login é manual, aplicamos explicitamente.
     */
    @Bean
    public SessionAuthenticationStrategy sessionAuthenticationStrategy(CsrfTokenRepository csrfTokenRepository) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(),
                new CsrfAuthenticationStrategy(csrfTokenRepository)));
    }

    /** BCrypt, com prefixo "{bcrypt}" no hash para permitir trocar de algoritmo no futuro. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AppUserDetailsService userDetailsService,
            PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }
}
