package br.com.devleo.partecerta.security;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Limitador por "janela fixa": no máximo N requisições por chave a cada janela (ex.: 1 min).
 * Fica em memória, o que basta para uma instância só. Com várias instâncias, o limite passaria a valer
 * por instância; aí seria preciso guardar os contadores no Postgres ou num Redis.
 */
public class FixedWindowRateLimiter {

    private record Window(long id, AtomicInteger count) {}

    private final int limit;
    private final long windowMillis;
    private final Clock clock;
    /** Teto de chaves numa janela. Acima dele, chaves novas são recusadas até a janela virar. */
    static final int MAX_KEYS = 100_000;

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicLong cleanedWindow = new java.util.concurrent.atomic.AtomicLong(-1);

    public FixedWindowRateLimiter(int limit, Duration window, Clock clock) {
        this.limit = limit;
        this.windowMillis = window.toMillis();
        this.clock = clock;
    }

    /** Registra uma tentativa; devolve false se a chave passou do limite nesta janela. */
    public boolean tryAcquire(String key) {
        long current = clock.millis() / windowMillis;
        // limpeza das janelas antigas: uma vez por janela, por uma requisição só (não a cada chamada)
        long cleaned = cleanedWindow.get();
        if (cleaned != current && cleanedWindow.compareAndSet(cleaned, current)) {
            windows.values().removeIf(x -> x.id() != current);
        }
        if (!windows.containsKey(key) && windows.size() >= MAX_KEYS) {
            return false;   // endereços demais numa janela: quem é novo espera a próxima
        }
        Window w = windows.compute(key,
                (k, old) -> old == null || old.id() != current ? new Window(current, new AtomicInteger()) : old);
        return w.count().incrementAndGet() <= limit;
    }

    /** A chave já usou todas as tentativas desta janela (não conta uma nova). */
    public boolean isExhausted(String key) {
        Window w = windows.get(key);
        return w != null && w.id() == clock.millis() / windowMillis && w.count().get() >= limit;
    }

    /** Segundos até a janela atual acabar (vai no cabeçalho Retry-After). */
    public long secondsUntilReset() {
        long now = clock.millis();
        return Math.max(1, (windowMillis - now % windowMillis + 999) / 1000);
    }
}
