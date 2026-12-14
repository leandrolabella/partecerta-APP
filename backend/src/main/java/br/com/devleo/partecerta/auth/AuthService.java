package br.com.devleo.partecerta.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.devleo.partecerta.auth.AuthDtos.RegisterRequest;
import br.com.devleo.partecerta.auth.OneTimeCode.Purpose;
import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.mail.MailTemplates;
import br.com.devleo.partecerta.mail.Mailer;
import br.com.devleo.partecerta.user.User;
import br.com.devleo.partecerta.user.UserService;

@Service
public class AuthService {

    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final OneTimeCodes codes;
    private final Mailer mailer;
    private final MailTemplates templates;
    private final String appUrl;

    public AuthService(UserService userService, PasswordEncoder passwordEncoder,
            FindByIndexNameSessionRepository<? extends Session> sessions, OneTimeCodes codes, Mailer mailer,
            MailTemplates templates,
            @Value("${partecerta.app-url}") String appUrl) {
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.sessions = sessions;
        this.codes = codes;
        this.mailer = mailer;
        this.templates = templates;
        this.appUrl = appUrl.replaceAll("/+$", "");
    }

    @Transactional
    public User register(RegisterRequest request) {
        return userService.create(request.name(), request.email(), passwordEncoder.encode(request.password()));
    }

    /**
     * Troca a senha conferindo a atual e encerra as OUTRAS sessões do usuário (outros aparelhos):
     * se alguém tinha a senha antiga e estava logado, perde o acesso. A sessão atual continua.
     */
    @Transactional
    public User changePassword(Long userId, String currentPassword, String newPassword, String currentSessionId) {
        User user = userService.get(userId);
        checkPassword(user, currentPassword);
        user.changePassword(passwordEncoder.encode(newPassword));
        // um link de redefinição pedido antes (talvez por quem tinha a senha antiga) não vale mais
        codes.invalidate(user, Purpose.PASSWORD_RESET);
        endSessions(user, currentSessionId);
        return user;
    }

    /**
     * Versão das credenciais, lida ANTES de conferir a senha. Se a senha mudar no meio do login, o login fica
     * com a versão antiga e é recusado na próxima requisição. -1: não há conta com o e-mail.
     */
    @Transactional(readOnly = true)
    public int credentialsVersionOf(String email) {
        return userService.findCredentialsVersion(email).orElse(-1);
    }

    @Transactional(readOnly = true)
    public int credentialsVersion(Long userId) {
        return userService.get(userId).getCredentialsVersion();
    }

    // ---------- esqueci minha senha ----------

    /**
     * Manda o link de redefinição, se houver conta com o e-mail. Quem chama recebe sempre a mesma resposta,
     * para que a tela não sirva para descobrir quem tem conta.
     */
    @Transactional
    public void requestPasswordReset(String email) {
        // passou do limite de links: nada é enviado, e a resposta continua a mesma, para não revelar a conta
        userService.findByEmail(email).ifPresent(user -> codes.issueResetToken(user).ifPresent(token ->
            mailer.send(user.getEmail(), templates.passwordReset(user.getName(),
                    appUrl + "/redefinir-senha?token=" + token))));
    }

    /** Define a senha nova a partir do link do e-mail e encerra todas as sessões abertas da conta. */
    @Transactional
    public void resetPassword(String token, String newPassword) {
        User user = codes.consumeResetToken(token);
        user.changePassword(passwordEncoder.encode(newPassword));
        endSessions(user, null);
    }

    // ---------- verificação em duas etapas ----------

    @Transactional(readOnly = true)
    public boolean isTwoFactorEnabled(Long userId) {
        return userService.get(userId).isTwoFactorEnabled();
    }

    @Transactional
    public void sendLoginCode(Long userId) {
        User user = userService.get(userId);
        String code = codes.issueNumeric(user, Purpose.LOGIN);
        mailer.send(user.getEmail(), templates.loginCode(user.getName(), code));
    }

    public void verifyLoginCode(Long userId, String code) {
        codes.verifyNumeric(userId, Purpose.LOGIN, code);
    }

    /** Primeiro passo para ativar: manda um código para provar que o e-mail recebe as mensagens. */
    @Transactional
    public void startTwoFactorSetup(Long userId) {
        User user = userService.get(userId);
        if (user.isTwoFactorEnabled()) {
            throw ApiException.conflict("TWO_FACTOR_ALREADY_ENABLED", "A verificação em duas etapas já está ativa.");
        }
        String code = codes.issueNumeric(user, Purpose.ENABLE_2FA);
        mailer.send(user.getEmail(), templates.enableTwoFactorCode(user.getName(), code));
    }

    /**
     * Ativa e encerra as OUTRAS sessões: quem já estava dentro sem o código precisa entrar de novo, agora com ele.
     * {@code noRollbackFor}: a tentativa errada do código precisa ficar gravada (limite de 5).
     */
    @Transactional(noRollbackFor = ApiException.class)
    public User confirmTwoFactorSetup(Long userId, String code, String currentSessionId) {
        User user = userService.get(userId);
        if (user.isTwoFactorEnabled()) {
            throw ApiException.conflict("TWO_FACTOR_ALREADY_ENABLED", "A verificação em duas etapas já está ativa.");
        }
        codes.verifyNumeric(userId, Purpose.ENABLE_2FA, code);
        user.enableTwoFactor();
        endSessions(user, currentSessionId);
        return user;
    }

    /** Desativar exige a senha: quem pegou uma sessão aberta não consegue tirar a proteção sozinho. */
    @Transactional
    public User disableTwoFactor(Long userId, String password) {
        User user = userService.get(userId);
        checkPassword(user, password);
        user.disableTwoFactor();
        return user;
    }

    private void checkPassword(User user, String password) {
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw ApiException.unprocessable("WRONG_PASSWORD", "A senha está incorreta.");
        }
    }

    /** Encerra as sessões do usuário, menos {@code keepSessionId} (null = todas). */
    private void endSessions(User user, String keepSessionId) {
        sessions.findByPrincipalName(user.getEmail()).keySet().stream()
                .filter(id -> !id.equals(keepSessionId))
                .forEach(sessions::deleteById);
    }
}
