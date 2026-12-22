# 🦉 buho-api

[Español](README.md) · **English**

**Search, filter, paginate, save and delete JPA entities through JSON in Spring Boot**, without writing a repository
or a controller for every screen: send the entity name and the filters, and buho-api builds the `CriteriaQuery`.

[![Maven Central](https://img.shields.io/maven-central/v/io.github.angelnavarror/buho-api)](https://central.sonatype.com/artifact/io.github.angelnavarror/buho-api)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0)
[![Java](https://img.shields.io/badge/Java-17%2B-orange.svg)](https://adoptium.net/)
[![Build](https://github.com/AngelNavarroR/buho-api/actions/workflows/build.yml/badge.svg)](https://github.com/AngelNavarroR/buho-api/actions/workflows/build.yml)

[Documentation (Spanish)](https://angelnavarror.github.io/buho-api/) · [CHANGELOG](CHANGELOG.md) ·
[Contributing](CONTRIBUTING.md) · [Security](SECURITY.md) · [Example project](examples/README.md)

> The API, JSON fields and configuration keys are in Spanish (`filters`, `orders` and `entity` are in English;
> `comparador`, `values`, `buho.seguridad.*` are not). This page explains each one.

---

## Who is it for

- Spring Boot + JPA applications that repeat the same "list with filters and paging" endpoint for every grid.
- Frontends (Angular, React, JSF, mobile) that need to filter, sort and paginate any entity with one JSON contract.
- Microservices that query another service running buho-api and want a client with batching and caching.
- Services that receive HMAC-signed JWTs and need to validate them without setting up Spring Security.

## Compatibility

| Component | Version |
|-----------|---------|
| Java | 17 or later (compiled with `release 17`) |
| Spring Boot | 3.3 or later (built against 3.3.13, also tested with 3.5). The library does not pin Spring versions: it uses your application's. |
| JPA / Hibernate | Jakarta Persistence 3, Hibernate 6 |
| Web | Spring MVC servlet (`spring-boot-starter-web`, provided by your application) |
| Database | Any database supported by Hibernate. The paginated-count cache and the missing-index warning use PostgreSQL catalogs. |

## Installation

Maven:

```xml
<dependency>
    <groupId>io.github.angelnavarror</groupId>
    <artifactId>buho-api</artifactId>
    <version>1.0.24</version>
</dependency>
```

Gradle:

```groovy
implementation 'io.github.angelnavarror:buho-api:1.0.24'
```

No `@ComponentScan` needed: auto-configuration registers the endpoints under `/filters` (change it with `buho.path`).

## Quick start

### a) Search, filters and pagination

With any JPA entity, for example `Producto` (product):

```bash
curl -i -X POST http://localhost:8080/filters/findBy/page \
     -H "Content-Type: application/json" \
     -d '{
           "entity": "Producto",
           "filters": {
             "estado": "A",
             "precio": { "comparador": "GTE", "values": [100] },
             "categorias.nombre": { "comparador": "LIKE", "values": ["comput"] }
           },
           "orders": { "nombre": "ASC" },
           "first": 0,
           "pageSize": 20
         }'
```

The body holds the page; the `rootSize` response header holds the total row count. A path with dots
(`categorias.nombre`) creates the JOIN automatically.

### b) JWT filter

```yaml
buho:
  seguridad:
    exigir-token: true
    jwt:
      secret: ${JWT_CLAVE}   # HMAC key shared with the token issuer; never commit it
```

From then on every request needs `Authorization: Bearer <JWT>` (HS512 and the `sub` claim by default), except
`OPTIONS` and `/actuator/**`. Invalid or missing tokens get `401` with `{"mensaje": "..."}`. In your code,
`UsuarioActual.actual()` returns the token user. To check permissions after the token is validated, declare one
`VerificadorAcceso` bean and throw `ResponseStatusException` (401/403/503) to reject.

If `exigir-token` is `true` and `jwt.secret` is missing, the application does not start.

The token authenticates; it does not limit which entities can be read or written. Since 1.0.22 that is done with
configuration: see [Security limits](#security-limits).

### c) Remote search client

`ClienteBusquedaRemota<T>` calls the search endpoints of **another** service that uses buho-api:

```java
ClienteBusquedaRemota<ProductoDto> productos = ClienteBusquedaRemota
        .para(ProductoDto.class, "Producto", "codigo", ProductoDto::getCodigo)   // row type, entity, key field, key getter
        .url("http://catalog:8080")
        .build();

ProductoDto one = productos.porClave("LAP-001");                                   // null when absent
Map<String, ProductoDto> byCode = productos.porClaves(List.of("LAP-001", "MON-002")); // IN batches + cache
ClienteBusquedaRemota.Pagina<ProductoDto> page = productos.buscar(
        BusquedaModel.builder("Producto").where("estado", "A").first(0).pageSize(20).build());
```

Builder options: `rutaBusquedas` (`filters`), `timeouts` (3 s / 15 s), `lote` (200 values per call / 20 000 cache
entries), `vigencia` (10 min found / 1 min missing), `sinCache()`, `encabezados(...)` (e.g. forward the bearer
token), `convertidores(...)`, `mensajeSinServicio(...)` and `errorSinServicio(...)` (503 by default).

### d) Return DTOs (since 1.0.22)

With `"resolverDto": true`, the entity list goes through the `toDto(List)` method of a bean whose class name is the
entity name followed by `Mapper` (`ProductoMapper`, or `ProductoMapperImpl` when MapStruct generates it). A MapStruct
mapper or a hand-written `@Component` both work. It only applies when the response is entities (no `columns` or
`functions`); without a mapper, entities are returned and a warning is logged. buho-api does not ship MapStruct: if
you use it, declare it in your application.

```java
public record ProductoDto(Long id, String nombre, BigDecimal precio) {}

@Mapper(componentModel = "spring")
public interface ProductoMapper {
    List<ProductoDto> toDto(List<Producto> productos);
}
```

```json
{ "entity": "Producto", "resolverDto": true, "first": 0, "pageSize": 20 }
```

---

## Reference

### Endpoints

All are `POST` with a JSON body, under `buho.path` (default `/filters`).

| Endpoint | Body | Returns |
|----------|------|---------|
| `/filters/findBy` | `BusquedaModel` | List (`[]` when empty); 409 + `error` header on failure |
| `/filters/findBy/page` | `BusquedaModel` | Page + `rootSize` header; 409 + `error` header on failure |
| `/filters/findBy/count` | `BusquedaModel` | `Long`; 409 + `error` header on failure |
| `/filters/findBy/exists` | `BusquedaModel` | `true` / `false`; 409 + `error` header on failure |
| `/filters/findBy/max` | `BusquedaModel` | Maximum of the first `columns` entry (integer column); `0` when no rows |
| `/filters/save/entiti` | `GuardarModel` (`data` as a JSON string) | `Respuesta` |
| `/filters/save/entiti/map` | `GuardarModel` (`dataMap` as an object; with an id, only the keys sent change) | `Respuesta` |
| `/filters/eliminar/entiti` | `GuardarModel` | `Respuesta` with `estado` |

### BusquedaModel (search request)

| Field | Meaning |
|-------|---------|
| `entity` | JPA entity name (required). |
| `filters` | Field or dotted path → plain value (equality) or `WhereCondition`. Combined with AND. |
| `orders` | Field → `ASC` / `DESC`. |
| `columns` | SELECT columns; the response becomes a list of maps keyed by path. |
| `first`, `pageSize` | Offset and page size. |
| `distinct` | `true` by default. |
| `unicoResultado` | Return a single object instead of a list. |
| `functions`, `groupsBy` | SQL functions and GROUP BY (function columns come back as `col_0`, `col_1`, …). |
| `seek`, `cursorField`, `cursorDirection`, `cursorValue`, `cursorIdValue` | Keyset (cursor) pagination. |

### WhereCondition operators

`{"comparador": "...", "values": [...], "upper": true, "trim": true}`

| Operator | SQL |
|----------|-----|
| `EQ` | `=` |
| `NE` | `<>` |
| `GT` / `GTE` | `>` / `>=` |
| `LT` / `LTE` | `<` / `<=` |
| `LIKE` (`CONTAINS`) / `NOT_LIKE` | `LIKE '%v%'` / `NOT LIKE '%v%'` |
| `STARTS_WITH` / `ENDS_WITH` | `LIKE 'v%'` / `LIKE '%v'` |
| `IN` / `NOT_IN` | `IN (...)` / `NOT IN (...)` |
| `BETWEEN` | `BETWEEN a AND b` |
| `IS_NULL` / `IS_NOT_NULL` | `IS NULL` / `IS NOT NULL` |
| `IS_EMPTY` / `IS_NOT_EMPTY` | empty / non-empty collection |
| `OR` / `AND` | group other conditions in `values` |

- `GTE` and `LTE` are the main names (`>=` and `<=` also work). `GE` and `LE` are accepted as aliases **since
  1.0.20**; in 1.0.19 and earlier they are evaluated as equality.
- With `upper`/`trim` set to `true` (the default, also for plain values) the column is wrapped in `UPPER(TRIM(col))`
  and cannot use an index. For codes and statuses send `"upper": false, "trim": false`.
- An unknown operator, a condition without `values` or a value of the wrong type returns 409 with the reason in the
  `error` header (causes and fixes in
  [Errors 409 and 403](https://angelnavarror.github.io/buho-api/busqueda-filtros-paginacion.html#errores-409-y-403),
  Spanish).

### Configuration properties

| Property | Default | Purpose |
|----------|---------|---------|
| `buho.path` | `/filters` | Base path of the endpoints. |
| `buho.debug` | `false` | Verbose logging. |
| `buho.cache-ttl` (or `buho.cache-ttl-millis`) | `20h` | Entity metadata cache lifetime. |
| `buho.cache-cleanup-interval` (or `buho.cache-cleanup-interval-millis`) | `10m` | Cache cleanup interval. |
| `buho.aviso-indice-millis` | `1500` | Paginated searches slower than this check for a missing index (PostgreSQL); `0` disables it. |
| `buho.funciones-permitidas` | `count, sum, avg, min, max, upper, lower, trim, length, coalesce, concat, abs, round, date_trunc, extract` | SQL functions accepted in `functions`. |
| `buho.page-size-maximo` | `0` | Maximum `pageSize`; `0` = no limit. |
| `buho.entidades-permitidas` | empty | Entities that can be read or written; empty = all. |
| `buho.escritura.habilitada` | `true` | `false`: `/save` and `/eliminar` return 403. |
| `buho.hibernate.ajustes` | `true` | `false`: do not add the default Hibernate settings. |
| `buho.seguridad.exigir-token` | `false` | Enables the JWT filter. |
| `buho.seguridad.jwt.secret` | empty | HMAC key (secret; required when the filter is on). |
| `buho.seguridad.jwt.codificacion-clave` | `BASE64` | `BASE64` or `TEXTO` (plain UTF-8 text). |
| `buho.seguridad.jwt.algoritmos` | `HS512` | `HS256`, `HS384`, `HS512`. |
| `buho.seguridad.jwt.claim-usuario` | `sub` | Claim holding the user. |
| `buho.seguridad.jwt.emisor` | empty | When set, the token must carry this `iss`. |
| `buho.seguridad.jwt.audiencia` | empty | When set, the token `aud` must include it. |
| `buho.seguridad.url-patterns` | `/*` | Servlet URL patterns where the filter is registered. |
| `buho.seguridad.rutas-publicas` | `/actuator/**` | Ant patterns that skip the token. |
| `buho.seguridad.rutas-sensibles` | (empty) | Ant patterns whose URI is not written to the log. |
| `buho.seguridad.encabezado-token` | `Authorization` | Header carrying the token. |
| `buho.seguridad.prefijo-token` | `Bearer ` | Value prefix; empty = the whole value is the token. |
| `buho.seguridad.encabezado-usuario` | `user` | Header your controllers see with the token user; empty = untouched. |
| `buho.seguridad.campo-mensaje` | `mensaje` | JSON field of the error body. |
| `buho.seguridad.mensaje-no-autorizado` | `No autorizado: token ausente, inválido o vencido` | 401 message. |

## Security limits

- The endpoints read, save and delete **any** JPA entity managed by the application. Never expose them without
  protection: enable the JWT filter (with a `VerificadorAcceso` for permissions), use Spring Security, or keep them
  on an internal network.
- **Versions 1.0.21 and earlier allow SQL injection through `functions`** and loading an arbitrary class through
  `ignoreClassGson`. Upgrade to 1.0.22.
- Since 1.0.22 you can narrow what is exposed, with configuration only: `buho.entidades-permitidas` (allow-list of
  entities, also checked on joins; 409 on read, 403 on write), `buho.escritura.habilitada=false` (save and delete
  return 403), `buho.page-size-maximo` (mandatory, capped `pageSize`) and `buho.funciones-permitidas` (allowed SQL
  functions). See [Configuración](https://angelnavarror.github.io/buho-api/configuracion.html) (Spanish).
- The JWT filter only supports HMAC (`HS256`, `HS384`, `HS512`); it checks signature, algorithm, `exp` and, since
  1.0.22, `nbf` when present, plus `iss` and `aud` when `buho.seguridad.jwt.emisor` / `audiencia` are set. URIs with
  `..` or `%2e` get a 400.
- Each query, and its count, has a 10-second timeout.
- Report vulnerabilities privately as described in [SECURITY.md](SECURITY.md).

## Sponsorship

buho-api is free software: use it and contribute through issues and pull requests, no permission needed. If it saves
you work and you'd like to support its maintenance, you can sponsor it on [GitHub Sponsors](https://github.com/sponsors/AngelNavarroR) or leave a tip on [Ko-fi](https://ko-fi.com/angelnavarror).

## License

[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
