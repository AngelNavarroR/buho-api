---
title: Seguridad con JWT
---

# Seguridad con JWT

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Cliente remoto](cliente-busqueda-remota.md) · [Configuración](configuracion.md) · [Caché e índices](cache-e-indices.md) ·
[Preguntas frecuentes](preguntas-frecuentes.md) · [Migración](migracion.md)

Desde 1.0.17, el paquete `org.angbyte.seguridad` trae un filtro que exige un JWT firmado con HMAC en todas las
peticiones de la aplicación (no solo en las de buho-api). Viene **apagado**: no cambia nada hasta que se active.

## Activarlo

```yaml
buho:
  seguridad:
    exigir-token: true
    jwt:
      secret: ${JWT_CLAVE}        # la misma clave que usa quien emite los tokens; nunca en el repositorio
```

Con eso:

- Cada petición debe traer `Authorization: Bearer <JWT>`.
- El token se acepta si la firma HMAC es correcta, el algoritmo está permitido (por omisión `HS512`) y `exp` no venció.
- El usuario sale del claim `sub`.
- `OPTIONS` y las rutas que casen con `buho.seguridad.rutas-publicas` (por omisión `/actuator/**`) pasan sin token.
- Sin token válido, responde **401** con `{"mensaje": "No autorizado: token ausente, inválido o vencido"}` y la
  cabecera `WWW-Authenticate: Bearer`.

Solo se revisan firma, algoritmo y `exp`: `nbf`, `iss` y `aud` no se validan. Si los necesita, revíselos en un
[`VerificadorAcceso`](#chequeo-propio-verificadoracceso). Solo admite HMAC; no valida tokens RSA ni EC.

Si `exigir-token` es `true` y falta `jwt.secret`, la aplicación **no arranca** (`IllegalStateException`). El filtro
solo se registra en aplicaciones web servlet y va con orden `Ordered.HIGHEST_PRECEDENCE + 10`.

Prueba rápida:

```bash
curl -i -X POST http://localhost:8080/filters/findBy/count \
     -H "Content-Type: application/json" \
     -H "Authorization: Bearer $TOKEN" \
     -d '{"entity":"Producto"}'
```

## Propiedades

| Propiedad | Por omisión | Qué hace |
|-----------|-------------|----------|
| `buho.seguridad.exigir-token` | `false` | `true` registra el filtro. |
| `buho.seguridad.jwt.secret` | vacío | Clave HMAC compartida con el emisor. Secreto: variable de entorno o servidor de configuración. |
| `buho.seguridad.jwt.codificacion-clave` | `BASE64` | `BASE64` (base64 permisivo: ignora caracteres fuera del alfabeto) o `TEXTO` (bytes UTF-8 del texto). |
| `buho.seguridad.jwt.algoritmos` | `HS512` | Algoritmos aceptados: `HS256`, `HS384`, `HS512` (lista). |
| `buho.seguridad.jwt.claim-usuario` | `sub` | Claim con el usuario. |
| `buho.seguridad.rutas-publicas` | `/actuator/**` | Patrones Ant, sin el context-path, que no exigen token (lista). |
| `buho.seguridad.encabezado-token` | `Authorization` | Cabecera que trae el token. |
| `buho.seguridad.prefijo-token` | `Bearer ` | Prefijo del valor, sin distinguir mayúsculas; vacío = el valor entero es el token. |
| `buho.seguridad.encabezado-usuario` | `user` | Cabecera que la aplicación ve con el usuario del token (reemplaza la del cliente); vacío = no se toca. |
| `buho.seguridad.campo-mensaje` | `mensaje` | Campo del JSON de error. |
| `buho.seguridad.mensaje-no-autorizado` | `No autorizado: token ausente, inválido o vencido` | Texto del 401. |

Las listas se escriben como lista YAML o separadas por coma:

```yaml
buho:
  seguridad:
    exigir-token: true
    jwt:
      secret: ${JWT_CLAVE}
      codificacion-clave: TEXTO
      algoritmos: HS256,HS512
      claim-usuario: usuario
    rutas-publicas:
      - /actuator/**
      - /publico/**
    encabezado-token: X-Token
    prefijo-token: ""
    encabezado-usuario: X-Usuario
    campo-mensaje: error
```

## Leer el usuario

El filtro deja el usuario en el atributo `UsuarioActual.ATRIBUTO` de la petición.

| Método | Devuelve |
|--------|----------|
| `UsuarioActual.actual()` | Usuario de la petición en curso (desde cualquier capa). |
| `UsuarioActual.de(request)` | Usuario del token; con el filtro apagado, la cabecera `user`. |
| `UsuarioActual.de(request, "X-Usuario")` | Igual, pero cae a la cabecera indicada (`null` = sin respaldo). |
| `UsuarioActual.verificado(request)` | Solo el usuario del token; `null` si el filtro no lo fijó. |

Si el cliente manda en `encabezado-usuario` un nombre distinto al del token, se usa el del token y se escribe un
WARN `[Seguridad]` en el log.

## Chequeo propio: VerificadorAcceso

Para revisar permisos después de validar el token, declare **un** bean `VerificadorAcceso`. Para rechazar, lance
`ResponseStatusException`; el filtro responde con ese estado y el motivo en el JSON de error.

```java
import jakarta.servlet.http.HttpServletRequest;
import org.angbyte.seguridad.VerificadorAcceso;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class SoloLecturaParaInvitados implements VerificadorAcceso {

    @Override
    public void verificar(HttpServletRequest request, String usuario, String token) {
        boolean escribe = request.getRequestURI().contains("/save/") || request.getRequestURI().contains("/eliminar/");
        if (escribe && usuario.startsWith("invitado")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Sin permiso para modificar datos.");
        }
    }
}
```

Si hay más de un bean `VerificadorAcceso`, el filtro no usa ninguno (se toma solo si es único).

## Usarlo sin Spring Boot

`TokenUsuarioFilter` también se puede crear a mano:

```java
TokenUsuarioFilter filtro = new TokenUsuarioFilter(System.getenv("JWT_CLAVE"), List.of("/actuator/**"), null);
```

Y `TokenJwt` valida un token suelto:

```java
Optional<String> usuario = new TokenJwt(System.getenv("JWT_CLAVE"))
        .usuarioDe(token, Instant.now().getEpochSecond());
```
