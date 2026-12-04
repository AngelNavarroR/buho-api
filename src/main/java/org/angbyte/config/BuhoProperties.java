package org.angbyte.config;

import jakarta.annotation.PostConstruct;
import org.angbyte.utils.Variables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "buho")
public class BuhoProperties {

    private static final Logger log = LoggerFactory.getLogger(BuhoProperties.class);
    private boolean debug;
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

    /** Funciones SQL que se aceptan en {@code functions} (clave distinta del valor). Sin distinguir mayúsculas. */
    private List<String> funcionesPermitidas = new ArrayList<>(List.of("count", "sum", "avg", "min", "max",
            "upper", "lower", "trim", "length", "coalesce", "concat", "abs", "round", "date_trunc", "extract"));

    /** Tope de pageSize en las búsquedas; 0 = sin tope. Con tope, una búsqueda sin pageSize responde 409. */
    private int pageSizeMaximo = 0;

    /** Entidades que se pueden consultar o escribir (también en los joins). Vacía = todas. */
    private List<String> entidadesPermitidas = new ArrayList<>();

    /** Escritura por REST (/save/entiti, /save/entiti/map y /eliminar/entiti). */
    private final Escritura escritura = new Escritura();

    public static class Escritura {
        /** false: los endpoints de escritura responden 403 sin tocar la base. */
        private boolean habilitada = true;

        public boolean isHabilitada() {
            return habilitada;
        }

        public void setHabilitada(boolean habilitada) {
            this.habilitada = habilitada;
        }
    }

    public List<String> getFuncionesPermitidas() {
        return funcionesPermitidas;
    }

    public void setFuncionesPermitidas(List<String> funcionesPermitidas) {
        this.funcionesPermitidas = funcionesPermitidas == null ? new ArrayList<>() : funcionesPermitidas;
    }

    public int getPageSizeMaximo() {
        return pageSizeMaximo;
    }

    public void setPageSizeMaximo(int pageSizeMaximo) {
        this.pageSizeMaximo = pageSizeMaximo;
    }

    public List<String> getEntidadesPermitidas() {
        return entidadesPermitidas;
    }

    public void setEntidadesPermitidas(List<String> entidadesPermitidas) {
        this.entidadesPermitidas = entidadesPermitidas == null ? new ArrayList<>() : entidadesPermitidas;
    }

    public Escritura getEscritura() {
        return escritura;
    }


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