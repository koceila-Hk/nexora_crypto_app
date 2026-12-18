package com.nexora.nexora_crypto_api.security;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Limiteur de débit « token bucket » en mémoire, une réserve de jetons par clé (ex. une IP).
 * Chaque appel consomme un jeton ; les jetons se régénèrent progressivement jusqu'à la capacité.
 * Le nombre de clés suivies est borné (éviction LRU) pour ne pas saturer la mémoire.
 * L'horloge est injectable pour des tests déterministes.
 */
public class TokenBucketRateLimiter {

    private static final int DEFAULT_MAX_KEYS = 100_000;

    private final double capacity;
    private final double tokensPerNano;
    private final LongSupplier nanoClock;
    private final Map<String, Bucket> buckets;

    public TokenBucketRateLimiter(long capacity, Duration refillPeriod, LongSupplier nanoClock) {
        this(capacity, refillPeriod, nanoClock, DEFAULT_MAX_KEYS);
    }

    public TokenBucketRateLimiter(long capacity, Duration refillPeriod, LongSupplier nanoClock, int maxKeys) {
        if (capacity < 1 || refillPeriod.isZero() || refillPeriod.isNegative() || maxKeys < 1) {
            throw new IllegalArgumentException("Capacité >= 1, période de recharge > 0 et maxKeys >= 1 requis");
        }
        this.capacity = capacity;
        this.tokensPerNano = (double) capacity / refillPeriod.toNanos();
        this.nanoClock = nanoClock;
        // LinkedHashMap en ordre d'accès : les clés les moins récemment vues sont évincées
        this.buckets = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
                return size() > maxKeys;
            }
        });
    }

    /** Consomme un jeton pour cette clé. false si le quota est épuisé. */
    public boolean tryAcquire(String key) {
        Bucket bucket;
        synchronized (buckets) {
            bucket = buckets.computeIfAbsent(key, k -> new Bucket(capacity, nanoClock.getAsLong()));
        }
        synchronized (bucket) {
            long now = nanoClock.getAsLong();
            bucket.tokens = Math.min(capacity, bucket.tokens + (now - bucket.lastRefillNanos) * tokensPerNano);
            bucket.lastRefillNanos = now;
            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0;
                return true;
            }
            return false;
        }
    }

    /** Nombre de clés actuellement suivies (pour les tests). */
    int size() {
        return buckets.size();
    }

    private static final class Bucket {
        private double tokens;
        private long lastRefillNanos;

        private Bucket(double tokens, long lastRefillNanos) {
            this.tokens = tokens;
            this.lastRefillNanos = lastRefillNanos;
        }
    }
}
