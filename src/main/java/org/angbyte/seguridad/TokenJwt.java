package org.angbyte.seguridad;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Valida tokens JWT firmados con HMAC (HS256, HS384 o HS512) y devuelve el usuario de un claim.
 * Comprueba firma, algoritmo permitido, {@code exp}, {@code nbf} si viene y, si se configuran,
 * {@code iss} y {@code aud}; cualquier fallo da vacío y su motivo (sin el token) va al log en FINE.
 */
public final class TokenJwt {

    private static final Logger LOG = Logger.getLogger(TokenJwt.class.getName());
    /** Algoritmo JWT y su nombre en {@link Mac}. */
    private static final Map<String, String> MACS = Map.of("HS256", "HmacSHA256", "HS384", "HmacSHA384", "HS512", "HmacSHA512");
    /** Bytes mínimos de la clave por algoritmo (RFC 7518, 3.2). */
    private static final Map<String, Integer> MINIMOS = Map.of("HS256", 32, "HS384", 48, "HS512", 64);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final byte[] clave;
    private final Set<String> algoritmos;
    private final String claimUsuario;
    private final String emisor;
    private final String audiencia;
    private final List<String> avisosClave;

    /** HS512, usuario en {@code sub} y clave en base64. */
    public TokenJwt(String secreto) {
        this(secreto, CodificacionClave.BASE64, List.of("HS512"), "sub");
    }

    /** {@code algoritmos} vacío o nulo = HS512; {@code claimUsuario} vacío = {@code sub}. */
    public TokenJwt(String secreto, CodificacionClave codificacion, List<String> algoritmos, String claimUsuario) {
        this(secreto, codificacion, algoritmos, claimUsuario, null, null);
    }

    /** Como el anterior; {@code emisor} y {@code audiencia} no vacíos exigen {@code iss} y {@code aud}. */
    public TokenJwt(String secreto, CodificacionClave codificacion, List<String> algoritmos, String claimUsuario,
                    String emisor, String audiencia) {
        CodificacionClave cod = codificacion == null ? CodificacionClave.BASE64 : codificacion;
        this.clave = claveDe(secreto, cod);
        Set<String> algs = algoritmos == null ? Set.of() : algoritmos.stream()
                .filter(a -> a != null && !a.isBlank()).map(a -> a.trim().toUpperCase()).collect(Collectors.toSet());
        for (String a : algs) {
            if (!MACS.containsKey(a)) {
                throw new IllegalArgumentException("Algoritmo JWT no soportado: " + a + " (use " + MACS.keySet() + ")");
            }
        }
        this.algoritmos = algs.isEmpty() ? Set.of("HS512") : Set.copyOf(algs);
        this.claimUsuario = claimUsuario == null || claimUsuario.isBlank() ? "sub" : claimUsuario.trim();
        this.emisor = emisor == null || emisor.isBlank() ? null : emisor.trim();
        this.audiencia = audiencia == null || audiencia.isBlank() ? null : audiencia.trim();
        this.avisosClave = avisos(secreto, cod);
    }

    public boolean tieneClave() {
        return clave.length > 0;
    }

    /** Avisos sobre la clave: más corta que lo que pide el algoritmo, o caracteres que BASE64 descartó. */
    public List<String> avisosClave() {
        return avisosClave;
    }

    /** Cómo se convierte el secreto configurado en los bytes de la clave HMAC. */
    public enum CodificacionClave {
        /** Base64 permisivo: descarta caracteres ajenos al alfabeto y el último grupo incompleto (como jjwt 0.9). */
        BASE64,
        /** Bytes UTF-8 del texto tal cual. */
        TEXTO
    }

    /** Clave en base64 permisivo (ver {@link CodificacionClave#BASE64}). */
    public static byte[] claveDe(String secreto) {
        return claveDe(secreto, CodificacionClave.BASE64);
    }

