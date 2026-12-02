package org.angbyte.seguridad;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Valida tokens JWT firmados con HMAC (HS256, HS384 o HS512) y devuelve el usuario de un claim.
 * Comprueba firma, algoritmo permitido y {@code exp}; cualquier fallo da vacío.
 */
public final class TokenJwt {

    /** Algoritmo JWT y su nombre en {@link Mac}. */
    private static final Map<String, String> MACS = Map.of("HS256", "HmacSHA256", "HS384", "HmacSHA384", "HS512", "HmacSHA512");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final byte[] clave;
    private final Set<String> algoritmos;
    private final String claimUsuario;

    /** HS512, usuario en {@code sub} y clave en base64. */
    public TokenJwt(String secreto) {
        this(secreto, CodificacionClave.BASE64, List.of("HS512"), "sub");
    }

    /** {@code algoritmos} vacío o nulo = HS512; {@code claimUsuario} vacío = {@code sub}. */
    public TokenJwt(String secreto, CodificacionClave codificacion, List<String> algoritmos, String claimUsuario) {
        this.clave = claveDe(secreto, codificacion == null ? CodificacionClave.BASE64 : codificacion);
        Set<String> algs = algoritmos == null ? Set.of() : algoritmos.stream()
                .filter(a -> a != null && !a.isBlank()).map(a -> a.trim().toUpperCase()).collect(Collectors.toSet());
        for (String a : algs) {
            if (!MACS.containsKey(a)) {
                throw new IllegalArgumentException("Algoritmo JWT no soportado: " + a + " (use " + MACS.keySet() + ")");
            }
        }
        this.algoritmos = algs.isEmpty() ? Set.of("HS512") : Set.copyOf(algs);
        this.claimUsuario = claimUsuario == null || claimUsuario.isBlank() ? "sub" : claimUsuario.trim();
    }

    public boolean tieneClave() {
        return clave.length > 0;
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

    /** Usuario del token si firma, algoritmo y vigencia son correctos; vacío en cualquier otro caso. */
    public Optional<String> usuarioDe(String token, long ahoraSegundos) {
        try {
            String[] partes = token.split("\\.", -1);
            if (partes.length != 3 || clave.length == 0) {
                return Optional.empty();
            }
            Base64.Decoder b64 = Base64.getUrlDecoder();
            String alg = JSON.readTree(b64.decode(partes[0])).path("alg").asText();
            if (!algoritmos.contains(alg)) {
                return Optional.empty();
            }
            Mac mac = Mac.getInstance(MACS.get(alg));
            mac.init(new SecretKeySpec(clave, MACS.get(alg)));
            byte[] esperada = mac.doFinal((partes[0] + "." + partes[1]).getBytes(StandardCharsets.US_ASCII));
            if (!MessageDigest.isEqual(esperada, b64.decode(partes[2]))) {
                return Optional.empty();
            }
            JsonNode datos = JSON.readTree(b64.decode(partes[1]));
            if (!datos.path("exp").canConvertToLong() || datos.path("exp").asLong() <= ahoraSegundos) {
                return Optional.empty();
            }
            String usuario = datos.path(claimUsuario).asText("").trim();
            return usuario.isEmpty() ? Optional.empty() : Optional.of(usuario);
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
