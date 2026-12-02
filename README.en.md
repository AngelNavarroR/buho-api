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
| Spring Boot | 3.x (built against 3.2.3) |
| JPA / Hibernate | Jakarta Persistence 3, Hibernate 6 |
| Web | Spring MVC servlet (`spring-boot-starter-web`, provided by your application) |
| Database | Any database supported by Hibernate. The paginated-count cache and the missing-index warning use PostgreSQL catalogs. |

## Installation

Maven:

```xml
<dependency>
    <groupId>io.github.angelnavarror</groupId>
    <artifactId>buho-api</artifactId>
    <version>1.0.21</version>
</dependency>
```

Gradle:

```groovy
implementation 'io.github.angelnavarror:buho-api:1.0.21'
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

---

## Reference

### Endpoints

All are `POST` with a JSON body, under `buho.path` (default `/filters`).

| Endpoint | Body | Returns |
|----------|------|---------|
| `/filters/findBy` | `BusquedaModel` | List (`[]` when empty); 409 + `error` header on failure |
| `/filters/findBy/page` | `BusquedaModel` | Page + `rootSize` header; 409 + `error` header on failure |
| `/filters/findBy/count` | `BusquedaModel` | `Long` |
| `/filters/findBy/exists` | `BusquedaModel` | `true` / `false` |
| `/filters/findBy/max` | `BusquedaModel` | Always `0` (not implemented) |
| `/filters/save/entiti` | `GuardarModel` (`data` as a JSON string) | `Respuesta` |
| `/filters/save/entiti/map` | `GuardarModel` (`dataMap` as an object) | `Respuesta` |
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

### Configuration properties

| Property | Default | Purpose |
|----------|---------|---------|
| `buho.path` | `/filters` | Base path of the endpoints. |
| `buho.debug` | `false` | Verbose logging. |
| `buho.cache-ttl` (or `buho.cache-ttl-millis`) | `20h` | Entity metadata cache lifetime. |
| `buho.cache-cleanup-interval` (or `buho.cache-cleanup-interval-millis`) | `10m` | Cache cleanup interval. |
| `buho.aviso-indice-millis` | `1500` | Paginated searches slower than this check for a missing index (PostgreSQL); `0` disables it. |
| `buho.seguridad.exigir-token` | `false` | Enables the JWT filter. |
| `buho.seguridad.jwt.secret` | empty | HMAC key (secret; required when the filter is on). |
| `buho.seguridad.jwt.codificacion-clave` | `BASE64` | `BASE64` or `TEXTO` (plain UTF-8 text). |
| `buho.seguridad.jwt.algoritmos` | `HS512` | `HS256`, `HS384`, `HS512`. |
| `buho.seguridad.jwt.claim-usuario` | `sub` | Claim holding the user. |
| `buho.seguridad.rutas-publicas` | `/actuator/**` | Ant patterns that skip the token. |
| `buho.seguridad.encabezado-token` | `Authorization` | Header carrying the token. |
| `buho.seguridad.prefijo-token` | `Bearer ` | Value prefix; empty = the whole value is the token. |
| `buho.seguridad.encabezado-usuario` | `user` | Header your controllers see with the token user; empty = untouched. |
| `buho.seguridad.campo-mensaje` | `mensaje` | JSON field of the error body. |
| `buho.seguridad.mensaje-no-autorizado` | `No autorizado: token ausente, inválido o vencido` | 401 message. |

## Security limits

- The endpoints read, save and delete **any** JPA entity managed by the application. Never expose them without
  protection: enable the JWT filter (with a `VerificadorAcceso` for permissions), use Spring Security, or keep them
  on an internal network.
- The JWT filter only supports HMAC (`HS256`, `HS384`, `HS512`); it checks signature, algorithm and `exp`. It does not
  check `nbf`, `iss` or `aud`; add those checks in a `VerificadorAcceso` if you need them.
- Each query has a 10-second timeout.
- Report vulnerabilities privately as described in [SECURITY.md](SECURITY.md).

## Sponsorship

buho-api is free software. GitHub Sponsors and Open Collective are coming soon, with three tiers: **Individual**
(name in the README), **Company** (logo in the README and docs) and **Support** (paid integration support or
consulting). See [Patrocinio](README.md#patrocinio).

## License

[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