    public static byte[] claveDe(String secreto, CodificacionClave codificacion) {
        if (secreto == null) {
            return new byte[0];
        }
        if (codificacion == CodificacionClave.TEXTO) {
            return secreto.getBytes(StandardCharsets.UTF_8);
        }
        String limpio = secreto.replaceAll("[^A-Za-z0-9+/=]", "");
        limpio = limpio.substring(0, limpio.length() / 4 * 4);
        return limpio.isEmpty() ? new byte[0] : Base64.getDecoder().decode(limpio);
    }

    private List<String> avisos(String secreto, CodificacionClave codificacion) {
        List<String> avisos = new ArrayList<>();
        if (clave.length == 0) {
            return List.of();
        }
        if (codificacion == CodificacionClave.BASE64) {
            String alfabeto = secreto.replaceAll("[^A-Za-z0-9+/=]", "");
            int ajenos = secreto.replaceAll("\\s", "").length() - alfabeto.length();
            int sueltos = alfabeto.length() % 4;
            if (ajenos > 0 || sueltos > 0) {
                avisos.add("BASE64 descartó " + (ajenos + sueltos) + " caracteres de la clave ("
                        + ajenos + " fuera del alfabeto, " + sueltos + " del último grupo incompleto)");
            }
        }
        algoritmos.stream().sorted().filter(a -> clave.length < MINIMOS.get(a)).forEach(a -> avisos.add(
                "la clave mide " + clave.length + " bytes y " + a + " pide al menos " + MINIMOS.get(a)));
        return List.copyOf(avisos);
    }

    /** Usuario del token si firma, algoritmo, vigencia, emisor y audiencia son correctos; vacío en cualquier otro caso. */
    public Optional<String> usuarioDe(String token, long ahoraSegundos) {
        try {
            String[] partes = token == null ? new String[0] : token.split("\\.", -1);
            if (partes.length != 3 || clave.length == 0) {
                return rechazo("formato inválido o sin clave");
            }
            Base64.Decoder b64 = Base64.getUrlDecoder();
            String alg = JSON.readTree(b64.decode(partes[0])).path("alg").asText();
            if (!algoritmos.contains(alg)) {
                String visible = alg.replaceAll("[^A-Za-z0-9]", "?");
                return rechazo("algoritmo no permitido: " + visible.substring(0, Math.min(visible.length(), 16)));
            }
            Mac mac = Mac.getInstance(MACS.get(alg));
            mac.init(new SecretKeySpec(clave, MACS.get(alg)));
            byte[] esperada = mac.doFinal((partes[0] + "." + partes[1]).getBytes(StandardCharsets.US_ASCII));
            if (!MessageDigest.isEqual(esperada, b64.decode(partes[2]))) {
                return rechazo("firma inválida");
            }
            JsonNode datos = JSON.readTree(b64.decode(partes[1]));
            if (!datos.path("exp").canConvertToLong() || datos.path("exp").asLong() <= ahoraSegundos) {
                return rechazo("exp ausente o vencido");
            }
            JsonNode nbf = datos.path("nbf");
            if (!nbf.isMissingNode() && (!nbf.canConvertToLong() || nbf.asLong() > ahoraSegundos)) {
                return rechazo("nbf inválido o aún no vigente");
            }
            if (emisor != null && !emisor.equals(datos.path("iss").asText(null))) {
                return rechazo("iss distinto del configurado");
            }
            if (audiencia != null && !tieneAudiencia(datos.path("aud"))) {
                return rechazo("aud no incluye la audiencia configurada");
            }
            String usuario = datos.path(claimUsuario).asText("").trim();
            return usuario.isEmpty() ? rechazo("sin claim " + claimUsuario) : Optional.of(usuario);
        } catch (Exception e) {
            return rechazo("no se pudo leer (" + e.getClass().getSimpleName() + ")");
        }
    }

    private boolean tieneAudiencia(JsonNode aud) {
        if (aud.isArray()) {
            for (JsonNode a : aud) {
                if (audiencia.equals(a.asText(null))) {
                    return true;
                }
            }
            return false;
        }
        return audiencia.equals(aud.asText(null));
    }

    private static Optional<String> rechazo(String motivo) {
        LOG.log(Level.FINE, "[Seguridad] token rechazado: {0}", motivo);
        return Optional.empty();
    }
}
