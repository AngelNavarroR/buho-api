---
title: "Filtered, paginated queries over your JPA entities without one controller per entity"
description: "Buho API: a Spring Boot library that takes JSON filters and builds the query with the Criteria API. What it solves, how to use it, and when not to."
lang: en
---

[Home (Spanish)](../index.md) · [Versión en español](../articulos/busquedas-jpa-sin-controladores.md)

# Filtered, paginated queries over your JPA entities without one controller per entity

Most line-of-business apps have the same screens: a product grid filtered by name and category, an orders grid
filtered by date range, a categories list. Each one needs an endpoint, a filter DTO, a `Specification` or a query, a
count for the paginator, and tests. The code is nearly the same from one entity to the next, and you still write it
every time.

**Buho API** is a Spring Boot 3 library that does it another way. It exposes one set of `POST` endpoints. Each request
carries the **JPA entity name** and the **filters as JSON**, and the library builds the query with the JPA Criteria
API. This post covers what it solves, how to use it with version 1.0.22 and, above all, when **not** to use it.

## What it does (and what it doesn't)

- Queries any entity in the persistence context by name (`"Producto"`), with filters, ordering, offset or cursor
  pagination, count, max and exists.
- Filters accept dotted paths (`categoria.nombre`) and joins are created automatically: `ManyToOne`, `OneToMany` and
  `ManyToMany`.
- With `columns` it returns only the requested fields, as a list of maps, instead of the whole entity.
- For paginated queries, the total count comes back in the `rootSize` response header.
- Optionally, a servlet filter validates HMAC-signed JWTs before requests reach the endpoints.
- It ships a client to call those endpoints from another service.

It does not generate UIs, it is not a new ORM, and it does not replace Spring Data. It runs on the `EntityManager`
your application already has.

A note on naming: the library comes from a Spanish-speaking codebase, so the JSON keys and some class names are in
Spanish (`comparador` = comparator, `values`, `BusquedaModel` = search model). The examples below use them as they are.

## Installation

Requirements: Java 17+, Spring Boot 3.2 or later, Hibernate 6.x and a servlet web application (Spring MVC). The library
does not pin Spring versions: it uses your application's.

```xml
<dependency>
    <groupId>io.github.angelnavarror</groupId>
    <artifactId>buho-api</artifactId>
    <version>1.0.22</version>
</dependency>
```

Auto-configuration registers the endpoints under `buho.path` (default `/filters`):

```yaml
buho:
  path: /filters
  debug: false
```

## Sample model

Entity and field names are in Spanish to match the library: `Producto` (product), `Categoria` (category), `Pedido`
(order), `nombre` (name), `precio` (price), `fecha` (date), `estado` (status).

```java
@Entity
public class Categoria {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String nombre;
}

@Entity
public class Producto {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String codigo;
    private String nombre;
    private BigDecimal precio;
    private Integer stock;
    private String estado;

    @ManyToOne(fetch = FetchType.LAZY)
    private Categoria categoria;
}

@Entity
public class Pedido {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private LocalDate fecha;
    private String estado;
    private BigDecimal total;

    @ManyToMany(fetch = FetchType.LAZY)
    private List<Producto> productos;
}
```

You need no extra controller, repository or DTO to query these three entities.

### Returning DTOs instead of entities

By default the response is the serialized entity. If you prefer a DTO, the library supports it (since 1.0.22) through
a mapper registered as a Spring bean:

1. The mapper class is named after the entity plus `Mapper`: `ProductoMapper` for `Producto`.
2. It has a public `toDto` method that takes the `List` of entities and returns the list of DTOs.
3. The request sends `"resolverDto": true`.

With MapStruct the interface is enough: the generated implementation (`ProductoMapperImpl`) is the bean.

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

It applies to `/findBy` and `/findBy/page` when the response is entities, that is, without `columns` or `functions`. A
hand-written mapper works too, as long as it is a bean (`@Component`) with that name and method. Without a mapper,
entities are returned and a warning is logged. The library does not ship MapStruct: if you use it, declare it in your
project.

## A paginated query

Products whose name starts with "caf", in the "Bebidas" (beverages) category, priced between 2.50 and 10, ordered by
name, first page of 20:

