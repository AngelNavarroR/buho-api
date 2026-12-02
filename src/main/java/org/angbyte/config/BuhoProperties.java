package org.angbyte.config;

import jakarta.annotation.PostConstruct;
import jakarta.validation.constraints.Pattern;
import org.angbyte.utils.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "buho")
public class BuhoProperties {

    private static final Logger log = LoggerFactory.getLogger(BuhoProperties.class);
    private boolean debug;
    @Pattern(regexp = "^/.*", message = "El path debe comenzar con '/'")
    private String path;
    private Long cacheTtlMillis;
    private Long cacheCleanupIntervalMillis;
    private Duration cacheTtl;
    private Duration cacheCleanupInterval;

    /**
     * Milisegundos a partir de los cuales una busqueda paginada se considera lenta y se revisa si
     * le falta un indice. 0 o negativo desactiva el aviso. Por defecto 1500 ms.
     */
    private long avisoIndiceMillis = 1500;


    @PostConstruct
    public void init() {
        Variables.debug = debug;
        log.info("Configuración de BuhoProperties cargada");
        log.debug("Debug: {}", debug);
        log.debug("Path base: {}", path);
    }

    public long getAvisoIndiceMillis() {
        return avisoIndiceMillis;
    }

    public void setAvisoIndiceMillis(long avisoIndiceMillis) {
        this.avisoIndiceMillis = avisoIndiceMillis;
    }

    public boolean isDebug() {
        return debug;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    public String getPath() {
        if (path == null || path.trim().isEmpty()) {
            this.path = "/filters";
        } else if (!path.startsWith("/")) {
            this.path = "/" + path;
        }
        return this.path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public Long getCacheTtlMillis() {
        return cacheTtlMillis;
    }

    public void setCacheTtlMillis(Long cacheTtlMillis) {
        this.cacheTtlMillis = cacheTtlMillis;
    }

    public Long getCacheCleanupIntervalMillis() {
        return cacheCleanupIntervalMillis;
    }

    public void setCacheCleanupIntervalMillis(Long cacheCleanupIntervalMillis) {
        this.cacheCleanupIntervalMillis = cacheCleanupIntervalMillis;
    }

    public Duration getCacheTtl() {
        return cacheTtl;
    }

    public void setCacheTtl(Duration cacheTtl) {
        this.cacheTtl = cacheTtl;
    }

    public Duration getCacheCleanupInterval() {
        return cacheCleanupInterval;
    }

    public void setCacheCleanupInterval(Duration cacheCleanupInterval) {
        this.cacheCleanupInterval = cacheCleanupInterval;
    }

    @Override
    public String toString() {
        return "BuhoProperties{" + "debug=" + debug + ", path='" + path + '\'' + '}';
    }
}