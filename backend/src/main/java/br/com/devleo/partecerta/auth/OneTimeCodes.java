package br.com.devleo.partecerta.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.devleo.partecerta.auth.OneTimeCode.Purpose;
import br.com.devleo.partecerta.common.error.ApiException;
import br.com.devleo.partecerta.user.User;
import br.com.devleo.partecerta.user.UserRepository;

/**
 * Gera e confere os códigos de uso único.
 *
 * <ul>
 * <li>Códigos de 6 dígitos (login e ativação da verificação em duas etapas): valem 10 minutos e aceitam
 * 5 tentativas. Pedir um novo invalida o anterior, e cada usuário pode pedir no máximo 5 a cada 15 minutos.</li>
 * <li>Token do link de redefinição de senha: 32 bytes aleatórios, vale 30 minutos.</li>
 * </ul>
 */
@Service
public class OneTimeCodes {

    static final int MAX_ATTEMPTS = 5;
    static final int MAX_CODES_PER_WINDOW = 5;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final Duration CODE_TTL = Duration.ofMinutes(10);
    static final Duration RESET_TTL = Duration.ofMinutes(30);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final OneTimeCodeRepository codes;
    private final UserRepository users;
    private final Clock clock;

    public OneTimeCodes(OneTimeCodeRepository codes, UserRepository users) {
        this.codes = codes;
        this.users = users;
        this.clock = Clock.systemUTC();
    }

    /** Novo código de 6 dígitos para o usuário. Devolve o código em claro, para ir no e-mail. */
    @Transactional
    public String issueNumeric(User user, Purpose purpose) {
        Instant now = clock.instant();
        requireBelowCap(user, purpose, now);
        String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
        save(user, purpose, code, now.plus(CODE_TTL), now);
        return code;
    }

    /**
     * Novo token para o link de redefinição de senha. Mesmo limite dos códigos (5 a cada 15 minutos), mas sem
     * erro: passou do limite, volta vazio e quem pediu recebe a resposta de sempre.
     */
    @Transactional
    public Optional<String> issueResetToken(User user) {
        lock(user.getId());
        if (overCap(user, Purpose.PASSWORD_RESET, clock.instant())) {
            return Optional.empty();
        }
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        save(user, Purpose.PASSWORD_RESET, token, now.plus(RESET_TTL), now);
        return Optional.of(token);
    }

    /**
     * Confere o código de 6 dígitos mais recente do usuário. Errar conta tentativa; na quinta errada o código
     * deixa de valer. {@code noRollbackFor}: a tentativa errada precisa ficar gravada mesmo com a exceção.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public void verifyNumeric(Long userId, Purpose purpose, String code) {
        Instant now = clock.instant();
        lock(userId);
        OneTimeCode current = codes.findOpen(userId, purpose).stream()
                .findFirst()
                .filter(c -> c.isUsable(now))
                .orElseThrow(() -> ApiException.unprocessable("CODE_EXPIRED",
                        "O código expirou. Peça um novo."));
        if (matches(current, code)) {
            current.markUsed(now);
            return;
        }
        if (current.registerAttempt() >= MAX_ATTEMPTS) {
            current.markUsed(now);
            throw ApiException.unprocessable("CODE_EXPIRED", "Muitas tentativas erradas. Peça um novo código.");
        }
        throw ApiException.unprocessable("INVALID_CODE", "Código incorreto.");
    }

    /** Invalida os códigos ainda abertos de um propósito (ex.: links de redefinição, depois de trocar a senha). */
    @Transactional
    public void invalidate(User user, Purpose purpose) {
        codes.invalidateOpen(user.getId(), purpose, clock.instant());
    }

    /** Usa o token de redefinição de senha e devolve o dono dele. */
    @Transactional
    public User consumeResetToken(String token) {
        Instant now = clock.instant();
        OneTimeCode code = codes.findByPurposeAndHash(Purpose.PASSWORD_RESET, hash(token))
                .filter(c -> c.isUsable(now))
                .orElseThrow(() -> ApiException.unprocessable("INVALID_RESET_TOKEN",
                        "Este link de redefinição é inválido ou expirou. Peça um novo."));
        code.markUsed(now);
        return code.getUser();
    }

    /** Limpeza: códigos vencidos há mais de um dia não servem nem para auditoria. */
    @Scheduled(cron = "0 17 3 * * *")
    @Transactional
    public void purgeExpired() {
        codes.deleteExpiredBefore(clock.instant().minus(Duration.ofDays(1)));
    }

    /**
     * Trava a conta e confere a cota. Sem a trava, pedidos ao mesmo tempo leriam a mesma contagem e passariam
     * todos; com ela, cada um espera o anterior terminar e vê o código que ele criou.
     */
    private void requireBelowCap(User user, Purpose purpose, Instant now) {
        lock(user.getId());
        if (overCap(user, purpose, now)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_CODES",
                    "Você pediu muitos códigos. Aguarde alguns minutos e tente de novo.");
        }
    }

    private boolean overCap(User user, Purpose purpose, Instant now) {
        return codes.countByUserIdAndPurposeAndCreatedAtAfter(user.getId(), purpose, now.minus(WINDOW))
                >= MAX_CODES_PER_WINDOW;
    }

    /** Tentativas ao mesmo tempo esperam umas às outras: cada uma vê o contador que a anterior gravou. */
    private void lock(Long userId) {
        users.lockById(userId);
    }

    private void save(User user, Purpose purpose, String plain, Instant expiresAt, Instant now) {
        codes.invalidateOpen(user.getId(), purpose, now);
        codes.save(new OneTimeCode(user, purpose, hash(plain), expiresAt));
    }

    private static boolean matches(OneTimeCode code, String plain) {
        if (plain == null) {
            return false;
        }
        return MessageDigest.isEqual(code.getCodeHash().getBytes(StandardCharsets.US_ASCII),
                hash(plain.replaceAll("\\s", "")).getBytes(StandardCharsets.US_ASCII));
    }

    static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
