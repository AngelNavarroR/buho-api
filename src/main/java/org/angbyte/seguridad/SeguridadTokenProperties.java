package org.angbyte.seguridad;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/** Propiedades {@code buho.seguridad.*} del filtro de token; los valores por omisión están en cada campo. */
@ConfigurationProperties(prefix = "buho.seguridad")
public class SeguridadTokenProperties {

    /** true registra {@link TokenUsuarioFilter}; por defecto apagado. */
    private boolean exigirToken;
    /** Patrones Ant (sin el context-path) que no exigen token. */
    private List<String> rutasPublicas = new ArrayList<>(List.of("/actuator/**"));
    /** Patrones Ant (sin el context-path) de rutas con datos sensibles: el log escribe el patrón y no la URI. */
    private List<String> rutasSensibles = new ArrayList<>();
    /** Encabezado que trae el token. */
    private String encabezadoToken = "Authorization";
    /** Prefijo del valor del encabezado (sin distinguir mayúsculas); vacío = el valor entero es el token. */
    private String prefijoToken = "Bearer ";
    /** Encabezado que la petición expone con el usuario del token (reemplaza al del cliente); vacío = no se expone. */
    private String encabezadoUsuario = "user";
    /** Campo del JSON de error donde va el motivo. */
    private String campoMensaje = "mensaje";
    /** Motivo del 401. */
    private String mensajeNoAutorizado = "No autorizado: token ausente, inválido o vencido";
    /** Patrones de URL del servlet container donde se registra el filtro. */
    private List<String> urlPatterns = new ArrayList<>(List.of("/*"));
    private final Jwt jwt = new Jwt();

    public List<String> getUrlPatterns() {
        return urlPatterns;
    }

    public void setUrlPatterns(List<String> urlPatterns) {
        this.urlPatterns = urlPatterns;
    }

    public boolean isExigirToken() {
        return exigirToken;
    }

    public void setExigirToken(boolean exigirToken) {
        this.exigirToken = exigirToken;
    }

    public List<String> getRutasPublicas() {
        return rutasPublicas;
    }

    public void setRutasPublicas(List<String> rutasPublicas) {
        this.rutasPublicas = rutasPublicas;
    }

    public List<String> getRutasSensibles() {
        return rutasSensibles;
    }

    public void setRutasSensibles(List<String> rutasSensibles) {
        this.rutasSensibles = rutasSensibles;
    }

    public String getEncabezadoToken() {
        return encabezadoToken;
    }

    public void setEncabezadoToken(String encabezadoToken) {
        this.encabezadoToken = encabezadoToken;
    }

    public String getPrefijoToken() {
        return prefijoToken;
    }

    public void setPrefijoToken(String prefijoToken) {
        this.prefijoToken = prefijoToken;
    }

    public String getEncabezadoUsuario() {
        return encabezadoUsuario;
    }

    public void setEncabezadoUsuario(String encabezadoUsuario) {
        this.encabezadoUsuario = encabezadoUsuario;
    }

    public String getCampoMensaje() {
        return campoMensaje;
    }

    public void setCampoMensaje(String campoMensaje) {
        this.campoMensaje = campoMensaje;
    }

    public String getMensajeNoAutorizado() {
        return mensajeNoAutorizado;
    }

    public void setMensajeNoAutorizado(String mensajeNoAutorizado) {
        this.mensajeNoAutorizado = mensajeNoAutorizado;
    }

    public Jwt getJwt() {
        return jwt;
    }

    public static class Jwt {
        /** Clave HMAC compartida con el emisor de los tokens (secreto). */
        private String secret;
        /** Cómo leer {@link #secret}: BASE64 (por omisión) o TEXTO. */
        private TokenJwt.CodificacionClave codificacionClave = TokenJwt.CodificacionClave.BASE64;
        /** Algoritmos aceptados (HS256, HS384, HS512). */
        private List<String> algoritmos = new ArrayList<>(List.of("HS512"));
        /** Claim con el usuario. */
        private String claimUsuario = "sub";
        /** Si no está vacío, el token debe traer este {@code iss}. */
        private String emisor;
        /** Si no está vacío, el {@code aud} del token (texto o lista) debe incluirlo. */
        private String audiencia;

        public String getEmisor() {
            return emisor;
        }

        public void setEmisor(String emisor) {
            this.emisor = emisor;
        }

        public String getAudiencia() {
            return audiencia;
        }

        public void setAudiencia(String audiencia) {
            this.audiencia = audiencia;
        }

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public TokenJwt.CodificacionClave getCodificacionClave() {
            return codificacionClave;
        }

        public void setCodificacionClave(TokenJwt.CodificacionClave codificacionClave) {
            this.codificacionClave = codificacionClave;
        }

        public List<String> getAlgoritmos() {
            return algoritmos;
        }

        public void setAlgoritmos(List<String> algoritmos) {
            this.algoritmos = algoritmos;
        }

        public String getClaimUsuario() {
            return claimUsuario;
        }

        public void setClaimUsuario(String claimUsuario) {
            this.claimUsuario = claimUsuario;
        }

        @Override
        public String toString() {
            return "Jwt[secret=" + (secret == null || secret.isBlank() ? "vacío" : "****") + ", codificacionClave="
                    + codificacionClave + ", algoritmos=" + algoritmos + ", claimUsuario=" + claimUsuario
                    + ", emisor=" + emisor + ", audiencia=" + audiencia + "]";
        }
    }
}
