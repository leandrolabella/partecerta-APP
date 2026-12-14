package br.com.devleo.partecerta.auth;

import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import br.com.devleo.partecerta.auth.AuthDtos.ChangePasswordRequest;
import br.com.devleo.partecerta.auth.AuthDtos.CsrfResponse;
import br.com.devleo.partecerta.auth.AuthDtos.DisableTwoFactorRequest;
import br.com.devleo.partecerta.auth.AuthDtos.ForgotPasswordRequest;
import br.com.devleo.partecerta.auth.AuthDtos.LoginRequest;
import br.com.devleo.partecerta.auth.AuthDtos.MeResponse;
import br.com.devleo.partecerta.auth.AuthDtos.RegisterRequest;
import br.com.devleo.partecerta.auth.AuthDtos.ResetPasswordRequest;
import br.com.devleo.partecerta.auth.AuthDtos.TwoFactorChallenge;
import br.com.devleo.partecerta.auth.AuthDtos.VerifyCodeRequest;
import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.security.AuthenticatedUser;
import br.com.devleo.partecerta.security.LoginSession;
import br.com.devleo.partecerta.user.User;
import br.com.devleo.partecerta.user.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

/**
 * Cadastro, login (com a etapa do código por e-mail), recuperação de senha e dados da conta. O logout não está
 * aqui: é o LogoutFilter do Spring Security em POST /api/v1/auth/logout (ver SecurityConfig).
 */
@RestController
public class AuthController {

    /** Login que acertou a senha e espera o código do e-mail. Fica na sessão (ainda anônima) por até 10 minutos. */
    record PendingLogin(Authentication authentication, Instant expiresAt, boolean remember, int credentialsVersion)
            implements Serializable {}

    static final String PENDING_LOGIN = AuthController.class.getName() + ".PENDING_LOGIN";
    private static final Duration PENDING_TTL = Duration.ofMinutes(10);

    private final AuthService authService;
    private final UserService userService;
    private final AuthenticationManager authenticationManager;
    private final SessionAuthenticationStrategy sessionStrategy;
    private final SecurityContextRepository securityContextRepository;
    private final LoginFailureLimiter failures;
    private final SecurityContextHolderStrategy contextHolder = SecurityContextHolder.getContextHolderStrategy();

    public AuthController(AuthService authService, UserService userService,
            AuthenticationManager authenticationManager, SessionAuthenticationStrategy sessionStrategy,
            SecurityContextRepository securityContextRepository, LoginFailureLimiter failures) {
        this.failures = failures;
        this.authService = authService;
        this.userService = userService;
        this.authenticationManager = authenticationManager;
        this.sessionStrategy = sessionStrategy;
        this.securityContextRepository = securityContextRepository;
    }

    @GetMapping("/api/v1/auth/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    /** Cria a conta e já entra nela (conta nova nunca tem verificação em duas etapas). */
    @PostMapping("/api/v1/auth/register")
    @ResponseStatus(HttpStatus.CREATED)
    public MeResponse register(@Valid @RequestBody RegisterRequest request,
            HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        authService.register(request);
        int version = authService.credentialsVersionOf(request.email());
        return completeLogin(authenticate(request.email(), request.password()), false, version, httpRequest,
                httpResponse);
    }

    /**
     * Confere e-mail e senha. Sem verificação em duas etapas, já entra (200 com os dados da conta). Com ela,
     * manda o código por e-mail e responde 202: o login só termina em POST /api/v1/auth/login/2fa.
     */
    @PostMapping("/api/v1/auth/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        failures.check(request.email());
        int version = authService.credentialsVersionOf(request.email());
        Authentication auth;
        try {
            auth = authenticate(request.email(), request.password());
        } catch (BadCredentialsException e) {
            failures.recordFailure(request.email());
            throw e;
        }
        AuthenticatedUser principal = (AuthenticatedUser) auth.getPrincipal();
        boolean remember = Boolean.TRUE.equals(request.remember());
        if (!authService.isTwoFactorEnabled(principal.id())) {
            return ResponseEntity.ok(completeLogin(auth, remember, version, httpRequest, httpResponse));
        }
        // ainda anônimo: só guarda que a senha foi conferida
        httpRequest.getSession(true).setAttribute(PENDING_LOGIN,
                new PendingLogin(auth, Instant.now().plus(PENDING_TTL), remember, version));
        authService.sendLoginCode(principal.id());
        return ResponseEntity.accepted().body(new TwoFactorChallenge(true, maskEmail(principal.email())));
    }

    @PostMapping("/api/v1/auth/login/2fa")
    public MeResponse verifyLoginCode(@Valid @RequestBody VerifyCodeRequest request,
            HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        PendingLogin pending = pendingLogin(httpRequest);
        AuthenticatedUser principal = (AuthenticatedUser) pending.authentication().getPrincipal();
        authService.verifyLoginCode(principal.id(), request.code());
        httpRequest.getSession().removeAttribute(PENDING_LOGIN);
        return completeLogin(pending.authentication(), pending.remember(), pending.credentialsVersion(), httpRequest,
                httpResponse);
    }

    @PostMapping("/api/v1/auth/login/2fa/resend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resendLoginCode(HttpServletRequest httpRequest) {
        PendingLogin pending = pendingLogin(httpRequest);
        authService.sendLoginCode(((AuthenticatedUser) pending.authentication().getPrincipal()).id());
    }

    /** Sempre 204, com ou sem conta para o e-mail. */
    @PostMapping("/api/v1/auth/password/forgot")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        authService.requestPasswordReset(request.email());
    }

