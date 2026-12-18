package com.nexora.nexora_crypto_api.security;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;

class TokenBucketRateLimiterTest {

    private final AtomicLong nanos = new AtomicLong(0);
    private final LongSupplier clock = nanos::get;

    private TokenBucketRateLimiter limiter(long capacity, long windowSeconds) {
        return new TokenBucketRateLimiter(capacity, Duration.ofSeconds(windowSeconds), clock);
    }

    private void advanceSeconds(long seconds) {
        nanos.addAndGet(Duration.ofSeconds(seconds).toNanos());
    }

    @Test
    void shouldAllowUpToCapacityThenBlock() {
        TokenBucketRateLimiter limiter = limiter(3, 60);

        assertThat(limiter.tryAcquire("ip")).isTrue();
        assertThat(limiter.tryAcquire("ip")).isTrue();
        assertThat(limiter.tryAcquire("ip")).isTrue();
        assertThat(limiter.tryAcquire("ip")).isFalse();
    }

    @Test
    void shouldTrackEachKeyIndependently() {
        TokenBucketRateLimiter limiter = limiter(1, 60);

        assertThat(limiter.tryAcquire("1.1.1.1")).isTrue();
        assertThat(limiter.tryAcquire("1.1.1.1")).isFalse();
        // Une autre IP n'est pas affectée
        assertThat(limiter.tryAcquire("2.2.2.2")).isTrue();
    }

    @Test
    void shouldRefillFullyAfterTheWindow() {
        TokenBucketRateLimiter limiter = limiter(3, 60);
        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire("ip");
        }
        assertThat(limiter.tryAcquire("ip")).isFalse();

        advanceSeconds(60);

        assertThat(limiter.tryAcquire("ip")).isTrue();
    }

    @Test
    void shouldEvictLeastRecentlyUsedKeysWhenFull() {
        TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(1, Duration.ofSeconds(60), clock, 2);

        limiter.tryAcquire("a");
        limiter.tryAcquire("b");
        limiter.tryAcquire("c"); // la clé la plus ancienne ("a") est évincée

        assertThat(limiter.size()).isEqualTo(2);
        // "a" repart d'une réserve pleine : la mémoire reste bornée
        assertThat(limiter.tryAcquire("a")).isTrue();
    }

    @Test
    void shouldRefillProgressively() {
        TokenBucketRateLimiter limiter = limiter(3, 60);
        for (int i = 0; i < 3; i++) {
            limiter.tryAcquire("ip");
        }

        // Un tiers de la fenêtre  un seul jeton régénéré
        advanceSeconds(20);

        assertThat(limiter.tryAcquire("ip")).isTrue();
        assertThat(limiter.tryAcquire("ip")).isFalse();
    }
}
