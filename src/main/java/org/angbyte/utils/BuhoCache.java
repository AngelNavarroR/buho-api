package org.angbyte.utils;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.angbyte.config.BuhoProperties;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Service
public class BuhoCache {

    private static final Duration FALLBACK_TTL = Duration.ofHours(20);          // 20h
    private static final Duration FALLBACK_CLEANUP = Duration.ofMinutes(10);    // 10m

    private final ConcurrentHashMap<String, CacheEntry> cache;
    private final long ttlMillis;
    private final long cleanupIntervalMillis;

    private ScheduledExecutorService scheduler;
    /** Mapper de resolverDto por entidad: {bean, toDto}, o vacío si no hay. Compartido por todos los repositorios. */
    private final ConcurrentHashMap<String, Object[]> mappers = new ConcurrentHashMap<>();

    public BuhoCache(BuhoProperties properties) {
        this.cache = new ConcurrentHashMap<>();

        Duration propTtlDur = properties.getCacheTtl();
        Duration propCleanupDur = properties.getCacheCleanupInterval();
        Long propTtlMs = properties.getCacheTtlMillis();
        Long propCleanupMs = properties.getCacheCleanupIntervalMillis();

        this.ttlMillis = (propTtlDur != null) ? propTtlDur.toMillis()
                : (propTtlMs != null && propTtlMs > 0) ? propTtlMs
                : FALLBACK_TTL.toMillis();

        this.cleanupIntervalMillis = (propCleanupDur != null) ? propCleanupDur.toMillis()
                : (propCleanupMs != null && propCleanupMs > 0) ? propCleanupMs
                : FALLBACK_CLEANUP.toMillis();
    }


    @PostConstruct
    private void init() {
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "buho-cache-cleaner");
            t.setDaemon(true);
            return t;
        });
        this.scheduler.scheduleAtFixedRate(this::cleanup, cleanupIntervalMillis, cleanupIntervalMillis, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    private void shutdown() {
        if (this.scheduler != null) {
            this.scheduler.shutdown();
            try {
                if (!this.scheduler.awaitTermination(3, TimeUnit.SECONDS)) {
                    this.scheduler.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                this.scheduler.shutdownNow();
            }
        }
    }

    public Object get(String key) {
        CacheEntry entry = cache.get(key);
        if (entry != null) {
            boolean expired = entry.isExpired();
            Utilities.logs(this, "Buscando en cache: " + key + " expired " + expired);
            if (expired) {
                cache.remove(key);
                return null;
            }
            return entry.getValue();
        }
        return null;
    }

    public boolean containsKey(String key) {
        CacheEntry entry = cache.get(key);
        if (entry == null) {
            return false;
        }
        if (entry.isExpired()) {
            cache.remove(key);
            return false;
        }
        return true;
    }

    public void add(String key, Object value) {
        add(key, value, ttlMillis);
    }

    public void add(String key, Object value, long durationMillis) {
        long ttl = durationMillis > 0 ? durationMillis : ttlMillis;
        cache.put(key, new CacheEntry(value, ttl));
    }

    public void clear() {
        cache.clear();
        mappers.clear();
    }

    /** Caché de mappers de resolverDto, por entidad. */
    public ConcurrentHashMap<String, Object[]> getMappers() {
        return mappers;
    }

    public int size() {
        return cache.size();
    }

    private void cleanup() {
        cache.entrySet().removeIf(entry -> entry.getValue().isExpired());
    }

    private static class CacheEntry {
        private final Object value;
        private final long expirationTime;

        CacheEntry(Object value, long durationMillis) {
            this.value = value;
            this.expirationTime = System.currentTimeMillis() + durationMillis;
        }

        Object getValue() {
            return value;
        }

        boolean isExpired() {
            return System.currentTimeMillis() > expirationTime;
        }
    }
}

