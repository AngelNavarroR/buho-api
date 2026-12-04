package org.angbyte.cliente;

import org.angbyte.model.BusquedaModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Array;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Cliente de un servicio remoto que expone los endpoints de búsqueda de buho-api ({@code findBy/page},
 * {@code findBy/count}, {@code findBy/exists}) para una entidad: por campo clave (uno o varios valores en lotes,
 * con caché opcional que también recuerda los ausentes), búsqueda libre paginada con total ({@code rootSize}),
 * conteo y existencia. Si el servicio no responde lanza la excepción que arme {@link Builder#errorSinServicio}
 * (por omisión 503). Se arma con {@link #para}.
 */
public final class ClienteBusquedaRemota<T> {

    private static final Logger LOG = LoggerFactory.getLogger(ClienteBusquedaRemota.class);
    /** Páginas que se piden como máximo por lote de claves cuando las páginas llegan llenas. */
    static final int MAX_PAGINAS_POR_LOTE = 10;
    /** Mensaje por omisión cuando el servicio no responde. */
    public static final String MSG_SIN_SERVICIO = "El servicio remoto no responde. Intente de nuevo en unos minutos.";
    /** Header con el total de filas que devuelve {@code findBy/page}. */
    public static final String HEADER_TOTAL = "rootSize";
    /** Header con el detalle del error que devuelve el servicio (HTTP 409). */
    public static final String HEADER_ERROR = "error";

    /** Filas de una búsqueda y total (header {@code rootSize}; si falta, el número de filas). */
    public record Pagina<T>(List<T> filas, long total) {
    }

    private record Entrada<T>(T fila, long vence) {
    }

    private final String base;
    private final String entidad;
    private final String campoClave;
    private final Class<T[]> tipoArreglo;
    private final Function<T, String> clave;
    private final RestTemplate rest;
    private final Consumer<HttpHeaders> encabezados;
    private final Function<RestClientException, RuntimeException> errorSinServicio;
    private final int lote;
    private final boolean conCache;
    private final int cacheMax;
    private final long vigenciaMs;
    private final long vigenciaAusenteMs;
    private final Map<String, Entrada<T>> cache = new ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    private ClienteBusquedaRemota(Builder<T> b) {
        if (b.url == null || b.url.isBlank()) {
            throw new IllegalArgumentException("ClienteBusquedaRemota: falta la url del servicio");
        }
        String u = b.url.trim().endsWith("/") ? b.url.trim() : b.url.trim() + "/";
        String r = b.rutaBusquedas.replaceAll("^/+|/+$", "");
        this.base = r.isEmpty() ? u : u + r + "/";
        this.entidad = b.entidad;
        this.campoClave = b.campoClave;
        this.tipoArreglo = (Class<T[]>) Array.newInstance(b.tipo, 0).getClass();
        this.clave = b.clave;
        this.encabezados = b.encabezados;
        this.errorSinServicio = b.errorSinServicio;
        this.lote = b.lote;
        this.conCache = b.conCache;
        this.cacheMax = b.cacheMax;
        this.vigenciaMs = b.vigencia.toMillis();
        this.vigenciaAusenteMs = b.vigenciaAusente.toMillis();
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout((int) b.conexion.toMillis());
        f.setReadTimeout((int) b.lectura.toMillis());
        this.rest = new RestTemplate(f);
        if (b.convertidores != null && !b.convertidores.isEmpty()) {
            rest.setMessageConverters(new ArrayList<>(b.convertidores));
        }
    }

    /**
     * Builder para filas de {@code tipo} de la entidad remota {@code entidad}; {@code campoClave} es el campo por
     * el que se busca en {@link #porClave} y {@code clave} lee ese valor de una fila.
     */
    public static <T> Builder<T> para(Class<T> tipo, String entidad, String campoClave, Function<T, String> clave) {
        return new Builder<>(Objects.requireNonNull(tipo), Objects.requireNonNull(entidad),
                Objects.requireNonNull(campoClave), Objects.requireNonNull(clave));
    }

    /** Base de los endpoints (url + ruta de búsquedas, terminada en /). */
    public String base() {
        return base;
    }

    public String entidad() {
        return entidad;
    }

    /** Fila cuyo campo clave es exactamente {@code valor}; null si no existe. */
    public T porClave(String valor) {
        if (valor == null || valor.isBlank()) {
            return null;
        }
        return porClaves(List.of(valor)).get(valor.trim());
    }

    /** Filas por valor del campo clave, una llamada por lote; las que no existen no salen en el mapa. */
    public Map<String, T> porClaves(Collection<String> valores) {
        Map<String, T> out = new HashMap<>();
        if (valores == null || valores.isEmpty()) {
            return out;
        }
        long ahora = System.currentTimeMillis();
        Set<String> unicas = new LinkedHashSet<>();
        for (String v : valores) {
            if (v != null && !v.isBlank()) {
                unicas.add(v.trim());
            }
        }
        List<String> faltan = new ArrayList<>();
        for (String v : unicas) {
            Entrada<T> e = conCache ? cache.get(v) : null;
            if (e != null && e.vence() > ahora) {
                if (e.fila() != null) {
                    out.put(v, e.fila());
                }
            } else {
                faltan.add(v);
            }
        }
        for (int i = 0; i < faltan.size(); i += lote) {
            List<String> parte = faltan.subList(i, Math.min(i + lote, faltan.size()));
            int tamPagina = parte.size() * 2;
            Map<String, T> halladas = new HashMap<>();
            // Si una página llega llena puede haber más filas (claves repetidas): se pide la
            // siguiente, hasta MAX_PAGINAS_POR_LOTE. Si aun así queda llena, el resultado está
            // truncado y las claves no halladas no se guardan como ausentes.
            boolean truncado = true;
            for (int pagina = 0; pagina < MAX_PAGINAS_POR_LOTE; pagina++) {
                BusquedaModel q = BusquedaModel.builder(entidad)
                        .whereCondition(campoClave, BusquedaModel.WhereCondition.in(new ArrayList<>(parte), false, false))
                        .first(pagina * tamPagina).pageSize(tamPagina)
                        .build();
                List<T> filas = buscar(q).filas();
                for (T f : filas) {
                    String v = f == null ? null : clave.apply(f);
                    if (v != null && !v.isBlank()) {
                        halladas.putIfAbsent(v.trim(), f);
                    }
                }
                if (filas.size() < tamPagina) {
                    truncado = false;
                    break;
                }
            }
            if (truncado) {
                LOG.warn("[BusquedaRemota] {} lote de {} claves truncado tras {} paginas; las no halladas no se guardan como ausentes",
                        entidad, parte.size(), MAX_PAGINAS_POR_LOTE);
            }
            if (conCache && cache.size() > cacheMax) {
                cache.clear();
            }
            long vence = System.currentTimeMillis();
            for (String v : parte) {
                T f = halladas.get(v);
                if (conCache && (f != null || !truncado)) {
                    cache.put(v, new Entrada<>(f, vence + (f != null ? vigenciaMs : vigenciaAusenteMs)));
                }
                if (f != null) {
                    out.put(v, f);
                }
            }
        }
        return out;
    }

    /** Búsqueda libre por {@code findBy/page} (sin caché); la entidad vacía se completa con la del cliente. */
    public Pagina<T> buscar(BusquedaModel q) {
        long t0 = System.currentTimeMillis();
        ResponseEntity<T[]> r = llamar("findBy/page", completar(q), tipoArreglo, t0);
        List<T> filas = r.getBody() == null ? new ArrayList<>() : new ArrayList<>(List.of(r.getBody()));
        long total = filas.size();
        String root = r.getHeaders().getFirst(HEADER_TOTAL);
        if (root != null) {
            try {
                total = Long.parseLong(root.trim());
            } catch (NumberFormatException e) {
                LOG.warn("[BusquedaRemota] {} {} inválido: {}", entidad, HEADER_TOTAL, root);
            }
        }
        LOG.debug("[BusquedaRemota] {} findBy/page {} filas en {} ms", entidad, filas.size(), System.currentTimeMillis() - t0);
        return new Pagina<>(filas, total);
    }

    /** Total de filas que cumplen {@code q} ({@code findBy/count}). */
    public long contar(BusquedaModel q) {
        Long n = llamar("findBy/count", completar(q), Long.class, System.currentTimeMillis()).getBody();
        return n == null ? 0L : n;
    }

    /** true si alguna fila cumple {@code q} ({@code findBy/exists}). */
    public boolean existe(BusquedaModel q) {
        return Boolean.TRUE.equals(llamar("findBy/exists", completar(q), Boolean.class, System.currentTimeMillis()).getBody());
    }

    /** Quita un valor de la caché (tras un alta o un cambio). */
    public void olvidar(String valor) {
        if (valor != null) {
            cache.remove(valor.trim());
        }
    }

    /** Vacía la caché y devuelve cuántas entradas tenía. */
    public int vaciarCache() {
        int n = cache.size();
        cache.clear();
        return n;
    }

    private BusquedaModel completar(BusquedaModel q) {
        Objects.requireNonNull(q, "BusquedaModel");
        if (q.getEntity() == null || q.getEntity().isBlank()) {
            q.setEntity(entidad);
        }
        return q;
    }

    private <R> ResponseEntity<R> llamar(String ruta, BusquedaModel q, Class<R> tipo, long t0) {
        try {
            HttpHeaders h = new HttpHeaders();
            h.setContentType(MediaType.APPLICATION_JSON);
            if (encabezados != null) {
                encabezados.accept(h);
            }
            return rest.exchange(base + ruta, HttpMethod.POST, new HttpEntity<>(q, h), tipo);
        } catch (RestClientException e) {
            String detalle = e.getMessage();
            if (e instanceof RestClientResponseException re && re.getResponseHeaders() != null
                    && re.getResponseHeaders().getFirst(HEADER_ERROR) != null) {
                detalle = re.getStatusCode().value() + " " + re.getResponseHeaders().getFirst(HEADER_ERROR);
            }
            LOG.warn("[BusquedaRemota] {} sin respuesta en {}{} ({} ms): {}", entidad, base, ruta,
                    System.currentTimeMillis() - t0, detalle);
            throw errorSinServicio.apply(e);
        }
    }

    public static final class Builder<T> {
        private final Class<T> tipo;
        private final String entidad;
        private final String campoClave;
        private final Function<T, String> clave;
        private String url;
        private String rutaBusquedas = "filters";
        private Duration conexion = Duration.ofSeconds(3);
        private Duration lectura = Duration.ofSeconds(15);
        private Duration vigencia = Duration.ofMinutes(10);
        private Duration vigenciaAusente = Duration.ofMinutes(1);
        private boolean conCache = true;
        private int lote = 200;
        private int cacheMax = 20_000;
        private List<HttpMessageConverter<?>> convertidores;
        private Consumer<HttpHeaders> encabezados;
        private Function<RestClientException, RuntimeException> errorSinServicio =
                e -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, MSG_SIN_SERVICIO);

        private Builder(Class<T> tipo, String entidad, String campoClave, Function<T, String> clave) {
            this.tipo = tipo;
            this.entidad = entidad;
            this.campoClave = campoClave;
            this.clave = clave;
        }

        /** Url base del servicio (obligatoria). */
        public Builder<T> url(String url) {
            this.url = url;
            return this;
        }

        /** Ruta de los endpoints de búsqueda en el servicio ({@code buho.path}); por omisión {@code filters}. */
        public Builder<T> rutaBusquedas(String ruta) {
            this.rutaBusquedas = Objects.requireNonNull(ruta);
            return this;
        }

        /** Por omisión 3 s de conexión y 15 s de lectura. */
        public Builder<T> timeouts(Duration conexion, Duration lectura) {
            this.conexion = Objects.requireNonNull(conexion);
            this.lectura = Objects.requireNonNull(lectura);
            return this;
        }

        /** Vigencia en caché de las halladas (10 min) y de las ausentes (1 min). */
        public Builder<T> vigencia(Duration halladas, Duration ausentes) {
            this.vigencia = Objects.requireNonNull(halladas);
            this.vigenciaAusente = Objects.requireNonNull(ausentes);
            return this;
        }

        /** Sin caché: cada {@link ClienteBusquedaRemota#porClave} consulta el servicio. */
        public Builder<T> sinCache() {
            this.conCache = false;
            return this;
        }

        /** Valores por llamada (200) y tope de la caché antes de vaciarla (20 000). */
        public Builder<T> lote(int lote, int cacheMax) {
            if (lote < 1 || cacheMax < 1) {
                throw new IllegalArgumentException("lote y cacheMax deben ser mayores que 0");
            }
            this.lote = lote;
            this.cacheMax = cacheMax;
            return this;
        }

        /** Convertidores del RestTemplate (p. ej. los del RestTemplate de la aplicación). */
        public Builder<T> convertidores(List<HttpMessageConverter<?>> convertidores) {
            this.convertidores = convertidores;
            return this;
        }

        /** Completa los headers de cada llamada (p. ej. el Bearer de la petición en curso). */
        public Builder<T> encabezados(Consumer<HttpHeaders> encabezados) {
            this.encabezados = encabezados;
            return this;
        }

        /** Excepción a lanzar si el servicio no responde o devuelve error; por omisión 503 con {@link #MSG_SIN_SERVICIO}. */
        public Builder<T> errorSinServicio(Function<RestClientException, RuntimeException> error) {
            this.errorSinServicio = Objects.requireNonNull(error);
            return this;
        }

        /** Atajo: 503 con este mensaje cuando el servicio no responde. */
        public Builder<T> mensajeSinServicio(String mensaje) {
            Objects.requireNonNull(mensaje);
            this.errorSinServicio = e -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, mensaje);
            return this;
        }

        public ClienteBusquedaRemota<T> build() {
            return new ClienteBusquedaRemota<>(this);
        }
    }
}
