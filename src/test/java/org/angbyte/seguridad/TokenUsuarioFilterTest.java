package org.angbyte.seguridad;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Token válido pasa con el usuario del token; ausente, vencido o mal firmado da 401; el verificador decide 403. */
class TokenUsuarioFilterTest {

    private static final String SECRETO = Base64.getEncoder().encodeToString("clave-de-prueba-para-hs512-0123456789".getBytes());
    private static final String OTRO = Base64.getEncoder().encodeToString("otra-clave-distinta-9876543210".getBytes());

    static String token(String secreto, String alg, String sub, long exp) throws Exception {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String cab = b64.encodeToString(("{\"alg\":\"" + alg + "\"}").getBytes(StandardCharsets.UTF_8));
        String datos = b64.encodeToString(("{\"sub\":\"" + sub + "\",\"exp\":" + exp + "}").getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA512");
        mac.init(new SecretKeySpec(TokenJwt.claveDe(secreto), "HmacSHA512"));
        String firma = b64.encodeToString(mac.doFinal((cab + "." + datos).getBytes(StandardCharsets.US_ASCII)));
        return cab + "." + datos + "." + firma;
    }

    private static long dentroDeUnaHora() {
        return Instant.now().getEpochSecond() + 3600;
    }

    @Test
    void tokenJwtValidaFirmaAlgoritmoYVigencia() throws Exception {
        TokenJwt jwt = new TokenJwt(SECRETO);
        long ahora = Instant.now().getEpochSecond();
        assertEquals(Optional.of("ana"), jwt.usuarioDe(token(SECRETO, "HS512", "ana", ahora + 60), ahora));
        assertTrue(jwt.usuarioDe(token(SECRETO, "HS512", "ana", ahora - 1), ahora).isEmpty(), "vencido");
        assertTrue(jwt.usuarioDe(token(OTRO, "HS512", "ana", ahora + 60), ahora).isEmpty(), "otra clave");
        assertTrue(jwt.usuarioDe(token(SECRETO, "HS256", "ana", ahora + 60), ahora).isEmpty(), "otro algoritmo");
        assertTrue(jwt.usuarioDe(token(SECRETO, "HS512", " ", ahora + 60), ahora).isEmpty(), "sin sub");
        assertTrue(jwt.usuarioDe("a.b", ahora).isEmpty(), "mal formado");
        assertFalse(new TokenJwt(null).tieneClave());
        assertFalse(new TokenJwt("").tieneClave());
    }

    @Test
    void sinClaveNoArranca() {
        assertThrows(IllegalStateException.class, () -> new TokenUsuarioFilter("", List.of(), null));
    }

    @Test
    void tokenValidoPasaConElUsuarioDelToken() throws Exception {
        Resultado r = correr(null, "/api/x", Map.of("Authorization", "Bearer " + token(SECRETO, "HS512", "ana", dentroDeUnaHora()),
                "user", "otro"));
        assertEquals(200, r.estado);
        assertEquals("ana", r.userEnCadena);
        assertEquals("ana", r.atributo);
    }

    @Test
    void sinTokenVencidoOFirmaMalaDan401() throws Exception {
        assertEquals(401, correr(null, "/api/x", Map.of()).estado);
        assertEquals(401, correr(null, "/api/x", Map.of("Authorization", "Bearer "
                + token(SECRETO, "HS512", "ana", Instant.now().getEpochSecond() - 5))).estado);
        Resultado mala = correr(null, "/api/x", Map.of("Authorization", "Bearer " + token(OTRO, "HS512", "ana", dentroDeUnaHora())));
        assertEquals(401, mala.estado);
        assertEquals("Bearer", mala.cabeceras.get("WWW-Authenticate"));
        assertTrue(mala.cuerpo.contains("\"mensaje\""));
        assertNull(mala.userEnCadena, "no llega a la cadena");
    }

    @Test
    void verificadorDecide403YRutaPublicaNoExigeToken() throws Exception {
        VerificadorAcceso soloAdmin = (req, usuario, tok) -> {
            if (!"admin".equals(usuario)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Sin rol");
        };
        Resultado prohibido = correr(soloAdmin, "/api/x",
                Map.of("Authorization", "Bearer " + token(SECRETO, "HS512", "ana", dentroDeUnaHora())));
        assertEquals(403, prohibido.estado);
        assertEquals("{\"mensaje\":\"Sin rol\"}", prohibido.cuerpo);
        assertEquals(200, correr(soloAdmin, "/api/x",
                Map.of("Authorization", "Bearer " + token(SECRETO, "HS512", "admin", dentroDeUnaHora()))).estado);
        assertEquals(200, correr(soloAdmin, "/actuator/health", Map.of()).estado);
    }

    @Test
    void configuracionPropia() throws Exception {
        String texto = "secreto-en-texto-plano-de-al-menos-32-bytes";
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(texto);
        p.getJwt().setCodificacionClave(TokenJwt.CodificacionClave.TEXTO);
        p.getJwt().setAlgoritmos(List.of("HS256"));
        p.getJwt().setClaimUsuario("usuario");
        p.setEncabezadoToken("X-Token");
        p.setPrefijoToken("");
        p.setEncabezadoUsuario("X-Usuario");
        p.setCampoMensaje("error");
        p.setMensajeNoAutorizado("Sin sesión");
        p.setRutasPublicas(List.of("/abierto/**"));
        long exp = dentroDeUnaHora();
        byte[] clave = texto.getBytes(StandardCharsets.UTF_8);
        String hs256 = tokenConClaim(clave, "HS256", "HmacSHA256", "usuario", "luis", exp);
        Resultado ok = correr(p, null, "/api/x", Map.of("X-Token", hs256, "X-Usuario", "otro", "user", "intacto"));
        assertEquals(200, ok.estado);
        assertEquals("luis", ok.atributo);
        assertEquals("luis", ok.encabezados.get("X-Usuario"));
        assertEquals("intacto", ok.encabezados.get("user"), "el encabezado por omisión no se toca");
        Resultado hs512 = correr(p, null, "/api/x", Map.of("X-Token",
                tokenConClaim(clave, "HS512", "HmacSHA512", "usuario", "luis", exp)));
        assertEquals(401, hs512.estado, "algoritmo no permitido");
        assertEquals("{\"error\":\"Sin sesión\"}", hs512.cuerpo);
        assertNull(hs512.cabeceras.get("WWW-Authenticate"), "solo con Authorization");
        assertEquals(401, correr(p, null, "/api/x", Map.of("Authorization", "Bearer " + hs256)).estado, "otro encabezado");
        assertEquals(401, correr(p, null, "/api/x", Map.of("X-Token",
                tokenConClaim(clave, "HS256", "HmacSHA256", "sub", "luis", exp))).estado, "sin el claim configurado");
        assertEquals(200, correr(p, null, "/abierto/a", Map.of()).estado);
        assertEquals(401, correr(p, null, "/actuator/health", Map.of()).estado, "rutas públicas reemplazadas");
    }

    @Test
    void sinEncabezadoDeUsuarioNoEnvuelve() throws Exception {
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(SECRETO);
        p.setEncabezadoUsuario("");
        Resultado r = correr(p, null, "/api/x", Map.of("Authorization", "bearer " + token(SECRETO, "HS512", "ana", dentroDeUnaHora()),
                "user", "otro"));
        assertEquals(200, r.estado, "prefijo sin distinguir mayúsculas");
        assertEquals("otro", r.userEnCadena);
        assertEquals("ana", r.atributo);
        assertThrows(IllegalArgumentException.class,
                () -> new TokenJwt(SECRETO, TokenJwt.CodificacionClave.BASE64, List.of("RS256"), "sub"));
    }

    static String tokenConClaim(byte[] clave, String alg, String mac, String claim, String valor, long exp) throws Exception {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String cab = b64.encodeToString(("{\"alg\":\"" + alg + "\"}").getBytes(StandardCharsets.UTF_8));
        String datos = b64.encodeToString(("{\"" + claim + "\":\"" + valor + "\",\"exp\":" + exp + "}").getBytes(StandardCharsets.UTF_8));
        Mac m = Mac.getInstance(mac);
        m.init(new SecretKeySpec(clave, mac));
        return cab + "." + datos + "." + b64.encodeToString(m.doFinal((cab + "." + datos).getBytes(StandardCharsets.US_ASCII)));
    }

    /** Token HS512 con los claims dados (JSON del payload tal cual). */
    static String tokenConDatos(String secreto, String json) throws Exception {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String cab = b64.encodeToString("{\"alg\":\"HS512\"}".getBytes(StandardCharsets.UTF_8));
        String datos = b64.encodeToString(json.getBytes(StandardCharsets.UTF_8));
        Mac m = Mac.getInstance("HmacSHA512");
        m.init(new SecretKeySpec(TokenJwt.claveDe(secreto), "HmacSHA512"));
        return cab + "." + datos + "." + b64.encodeToString(m.doFinal((cab + "." + datos).getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void nbfSeRespetaSiViene() throws Exception {
        TokenJwt jwt = new TokenJwt(SECRETO);
        long ahora = Instant.now().getEpochSecond();
        long exp = ahora + 600;
        assertTrue(jwt.usuarioDe(tokenConDatos(SECRETO, "{\"sub\":\"ana\",\"exp\":" + exp + ",\"nbf\":" + (ahora + 60) + "}"), ahora)
                .isEmpty(), "aún no vigente");
        assertTrue(jwt.usuarioDe(tokenConDatos(SECRETO, "{\"sub\":\"ana\",\"exp\":" + exp + ",\"nbf\":\"mañana\"}"), ahora)
                .isEmpty(), "nbf no numérico");
        assertEquals(Optional.of("ana"), jwt.usuarioDe(tokenConDatos(SECRETO,
                "{\"sub\":\"ana\",\"exp\":" + exp + ",\"nbf\":" + ahora + "}"), ahora), "vigente desde ahora");
        assertEquals(Optional.of("ana"), jwt.usuarioDe(tokenConDatos(SECRETO, "{\"sub\":\"ana\",\"exp\":" + exp + "}"), ahora),
                "sin nbf");
    }

    @Test
    void emisorYAudienciaSeExigenSoloSiSeConfiguran() throws Exception {
        long ahora = Instant.now().getEpochSecond();
        String exp = ",\"exp\":" + (ahora + 600) + "}";
        TokenJwt exige = new TokenJwt(SECRETO, TokenJwt.CodificacionClave.BASE64, List.of("HS512"), "sub", "auth", "buho");
        TokenJwt libre = new TokenJwt(SECRETO);
        String sinNada = tokenConDatos(SECRETO, "{\"sub\":\"ana\"" + exp);
        assertTrue(exige.usuarioDe(sinNada, ahora).isEmpty(), "sin iss ni aud");
        assertEquals(Optional.of("ana"), libre.usuarioDe(sinNada, ahora), "sin configurar no se exigen");
        assertTrue(exige.usuarioDe(tokenConDatos(SECRETO, "{\"sub\":\"ana\",\"iss\":\"otro\",\"aud\":\"buho\"" + exp), ahora)
                .isEmpty(), "otro emisor");
        assertTrue(exige.usuarioDe(tokenConDatos(SECRETO, "{\"sub\":\"ana\",\"iss\":\"auth\",\"aud\":\"otra\"" + exp), ahora)
                .isEmpty(), "otra audiencia");
        assertEquals(Optional.of("ana"), exige.usuarioDe(tokenConDatos(SECRETO,
                "{\"sub\":\"ana\",\"iss\":\"auth\",\"aud\":\"buho\"" + exp), ahora));
        assertEquals(Optional.of("ana"), exige.usuarioDe(tokenConDatos(SECRETO,
                "{\"sub\":\"ana\",\"iss\":\"auth\",\"aud\":[\"x\",\"buho\"]" + exp), ahora), "aud en lista");
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(SECRETO);
        p.getJwt().setEmisor("auth");
        p.getJwt().setAudiencia("buho");
        assertEquals(401, correr(p, null, "/api/x", Map.of("Authorization", "Bearer " + sinNada)).estado, "el filtro los exige");
    }

    @Test
    void avisosDeClaveCortaODescartada() {
        String de64 = Base64.getEncoder().encodeToString(new byte[64]);
        assertTrue(new TokenJwt(de64).avisosClave().isEmpty(), "64 bytes bastan para HS512");
        assertTrue(new TokenJwt(SECRETO).avisosClave().stream().anyMatch(a -> a.contains("HS512 pide al menos 64")));
        TokenJwt hs256 = new TokenJwt(Base64.getEncoder().encodeToString(new byte[32]), TokenJwt.CodificacionClave.BASE64,
                List.of("HS256"), "sub");
        assertTrue(hs256.avisosClave().isEmpty(), "32 bytes bastan para HS256");
        TokenJwt hs384 = new TokenJwt(Base64.getEncoder().encodeToString(new byte[40]), TokenJwt.CodificacionClave.BASE64,
                List.of("HS384"), "sub");
        assertTrue(hs384.avisosClave().stream().anyMatch(a -> a.contains("HS384 pide al menos 48")));
        assertTrue(new TokenJwt(de64 + "-_!").avisosClave().stream().anyMatch(a -> a.startsWith("BASE64 descartó 3")),
                "caracteres fuera del alfabeto");
        assertTrue(new TokenJwt(de64 + "AB").avisosClave().stream().anyMatch(a -> a.startsWith("BASE64 descartó 2")),
                "grupo incompleto");
        TokenJwt texto = new TokenJwt("x".repeat(64) + "-_!", TokenJwt.CodificacionClave.TEXTO, List.of("HS512"), "sub");
        assertTrue(texto.avisosClave().isEmpty(), "TEXTO no descarta nada");
    }

    @Test
    void motivoDelRechazoVaEnFineSinElToken() throws Exception {
        java.util.logging.Logger jul = java.util.logging.Logger.getLogger(TokenJwt.class.getName());
        List<String> mensajes = new ArrayList<>();
        java.util.logging.Handler h = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord r) {
                mensajes.add(r.getLevel() + " " + java.text.MessageFormat.format(r.getMessage(), r.getParameters()));
            }
            @Override public void flush() { }
            @Override public void close() { }
        };
        java.util.logging.Level antes = jul.getLevel();
        jul.setLevel(java.util.logging.Level.FINE);
        jul.addHandler(h);
        try {
            String malo = token(OTRO, "HS512", "ana", dentroDeUnaHora());
            assertTrue(new TokenJwt(SECRETO).usuarioDe(malo, Instant.now().getEpochSecond()).isEmpty());
            assertEquals(List.of("FINE [Seguridad] token rechazado: firma inválida"), mensajes);
            assertTrue(mensajes.stream().noneMatch(m -> m.contains(malo) || m.contains(malo.split("\\.")[2])));
        } finally {
            jul.removeHandler(h);
            jul.setLevel(antes);
        }
    }

    @Test
    void uriAmbiguaDa400AntesDeLasRutasPublicas() throws Exception {
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(SECRETO);
        // El contenedor normaliza a /api/x; la URI cruda parece pública.
        assertEquals(400, correr(p, null, "/actuator/../api/x", "/api/x", Map.of()).estado);
        assertEquals(400, correr(p, null, "/actuator/health;x=1/../../api/x", "/api/x", Map.of()).estado);
        assertEquals(400, correr(p, null, "/actuator/%2E%2E/api/x", "/api/x", Map.of()).estado);
        assertEquals(400, correr(p, null, "/actuator/..;/x", "/x", Map.of()).estado, "';' seguido de '..'");
        assertEquals(400, correr(p, null, "/actuator/%2e;/x", "/x", Map.of()).estado, "';' seguido de '%2e'");
        Resultado r = correr(p, null, "/actuator/..", "/", Map.of());
        assertEquals("{\"mensaje\":\"Ruta no válida\"}", r.cuerpo);
        assertNull(r.cabeceras.get("WWW-Authenticate"));
    }

    /** JSF agrega {@code ;jsessionid=...} solo: no es ambiguo y el token decide. */
    @Test
    void jsessionidEnLaUriNoDa400() throws Exception {
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(SECRETO);
        Resultado ok = correr(p, null, "/x;jsessionid=ABC", "/x", Map.of("Authorization",
                "Bearer " + token(SECRETO, "HS512", "ana", dentroDeUnaHora())));
        assertEquals(200, ok.estado, "token válido pasa");
        assertEquals("ana", ok.atributo);
        assertEquals(401, correr(p, null, "/x;jsessionid=ABC", "/x", Map.of()).estado, "sin token sigue exigiéndolo");
        assertEquals(400, correr(p, null, "/actuator;jsessionid=ABC/../x", "/x", Map.of()).estado,
                "con '..' detrás sigue en 400");
        assertEquals(200, correr(p, null, "/actuator/health;jsessionid=ABC", "/actuator/health", Map.of()).estado,
                "ruta pública con jsessionid");
    }

    @Test
    void rutaPublicaSeComparaContraElServletPath() throws Exception {
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(SECRETO);
        assertEquals(200, correr(p, null, "/%61ctuator/health", "/actuator/health", Map.of()).estado, "codificada, pública");
        assertEquals(401, correr(p, null, "/actuator/health", "/api/x", Map.of()).estado, "manda el servletPath");
        assertEquals(200, correr(p, null, "//actuator//health", "//actuator//health", Map.of()).estado, "barras dobles");
        assertEquals("/a/b", TokenUsuarioFilter.rutaDe(peticion("/ctx/a/b", "/ctx", null, null)), "sin servletPath usa la URI");
        assertEquals("/app/a", TokenUsuarioFilter.rutaDe(peticion("/ctx/app/a", "/ctx", "/app", "/a")), "servletPath + pathInfo");
    }

    @Test
    void rutaSensibleNoEscribeSusDatosEnElLog() {
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(SECRETO);
        p.setRutasSensibles(List.of(" /login/** ", ""));
        TokenUsuarioFilter filtro = new TokenUsuarioFilter(p, null);
        for (String uri : List.of("/ctx/login/ana/clave1", "/ctx//login//ana/clave1", "/ctx/login/ana/clave1/x")) {
            HttpServletRequest r = peticion(uri, "/ctx", uri.substring(4), null);
            assertEquals("/login/**", filtro.uriParaLog(r, TokenUsuarioFilter.rutaDe(r)), uri);
        }
        HttpServletRequest otra = peticion("/ctx/api/x", "/ctx", "/api/x", null);
        assertEquals("/ctx/api/x", filtro.uriParaLog(otra, TokenUsuarioFilter.rutaDe(otra)), "las demás salen completas");
    }

    private static HttpServletRequest peticion(String uri, String ctx, String servletPath, String pathInfo) {
        return (HttpServletRequest) Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (p, m, a) -> switch (m.getName()) {
                    case "getRequestURI" -> uri;
                    case "getContextPath" -> ctx;
                    case "getServletPath" -> servletPath;
                    case "getPathInfo" -> pathInfo;
                    default -> null;
                });
    }

    // ---------------------------------------------------------------- dobles sin dependencias

    private static final class Resultado {
        int estado = 200;
        String cuerpo = "";
        String userEnCadena;
        Object atributo;
        final Map<String, String> cabeceras = new HashMap<>();
        final Map<String, String> encabezados = new HashMap<>();
    }

    private static Resultado correr(VerificadorAcceso v, String ruta, Map<String, String> cabeceras) throws Exception {
        SeguridadTokenProperties p = new SeguridadTokenProperties();
        p.getJwt().setSecret(SECRETO);
        return correr(p, v, ruta, cabeceras);
    }

    private static Resultado correr(SeguridadTokenProperties props, VerificadorAcceso v, String ruta,
                                    Map<String, String> cabeceras) throws Exception {
        return correr(props, v, ruta, ruta, cabeceras);
    }

    /** {@code uri}: URI cruda sin el contexto; {@code servletPath}: la ruta que el contenedor ya normalizó. */
    private static Resultado correr(SeguridadTokenProperties props, VerificadorAcceso v, String uri, String servletPath,
                                    Map<String, String> cabeceras) throws Exception {
        TokenUsuarioFilter filtro = new TokenUsuarioFilter(props, v);
        Resultado r = new Resultado();
        Map<String, Object> atributos = new HashMap<>();
        HttpServletRequest req = (HttpServletRequest) Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (p, m, a) -> switch (m.getName()) {
                    case "getMethod" -> "GET";
                    case "getRequestURI" -> "/ctx" + uri;
                    case "getServletPath" -> servletPath;
                    case "getContextPath" -> "/ctx";
                    case "getRemoteAddr" -> "127.0.0.1";
                    case "getHeader" -> cabeceras.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase((String) a[0]))
                            .map(Map.Entry::getValue).findFirst().orElse(null);
                    case "getHeaderNames" -> Collections.enumeration(cabeceras.keySet());
                    case "getAttribute" -> atributos.get((String) a[0]);
                    case "setAttribute" -> { atributos.put((String) a[0], a[1]); yield null; }
                    case "removeAttribute" -> { atributos.remove((String) a[0]); yield null; }
                    case "getDispatcherType" -> jakarta.servlet.DispatcherType.REQUEST;
                    case "isAsyncStarted" -> false;
                    default -> null;
                });
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ServletOutputStream salida = new ServletOutputStream() {
            @Override public boolean isReady() { return true; }
            @Override public void setWriteListener(WriteListener l) { }
            @Override public void write(int b) { bytes.write(b); }
        };
        AtomicReference<Integer> estado = new AtomicReference<>(200);
        HttpServletResponse res = (HttpServletResponse) Proxy.newProxyInstance(HttpServletResponse.class.getClassLoader(),
                new Class<?>[]{HttpServletResponse.class}, (p, m, a) -> switch (m.getName()) {
                    case "setStatus" -> { estado.set((Integer) a[0]); yield null; }
                    case "setHeader" -> { r.cabeceras.put((String) a[0], (String) a[1]); yield null; }
                    case "getOutputStream" -> salida;
                    default -> null;
                });
        FilterChain cadena = (rq, rs) -> {
            HttpServletRequest h = (HttpServletRequest) rq;
            r.userEnCadena = h.getHeader("user");
            for (String n : List.of("user", "X-Usuario")) {
                r.encabezados.put(n, h.getHeader(n));
            }
            r.atributo = rq.getAttribute(UsuarioActual.ATRIBUTO);
        };
        filtro.doFilter(req, res, cadena);
        r.estado = estado.get();
        r.cuerpo = bytes.toString(StandardCharsets.UTF_8);
        return r;
    }
}
