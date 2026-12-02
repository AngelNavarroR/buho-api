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
        TokenUsuarioFilter filtro = new TokenUsuarioFilter(props, v);
        Resultado r = new Resultado();
        Map<String, Object> atributos = new HashMap<>();
        HttpServletRequest req = (HttpServletRequest) Proxy.newProxyInstance(HttpServletRequest.class.getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (p, m, a) -> switch (m.getName()) {
                    case "getMethod" -> "GET";
                    case "getRequestURI" -> "/ctx" + ruta;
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