```http
POST /filters/findBy/page
Content-Type: application/json

{
  "entity": "Producto",
  "columns": ["id", "codigo", "nombre", "precio", "categoria.nombre"],
  "filters": {
    "nombre": { "comparador": "STARTS_WITH", "values": ["caf"] },
    "categoria.nombre": "Bebidas",
    "precio": { "comparador": "BETWEEN", "values": [2.50, 10.00] }
  },
  "orders": { "nombre": "ASC" },
  "first": 0,
  "pageSize": 20
}
```

Response (sample data):

```http
HTTP/1.1 200
rootSize: 2
Content-Type: application/json

[
  { "id": 12, "codigo": "BEB-012", "nombre": "Cafe molido 250 g", "precio": 4.90, "categoria.nombre": "Bebidas" },
  { "id": 31, "codigo": "BEB-031", "nombre": "Cafe soluble 100 g", "precio": 6.75, "categoria.nombre": "Bebidas" }
]
```

What happens inside:

- `categoria.nombre` creates the `Producto → Categoria` join, both in the filter and in the selected columns.
- A plain value (`"Bebidas"`) means equality. An object with `comparador` and `values` supports `NE`, `GT`, `GTE`,
  `LT`, `LTE`, `LIKE`, `STARTS_WITH`, `ENDS_WITH`, `IN`, `NOT_IN`, `BETWEEN`, `IS_NULL`, `IS_NOT_NULL`, plus `OR`/`AND`
  groups on one field or across fields.
- On text columns, each condition applies `UPPER` and `TRIM` by default (case-insensitive match). With
  `"upper": false, "trim": false` the column stays bare, so the database can use an index.
- If the page comes back short, the total is computed without running `COUNT`. On PostgreSQL, the `COUNT` is also
  cached per entity and filters until the table changes.
- A query with no rows returns `[]` with `rootSize: 0`. A failure returns `409` with the detail in the `error` header,
  so the client can tell "no data" from "something broke".

If a browser on another origin calls the API, add `rootSize` to the exposed headers in your CORS configuration.
Otherwise JavaScript can't read it.

The same model works for counting. Orders placed in November:

```http
POST /filters/findBy/count

{
  "entity": "Pedido",
  "filters": {
    "fecha": { "comparador": "BETWEEN", "values": ["2026-11-01", "2026-11-30"] }
  }
}
```

It returns a number. `/findBy/exists` returns `true` or `false`, and `/findBy/max` returns the maximum of an integer column.

From Java, use the builder:

```java
BusquedaModel q = BusquedaModel.builder("Producto")
        .columns("id", "codigo", "nombre", "precio", "categoria.nombre")
        .whereCondition("nombre", new BusquedaModel.WhereCondition("STARTS_WITH", List.of("caf")))
        .where("categoria.nombre", "Bebidas")
        .whereCondition("precio", BusquedaModel.WhereCondition.between(new BigDecimal("2.50"), new BigDecimal("10.00")))
        .order("nombre", "ASC")
        .first(0).pageSize(20)
        .build();
```

For large tables there is cursor (seek) pagination (`seek`, `cursorField`, `cursorValue`, `cursorIdValue`), which
avoids `OFFSET`. Also, when a paginated query takes longer than `buho.aviso-indice-millis` (1500 ms by default), the
library checks `pg_indexes` and logs the missing index. This works on PostgreSQL only, and it does not create
anything.

## Security: JWT filter

By default the endpoints are **not protected at all**. Turn the token filter on like this:

```yaml
buho:
  seguridad:
    exigir-token: true           # "require token"
    jwt:
      secret: ${JWT_SECRET}      # from an environment variable, never in the repository
      algoritmos: HS256,HS512
      claim-usuario: sub
    rutas-publicas: /actuator/**
```

The filter reads `Authorization: Bearer <JWT>` and checks the HMAC signature, the allowed algorithm, expiry and,
when present, `nbf`. If you set `jwt.emisor` and `jwt.audiencia`, it also requires `iss` and `aud`. Without a valid
token it returns a JSON `401`. The token's user is available through `UsuarioActual.actual()`.