    @PostMapping("/api/v1/auth/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request.token(), request.newPassword());
    }

    @GetMapping("/api/v1/me")
    public MeResponse me(@AuthenticationPrincipal AuthenticatedUser me) {
        return MeResponse.from(userService.get(me.id()));
    }

    @PutMapping("/api/v1/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@AuthenticationPrincipal AuthenticatedUser me,
            @Valid @RequestBody ChangePasswordRequest request, HttpServletRequest httpRequest) {
        User user = authService.changePassword(me.id(), request.currentPassword(), request.newPassword(),
                httpRequest.getSession().getId());
        LoginSession.keepAfterCredentialsChange(httpRequest, user.getCredentialsVersion());
    }

    /** Passo 1 para ativar a verificação em duas etapas: manda o código para o e-mail da conta. */
    @PostMapping("/api/v1/me/2fa/setup")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void startTwoFactorSetup(@AuthenticationPrincipal AuthenticatedUser me) {
        authService.startTwoFactorSetup(me.id());
    }

    /** Passo 2: confere o código, ativa e desconecta os outros aparelhos. */
    @PostMapping("/api/v1/me/2fa/enable")
    public MeResponse enableTwoFactor(@AuthenticationPrincipal AuthenticatedUser me,
            @Valid @RequestBody VerifyCodeRequest request, HttpServletRequest httpRequest) {
        User user = authService.confirmTwoFactorSetup(me.id(), request.code(), httpRequest.getSession().getId());
        LoginSession.keepAfterCredentialsChange(httpRequest, user.getCredentialsVersion());
        return MeResponse.from(user);
    }

    @PostMapping("/api/v1/me/2fa/disable")
    public MeResponse disableTwoFactor(@AuthenticationPrincipal AuthenticatedUser me,
            @Valid @RequestBody DisableTwoFactorRequest request) {
        return MeResponse.from(authService.disableTwoFactor(me.id(), request.password()));
    }

    private Authentication authenticate(String email, String password) {
        return authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(email, password));
    }

    private PendingLogin pendingLogin(HttpServletRequest httpRequest) {
        HttpSession session = httpRequest.getSession(false);
        if (session != null && session.getAttribute(PENDING_LOGIN) instanceof PendingLogin pending
                && Instant.now().isBefore(pending.expiresAt())) {
            AuthenticatedUser principal = (AuthenticatedUser) pending.authentication().getPrincipal();
            // a senha mudou (ou as duas etapas foram reativadas) depois que este login conferiu a senha
            if (authService.credentialsVersion(principal.id()) == pending.credentialsVersion()) {
                return pending;
            }
            session.removeAttribute(PENDING_LOGIN);
        }
        throw ApiException.unprocessable("LOGIN_EXPIRED", "O tempo para digitar o código acabou. Entre de novo.");
    }

    private MeResponse completeLogin(Authentication auth, boolean remember, int credentialsVersion,
            HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        AuthenticatedUser principal = (AuthenticatedUser) auth.getPrincipal();
        LoginSession.start(httpRequest, remember, principal.id(), credentialsVersion);
        // novo id de sessão + novo token CSRF, depois grava o SecurityContext na sessão (Postgres)
        sessionStrategy.onAuthentication(auth, httpRequest, httpResponse);
        SecurityContext context = contextHolder.createEmptyContext();
        context.setAuthentication(auth);
        contextHolder.setContext(context);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);
        // A estratégia acima trocou o token CSRF, mas ele só é gravado no cookie quando alguém o lê.
        // Lendo aqui, a resposta do login já leva o XSRF-TOKEN novo e a próxima escrita do frontend funciona.
        CsrfToken newToken = (CsrfToken) httpRequest.getAttribute(CsrfToken.class.getName());
        if (newToken != null) {
            newToken.getToken();
        }
        return MeResponse.from(userService.get(((AuthenticatedUser) auth.getPrincipal()).id()));
    }

    /** "leandro@gmail.com" vira "le***@gmail.com" (sempre 3 asteriscos: não revela o tamanho do e-mail). */
    static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at < 1) {
            return email;
        }
        String local = email.substring(0, at);
        String visible = local.substring(0, Math.min(2, local.length()));
        return visible + "***" + email.substring(at).toLowerCase(Locale.ROOT);
    }
}
