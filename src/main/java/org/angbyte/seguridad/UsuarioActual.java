package org.angbyte.seguridad;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Usuario de la petición: el del token verificado por {@link TokenUsuarioFilter}. */
public final class UsuarioActual {

    /** Atributo de la petición donde el filtro deja el usuario verificado. */
    public static final String ATRIBUTO = UsuarioActual.class.getName() + ".usuario";

    private UsuarioActual() {
    }

    /** Solo la identidad fijada por el filtro; los encabezados del cliente no cuentan. */
    public static String verificado(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        Object usuario = request.getAttribute(ATRIBUTO);
        return usuario instanceof String nombre && !nombre.isBlank() ? nombre.trim() : null;
    }

    /**
     * Usuario del token verificado; con el filtro apagado ({@code buho.seguridad.exigir-token=false}) toma el
     * encabezado {@code user}, que manda el cliente y nadie comprueba. Nulo sin petición.
     * Para auditoría o permisos use {@link #verificado(HttpServletRequest)}.
     */
    public static String de(HttpServletRequest request) {
        return de(request, "user");
    }

    /** Igual que {@link #de(HttpServletRequest)} pero cae al {@code encabezado} indicado (nulo = sin respaldo); no apto para auditoría. */
    public static String de(HttpServletRequest request, String encabezado) {
        if (request == null) {
            return null;
        }
        Object verificado = request.getAttribute(ATRIBUTO);
        if (verificado != null) {
            return verificado.toString();
        }
        return encabezado == null || encabezado.isBlank() ? null : request.getHeader(encabezado);
    }

    /** Igual que {@link #de(HttpServletRequest)} para la petición en curso. */
    public static String actual() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes s ? de(s.getRequest()) : null;
    }
}