To authorize, not just authenticate, declare a `VerificadorAcceso` ("access checker") bean. The filter calls it after
the token passes. For example, to let only some users write (if nobody should write through these endpoints,
`buho.escritura.habilitada=false` is enough):

```java
@Component
public class RestrictedWrites implements VerificadorAcceso {
    private static final Set<String> CAN_WRITE = Set.of("admin-inventario");

    @Override
    public void verificar(HttpServletRequest request, String usuario, String token) {
        String uri = request.getRequestURI();
        boolean writes = uri.contains("/filters/save/") || uri.contains("/filters/eliminar/");
        if (writes && !CAN_WRITE.contains(usuario)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Operation not allowed.");
        }
    }
}
```

The filter supports HMAC only (HS256, HS384, HS512). It does not validate RSA tokens or fetch a JWKS. If your issuer is
an OAuth2/OIDC server, use Spring Security instead.

## Calling the search from another service

When one service needs data owned by another service that also uses Buho API, `ClienteBusquedaRemota` ("remote search
client") saves you the HTTP client code:

```java
ClienteBusquedaRemota<Producto> products =
        ClienteBusquedaRemota.para(Producto.class, "Producto", "codigo", Producto::getCodigo)
                .url(inventoryUrl)
                .lote(100, 10_000)
                .vigencia(Duration.ofMinutes(5), Duration.ofSeconds(30))
                .encabezados(h -> h.setBearerAuth(currentToken()))
                .build();

Map<String, Producto> byCode = products.porClaves(orderCodes);      // one IN per 100 codes
ClienteBusquedaRemota.Pagina<Producto> page = products.buscar(q);   // rows + total (rootSize)
```

It batches keys into `IN` queries, caches both hits and misses with separate TTLs, and throws a configurable exception
(`503` by default) when the other service does not answer.

## Limits: when NOT to use it

The shortcut has a cost, and it is better to say so plainly.

1. **It exposes your data model as is.** By default, any entity in the persistence context can be queried by name,
   and any attribute can be filtered or listed in `columns`. Since 1.0.22, `buho.entidades-permitidas` limits which
   entities can be read or written, joins included. Still, every attribute of an allowed entity is visible: if it holds
   sensitive data (password hashes, personal data), put a control in front (a gateway, Spring Security or a
   `VerificadorAcceso`). Returning DTOs hides fields in the response, but filters can still use any attribute.
2. **Write and delete endpoints are mapped.** Besides search, the library registers `/save/entiti`,
   `/save/entiti/map` and `/eliminar/entiti`. Since 1.0.22, `buho.escritura.habilitada=false` turns them off (they
   return `403`). If you keep them on, protect them.
3. **The token authenticates. It does not authorize per row.** It doesn't know that user A may only see their own
   store's orders. That kind of rule belongs in your code.
4. **No `pageSize` cap by default.** If the client omits it, `/findBy` returns every row that matches the filter.
   Since 1.0.22, `buho.page-size-maximo` makes it mandatory and caps it. Each query has a fixed 10 s timeout.
5. **Your schema is the contract.** Renaming an entity attribute breaks clients. For a public, versioned API, an
   explicit DTO and controller make a better contract. With `resolverDto` the response stays stable when the entity
   changes, but filter names are still the entity's.
6. **Errors name the failing field.** On a `409`, the `error` header names the entity, the field and the operator (not
   the values sent). That reveals names from your model to the caller.
7. **Full entities are serialized with their relations.** With `LAZY` relations, ask for `columns` or return a DTO
   instead of the whole entity.

If you run 1.0.21 or earlier, upgrade: those versions allow SQL injection through `functions`. Since 1.0.22 only the
functions in `buho.funciones-permitidas` are accepted, with entity paths as arguments.

It fits best in a back office or an internal service behind a gateway, with many query grids and one team owning both
schema and client. For a public, multi-tenant API or one with fine-grained access rules, it is probably the wrong
tool.

## Try it

- Code and docs: <https://github.com/AngelNavarroR/buho-api> (English README: `README.en.md`; the full docs are in Spanish)
- Maven Central: `io.github.angelnavarror:buho-api:1.0.22`
- License: Apache 2.0

If you try it, I mainly want criticism: what is missing before you'd use it, what looks risky, and what behaviour
surprised you. Issues are open.
