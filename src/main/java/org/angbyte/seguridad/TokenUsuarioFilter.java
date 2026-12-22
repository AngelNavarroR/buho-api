package org.angbyte.seguridad;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Exige un JWT válido y fija como usuario de la petición el del token (atributo {@link UsuarioActual#ATRIBUTO}
 * y, si está configurado, el encabezado de usuario, que reemplaza al que mande el cliente). Con un
 * {@link VerificadorAcceso} hace además su chequeo. Encabezados, algoritmos, claim, rutas públicas y forma
 * del error salen de {@link SeguridadTokenProperties}. Lo registra {@link SeguridadTokenAutoConfiguration}.
 */
public class TokenUsuarioFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(TokenUsuarioFilter.class);
    private static final AntPathMatcher PATRON = new AntPathMatcher();
    private static final ObjectMapper JSON = new ObjectMapper();

    private final TokenJwt token;
    private final List<String> rutasPublicas;
    private final List<String> rutasSensibles;
    private final VerificadorAcceso verificador;
    private final String encabezadoToken;
    private final String prefijoToken;
    private final String encabezadoUsuario;
    private final String campoMensaje;
    private final String mensajeNoAutorizado;

    /** Valores por omisión de {@link SeguridadTokenProperties} con esta clave y rutas públicas. */
    public TokenUsuarioFilter(String secreto, List<String> rutasPublicas, VerificadorAcceso verificador) {
        this(propiedades(secreto, rutasPublicas), verificador);
    }

    /** {@code verificador} puede ser nulo. Sin clave lanza IllegalStateException. */
    public TokenUsuarioFilter(SeguridadTokenProperties props, VerificadorAcceso verificador) {
        SeguridadTokenProperties.Jwt jwt = props.getJwt();
        this.token = new TokenJwt(jwt.getSecret(), jwt.getCodificacionClave(), jwt.getAlgoritmos(), jwt.getClaimUsuario(),
                jwt.getEmisor(), jwt.getAudiencia());
        if (!token.tieneClave()) {
            throw new IllegalStateException("buho.seguridad.exigir-token=true pero falta buho.seguridad.jwt.secret; "
                    + "defina la clave o apague el interruptor");
        }
        token.avisosClave().forEach(a -> LOG.warn("[Seguridad] buho.seguridad.jwt.secret: {}", a));
        this.rutasPublicas = patrones(props.getRutasPublicas());
        this.rutasSensibles = patrones(props.getRutasSensibles());
        this.verificador = verificador;
        this.encabezadoToken = texto(props.getEncabezadoToken(), "Authorization");
        this.prefijoToken = props.getPrefijoToken() == null ? "" : props.getPrefijoToken();
        this.encabezadoUsuario = props.getEncabezadoUsuario() == null ? "" : props.getEncabezadoUsuario().trim();
        this.campoMensaje = texto(props.getCampoMensaje(), "mensaje");
        this.mensajeNoAutorizado = texto(props.getMensajeNoAutorizado(), "No autorizado");
        LOG.info("[Seguridad] token obligatorio en {}; rutas públicas: {}; {}; verificador: {}", encabezadoToken,
                this.rutasPublicas, jwt, verificador == null ? "no" : verificador.getClass().getSimpleName());
    }

    private static SeguridadTokenProperties propiedades(String secreto, List<String> rutasPublicas) {
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(secreto);
        p.setRutasPublicas(rutasPublicas);
        return p;
    }

    private static List<String> patrones(List<String> valores) {
        return valores == null ? List.of() : valores.stream()
                .filter(s -> s != null && !s.isBlank()).map(String::trim).collect(Collectors.toList());
    }

    /** Lo que se escribe en el log: la URI, o el patrón si la ruta es sensible. */
    String uriParaLog(HttpServletRequest request, String ruta) {
        return rutasSensibles.stream().filter(p -> PATRON.match(p, ruta)).findFirst().orElseGet(request::getRequestURI);
    }

    private static String texto(String valor, String porOmision) {
        return valor == null || valor.isBlank() ? porOmision : valor.trim();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod());
    }

    /** URI con {@code ..} o {@code %2e} (también tras {@code ;}): puede leerse distinto aquí y en el destino. */
    static boolean uriAmbigua(String uri) {
        if (uri == null) {
            return false;
        }
        String u = uri.toLowerCase(Locale.ROOT);
        return u.contains("..") || u.contains("%2e");
    }

    /** Ruta dentro de la aplicación: servletPath + pathInfo (ya decodificados), con barras dobles y {@code .} limpiados. */
    static String rutaDe(HttpServletRequest request) {
        String servlet = request.getServletPath() == null ? "" : request.getServletPath();
        String info = request.getPathInfo() == null ? "" : request.getPathInfo();
        String ruta = servlet + info;
        if (ruta.isEmpty()) {
            String uri = request.getRequestURI() == null ? "" : request.getRequestURI();
            String ctx = request.getContextPath() == null ? "" : request.getContextPath();
            ruta = uri.startsWith(ctx) ? uri.substring(ctx.length()) : uri;
        }
        ruta = StringUtils.cleanPath(ruta.replaceAll("/{2,}", "/"));
        return ruta.startsWith("/") ? ruta : "/" + ruta;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (uriAmbigua(request.getRequestURI())) {
            LOG.warn("[Seguridad] 400 {} desde {}: URI con '..' o '%2e'", request.getMethod(), request.getRemoteAddr());
            rechazar(response, 400, "Ruta no válida");
            return;
        }
        String ruta = rutaDe(request);
        if (rutasPublicas.stream().anyMatch(p -> PATRON.match(p, ruta))) {
            chain.doFilter(request, response);
            return;
        }
        String bearer = tokenDe(request.getHeader(encabezadoToken));
        String usuario = bearer == null ? null : token.usuarioDe(bearer, Instant.now().getEpochSecond()).orElse(null);
        if (usuario == null) {
            LOG.warn("[Seguridad] 401 {} {} desde {}: token ausente, inválido o vencido",
                    request.getMethod(), uriParaLog(request, ruta), request.getRemoteAddr());
            rechazar(response, 401, mensajeNoAutorizado);
            return;
        }
        if (!encabezadoUsuario.isEmpty()) {
            String declarado = request.getHeader(encabezadoUsuario);
            if (declarado != null && !declarado.trim().equalsIgnoreCase(usuario)) {
                LOG.warn("[Seguridad] {}='{}' no coincide con el token ('{}'): se usa el del token en {} {}",
                        encabezadoUsuario, declarado, usuario, request.getMethod(), uriParaLog(request, ruta));
            }
        }
        if (verificador != null) {
            try {
                verificador.verificar(request, usuario, bearer);
            } catch (ResponseStatusException e) {
                rechazar(response, e.getStatusCode().value(), e.getReason());
                return;
            }
        }
        request.setAttribute(UsuarioActual.ATRIBUTO, usuario);
        chain.doFilter(encabezadoUsuario.isEmpty() ? request : new ConUsuario(request, encabezadoUsuario, usuario), response);
    }

    /** Token del valor del encabezado sin el prefijo; nulo si falta o no trae el prefijo. */
    private String tokenDe(String valor) {
        if (valor == null) {
            return null;
        }
        if (!prefijoToken.isEmpty() && !valor.regionMatches(true, 0, prefijoToken, 0, prefijoToken.length())) {
            return null;
        }
        String t = valor.substring(prefijoToken.length()).trim();
        return t.isEmpty() ? null : t;
    }

    private void rechazar(HttpServletResponse response, int estado, String mensaje) throws IOException {
        response.setStatus(estado);
        if (estado == 401 && "Authorization".equalsIgnoreCase(encabezadoToken)) {
            response.setHeader("WWW-Authenticate", prefijoToken.isBlank() ? "Bearer" : prefijoToken.trim());
        }
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(JSON.writeValueAsBytes(Map.of(campoMensaje, mensaje == null ? "" : mensaje)));
    }

    /** Petición cuyo encabezado de usuario es siempre el del token. */
    private static final class ConUsuario extends HttpServletRequestWrapper {
        private final String encabezado;
        private final String usuario;

        ConUsuario(HttpServletRequest request, String encabezado, String usuario) {
            super(request);
            this.encabezado = encabezado;
            this.usuario = usuario;
        }

        @Override
        public String getHeader(String nombre) {
            return encabezado.equalsIgnoreCase(nombre) ? usuario : super.getHeader(nombre);
        }

        @Override
        public Enumeration<String> getHeaders(String nombre) {
            return encabezado.equalsIgnoreCase(nombre) ? Collections.enumeration(List.of(usuario)) : super.getHeaders(nombre);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> nombres = Collections.list(super.getHeaderNames());
            return Collections.enumeration(Stream.concat(nombres.stream().filter(n -> !encabezado.equalsIgnoreCase(n)),
                    Stream.of(encabezado)).collect(Collectors.toList()));
        }
    }
}
