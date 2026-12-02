package org.angbyte.seguridad;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Chequeo opcional tras validar el token (p. ej. permisos por rol). Si hay un bean de este tipo,
 * {@link TokenUsuarioFilter} lo llama en cada petición protegida; para rechazar lanza
 * {@link org.springframework.web.server.ResponseStatusException} (401, 403, 503) y su motivo sale
 * como JSON con el campo {@code buho.seguridad.campo-mensaje} (por omisión {@code mensaje}).
 */
@FunctionalInterface
public interface VerificadorAcceso {

    void verificar(HttpServletRequest request, String usuario, String token);
}
