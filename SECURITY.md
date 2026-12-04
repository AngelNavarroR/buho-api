# Política de seguridad

## Versiones con soporte

Solo la última versión publicada recibe correcciones de seguridad. Actualice antes de reportar si es posible.

| Versión | Soporte |
|---------|---------|
| 1.0.22 (última) | Sí |
| 1.0.21 y anteriores | No: actualice a la última (tienen una inyección SQL por `functions`, ver el CHANGELOG) |

## Cómo reportar una vulnerabilidad

**No abra un issue público.** Repórtela en privado con GitHub Security Advisories:

1. Entre en [Security → Advisories → Report a vulnerability](https://github.com/AngelNavarroR/buho-api/security/advisories/new).
2. Describa el problema, la versión afectada y cómo reproducirlo con datos de ejemplo (sin datos reales ni secretos).

Recibirá respuesta en el mismo advisory. Una vez corregida, se publica una versión nueva y el advisory con los
créditos para quien la reportó, si lo desea.

## Alcance y límites conocidos

Antes de reportar, tenga en cuenta el comportamiento documentado:

- Los endpoints de buho-api (`/filters/...`) leen, guardan y eliminan **cualquier** entidad JPA de la aplicación. No
  traen autenticación propia: protegerlos es responsabilidad de la aplicación (filtro JWT `buho.seguridad.*` con un
  `VerificadorAcceso`, Spring Security o red interna). Que estén abiertos en una aplicación sin protección no es una
  vulnerabilidad de la librería.
- El filtro JWT solo admite HMAC (`HS256`, `HS384`, `HS512`) y valida firma, algoritmo y `exp`; no valida `nbf`,
  `iss` ni `aud`.
- La clave `buho.seguridad.jwt.secret` debe llegar por variable de entorno o servidor de configuración, nunca en el
  repositorio.

Sí son vulnerabilidades, por ejemplo: inyección SQL/JPQL a través de `BusquedaModel`, un token inválido o vencido que
el filtro acepte, o una ruta que evite el filtro sin estar en `rutas-publicas`.
