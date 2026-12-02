---
title: Configuración
---

# Configuración

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Seguridad JWT](seguridad-jwt.md) · [Cliente remoto](cliente-busqueda-remota.md) · [Caché e índices](cache-e-indices.md) ·
[Preguntas frecuentes](preguntas-frecuentes.md) · [Migración](migracion.md)

Todas las propiedades de buho-api empiezan por `buho.`. Salen de `BuhoProperties` (`buho.*`) y de
`SeguridadTokenProperties` (`buho.seguridad.*`). Ninguna es obligatoria salvo `buho.seguridad.jwt.secret` cuando se
activa el filtro de token.

## Búsquedas, caché y avisos (`buho.*`)

| Propiedad | Tipo | Por omisión | Qué hace |
|-----------|------|-------------|----------|
| `buho.path` | texto | `/filters` | Ruta base de los endpoints. Debe empezar por `/`. |
| `buho.debug` | booleano | `false` | Logs detallados de peticiones y consultas. |
| `buho.cache-ttl` | duración | `20h` | Vigencia de la caché de metadatos de entidades. |
| `buho.cache-ttl-millis` | milisegundos | — | Lo mismo en milisegundos; se usa solo si `cache-ttl` no está definido. |
| `buho.cache-cleanup-interval` | duración | `10m` | Cada cuánto se limpia esa caché. |
| `buho.cache-cleanup-interval-millis` | milisegundos | — | Lo mismo en milisegundos; se usa solo si `cache-cleanup-interval` no está definido. |
| `buho.aviso-indice-millis` | milisegundos | `1500` | Una búsqueda paginada más lenta que esto revisa si le falta un índice (PostgreSQL). `0` o negativo lo apaga. |

## Filtro de token (`buho.seguridad.*`)

| Propiedad | Tipo | Por omisión | Qué hace |
|-----------|------|-------------|----------|
| `buho.seguridad.exigir-token` | booleano | `false` | `true` registra el filtro JWT. |
| `buho.seguridad.jwt.secret` | texto (secreto) | vacío | Clave HMAC. Obligatoria con el filtro activo. |
| `buho.seguridad.jwt.codificacion-clave` | `BASE64` \| `TEXTO` | `BASE64` | Cómo leer la clave. |
| `buho.seguridad.jwt.algoritmos` | lista | `HS512` | `HS256`, `HS384`, `HS512`. |
| `buho.seguridad.jwt.claim-usuario` | texto | `sub` | Claim con el usuario. |
| `buho.seguridad.rutas-publicas` | lista | `/actuator/**` | Patrones Ant sin token. Al definirla se reemplaza el valor por omisión: incluya `/actuator/**` si lo necesita. |
| `buho.seguridad.encabezado-token` | texto | `Authorization` | Cabecera del token. |
| `buho.seguridad.prefijo-token` | texto | `Bearer ` | Prefijo del valor; vacío = sin prefijo. |
| `buho.seguridad.encabezado-usuario` | texto | `user` | Cabecera con el usuario del token; vacío = no se toca. |
| `buho.seguridad.campo-mensaje` | texto | `mensaje` | Campo del JSON de error. |
| `buho.seguridad.mensaje-no-autorizado` | texto | `No autorizado: token ausente, inválido o vencido` | Texto del 401. |

Detalle y ejemplos en [Seguridad con JWT](seguridad-jwt.md).

## Ejemplo completo

```yaml
buho:
  path: /filters
  debug: false
  cache-ttl: 20h
  cache-cleanup-interval: 10m
  aviso-indice-millis: 1500
  seguridad:
    exigir-token: true
    jwt:
      secret: ${JWT_CLAVE}
      algoritmos: HS512
      claim-usuario: sub
    rutas-publicas: /actuator/**,/publico/**
```

El mismo ejemplo en `application.properties`:

```properties
buho.path=/filters
buho.debug=false
buho.cache-ttl=20h
buho.cache-cleanup-interval=10m
buho.aviso-indice-millis=1500
buho.seguridad.exigir-token=true
buho.seguridad.jwt.secret=${JWT_CLAVE}
buho.seguridad.jwt.algoritmos=HS512
buho.seguridad.jwt.claim-usuario=sub
buho.seguridad.rutas-publicas=/actuator/**,/publico/**
```

## Valores de Hibernate por omisión

La autoconfiguración añade estos valores de rendimiento **solo si la aplicación no los define**:

| Propiedad de Hibernate | Valor |
|------------------------|-------|
| `hibernate.jdbc.batch_size` | `50` |
| `hibernate.order_inserts` | `true` |
| `hibernate.order_updates` | `true` |
| `hibernate.generate_statistics` | `false` |
| `hibernate.default_batch_fetch_size` | `50` |
| `hibernate.query.in_clause_parameter_padding` | `true` |

## Reemplazar piezas

`BuhoApi`, `BuhoService`, `BuhoPersistable` y `BuhoCache` se declaran con `@ConditionalOnMissingBean`: si la
aplicación declara su propio bean de ese tipo, se usa el suyo.

La autoconfiguración solo se activa en aplicaciones web servlet con Spring MVC en el classpath.
