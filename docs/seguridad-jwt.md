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
- El token se acepta si la firma HMAC es correcta, el algoritmo está permitido (por omisión `HS512`), `exp` no venció
  y, si trae `nbf`, ya está vigente (`nbf` desde 1.0.22).
- Si se configuran `jwt.emisor` o `jwt.audiencia` (desde 1.0.22), el token debe traer ese `iss` y un `aud` que lo
  incluya (texto o lista). Vacíos no se exigen.
- El usuario sale del claim `sub`.
- `OPTIONS` y las rutas que casen con `buho.seguridad.rutas-publicas` (por omisión `/actuator/**`) pasan sin token.
- Sin token válido, responde **401** con `{"mensaje": "No autorizado: token ausente, inválido o vencido"}` y la
  cabecera `WWW-Authenticate: Bearer`. El motivo concreto (firma, `exp`, `iss`, ...) va al log en nivel FINE, sin el
  token.
- Una URI con `..` o `%2e` (sin distinguir mayúsculas, también después de `;`) responde **400** «Ruta no válida»
  (desde 1.0.22): podría leerse distinto en el filtro y en el destino. `;jsessionid=...` pasa normal.

Las rutas públicas se comparan con la ruta dentro de la aplicación (`servletPath` + `pathInfo`, ya decodificada y sin
barras dobles), no con la URI cruda. Solo admite HMAC; no valida tokens RSA ni EC.

Si `exigir-token` es `true` y falta `jwt.secret`, la aplicación **no arranca** (`IllegalStateException`). Si la clave
es más corta de lo que pide el algoritmo (32, 48 o 64 bytes para `HS256`, `HS384` y `HS512`) o la decodificación
BASE64 descartó caracteres, arranca pero avisa en WARN. El filtro solo se registra en aplicaciones web servlet, en
los patrones de `buho.seguridad.url-patterns` (por omisión `/*`), con orden `Ordered.HIGHEST_PRECEDENCE + 10`. Un bean
propio llamado `tokenUsuarioFilter` lo reemplaza.

El token autentica; no limita qué entidades se leen o escriben. Para eso están `buho.entidades-permitidas`,
`buho.escritura.habilitada` y `buho.page-size-maximo` (ver [Configuración](configuracion.md#límites-de-los-endpoints-desde-1022)),
y un [`VerificadorAcceso`](#chequeo-propio-verificadoracceso) para reglas por usuario.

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
| `buho.seguridad.jwt.emisor` | vacío | Si tiene valor, el token debe traer ese `iss`. Úselo cuando la misma clave firme tokens de varios emisores. Desde 1.0.22. |
| `buho.seguridad.jwt.audiencia` | vacío | Si tiene valor, el `aud` del token (texto o lista) debe incluirlo. Úselo para que un token emitido para otro servicio no sirva aquí. Desde 1.0.22. |
| `buho.seguridad.url-patterns` | `/*` | Patrones del contenedor servlet donde se registra el filtro (lista). Cámbielo para proteger solo una parte de la aplicación, por ejemplo `/filters/*`. Desde 1.0.22. |
| `buho.seguridad.rutas-publicas` | `/actuator/**` | Patrones Ant, sin el context-path, que no exigen token (lista). |
| `buho.seguridad.rutas-sensibles` | (vacío) | Patrones Ant, sin el context-path, de rutas con datos sensibles: el log escribe el patrón y no la URI. |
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
