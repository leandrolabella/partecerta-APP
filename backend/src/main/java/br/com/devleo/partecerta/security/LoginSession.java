package br.com.devleo.partecerta.security;

import java.time.Duration;
import java.time.Instant;

import org.springframework.session.security.web.authentication.SpringSessionRememberMeServices;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * Por quanto tempo um login vale. Há dois prazos: sem uso (renovado a cada acesso) e total, contado do login, que
 * nem o uso diário estende. O total garante que um cookie roubado não valha para sempre.
 */
public final class LoginSession {

    /** Sem uso, login comum. */
    public static final Duration IDLE = Duration.ofDays(30);
    /** Sem uso, com "lembrar de mim". */
    public static final Duration IDLE_REMEMBERED = Duration.ofDays(90);
    /** Total, desde o login. */
    public static final Duration MAX_AGE = Duration.ofDays(180);

    static final String STARTED_AT = LoginSession.class.getName() + ".STARTED_AT";
    private static final String REMEMBERED = LoginSession.class.getName() + ".REMEMBERED";
    static final String USER_ID = LoginSession.class.getName() + ".USER_ID";
    static final String CREDENTIALS_VERSION = LoginSession.class.getName() + ".CREDENTIALS_VERSION";

    private LoginSession() {}

    /**
     * Marca o início do login. Sempre grava os dois prazos: a sessão pode ser a de um login anterior neste
     * navegador, e o que vale é a escolha de agora.
     */
    public static void start(HttpServletRequest request, boolean remember, long userId, int credentialsVersion) {
        HttpSession session = request.getSession(true);
        session.setAttribute(USER_ID, userId);
        session.setAttribute(CREDENTIALS_VERSION, credentialsVersion);
        session.setAttribute(STARTED_AT, Instant.now().toEpochMilli());
        session.setAttribute(REMEMBERED, remember);
        session.setMaxInactiveInterval((int) (remember ? IDLE_REMEMBERED : IDLE).toSeconds());
        keepCookie(request, remember);
    }

    /** Troca o id da sessão atual: uma cópia antiga do cookie deixa de valer, e este aparelho continua conectado. */
    public static void rotateId(HttpServletRequest request) {
        HttpSession session = request.getSession();
        keepCookie(request, Boolean.TRUE.equals(session.getAttribute(REMEMBERED)));
        request.changeSessionId();
    }

    /** Depois de trocar a senha ou ativar as duas etapas nesta sessão: ela continua valendo com a versão nova. */
    public static void keepAfterCredentialsChange(HttpServletRequest request, int newVersion) {
        request.getSession().setAttribute(CREDENTIALS_VERSION, newVersion);
        rotateId(request);
    }

    /**
     * O login é de antes da última troca de senha ou ativação das duas etapas. Vale também para o login que
     * estava em andamento quando a troca aconteceu: ele guardou a versão lida antes de conferir a senha.
     * Sessões abertas antes desta regra não têm a marca e seguem valendo.
     */
    static boolean isRevoked(HttpSession session, java.util.function.LongFunction<java.util.Optional<Integer>> current) {
        if (session.getAttribute(USER_ID) instanceof Long userId
                && session.getAttribute(CREDENTIALS_VERSION) instanceof Integer version) {
            return !current.apply(userId).map(version::equals).orElse(false);
        }
        return false;
    }

    static boolean isExpired(HttpSession session, Instant now) {
        // sessões abertas antes desta regra não têm a marca: vale a criação
        long start = session.getAttribute(STARTED_AT) instanceof Long marked ? marked : session.getCreationTime();
        return now.isAfter(Instant.ofEpochMilli(start).plus(MAX_AGE));
    }

    /** Com este atributo, o Spring Session grava o cookie com validade; sem ele, o cookie some ao fechar o navegador. */
    private static void keepCookie(HttpServletRequest request, boolean remember) {
        if (remember) {
            request.setAttribute(SpringSessionRememberMeServices.REMEMBER_ME_LOGIN_ATTR, true);
        }
    }
}
