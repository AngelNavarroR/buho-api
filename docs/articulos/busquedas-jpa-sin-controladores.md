---
title: "Búsquedas filtradas y paginadas sobre entidades JPA sin usar un controlador por entidad"
description: "Buho API: una librería Spring Boot que recibe filtros en JSON y arma la consulta con Criteria API. Qué resuelve, cómo se usa y cuándo no conviene."
lang: es
---

[Inicio](../index.md) · [English version](../articles/jpa-searches-without-controllers.md)

# Búsquedas filtradas y paginadas sobre entidades JPA sin usar un controlador por entidad

Casi toda aplicación de gestión tiene las mismas pantallas: una grilla de productos con filtro por nombre y categoría,
otra de pedidos por rango de fechas, otra de categorías. Cada una pide su endpoint, su DTO de filtros, su
`Specification` o su consulta, su conteo para el paginador y sus pruebas. El código se parece mucho de una entidad a
otra, pero hay que escribirlo cada vez.

**Buho API** es una librería para Spring Boot 3 que toma otro camino: expone un único conjunto de endpoints `POST`
que reciben un modelo con el **nombre de la entidad JPA** y los **filtros en JSON**, y arma la consulta con la Criteria API de JPA.
Este artículo describe cómo se usa con la versión 1.0.22 y, sobre todo, cuándo **no** conviene usarla.

## Qué hace (y qué no)

- Busca sobre cualquier entidad del contexto de persistencia por su nombre (`"Producto"`), con filtros, orden,
  paginación por offset o por cursor, conteo, máximo y existencia.
- Los filtros aceptan rutas con punto (`categoria.nombre`) y crea los joins solo: `ManyToOne`, `OneToMany` y
  `ManyToMany`.
- Con `columns` devuelve solo los campos pedidos, como lista de mapas, en lugar de la entidad entera.
- En la búsqueda paginada, el total viaja en el header `rootSize`.
- Opcionalmente, un filtro valida tokens JWT firmados con HMAC antes de llegar a los endpoints.
- Trae un cliente para consumir esos endpoints desde otro servicio.

No genera pantallas, no es un ORM nuevo y no reemplaza a Spring Data: corre sobre el `EntityManager` que ya tiene tu
aplicación.

## Instalación

Requisitos: Java 17+, Spring Boot 3.2 o superior, Hibernate 6.x y una aplicación web servlet (Spring MVC). La librería
no fija versiones de Spring: usa las de tu aplicación.

```xml

<dependency>
    <groupId>io.github.angelnavarror</groupId>
    <artifactId>buho-api</artifactId>
    <version>1.0.22</version>
</dependency>
```

La autoconfiguración registra los endpoints bajo `buho.path` (por omisión `/filters`):

```yaml
buho:
  path: /filters
  debug: false
```

## El modelo de ejemplo

```java

@Entity
public class Categoria {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String nombre;
}

@Entity
public class Producto {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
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
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private LocalDate fecha;
    private String estado;
    private BigDecimal total;

    @ManyToMany(fetch = FetchType.LAZY)
    private List<Producto> productos;
}
```

No hace falta ningún controlador, repositorio ni DTO adicional para buscar sobre estas tres entidades.

### Responder con DTO en lugar de la entidad

Por omisión la respuesta es la entidad serializada. Si prefieres un DTO, la librería lo soporta (desde la 1.0.22) con
un mapper registrado como bean de Spring:

1. La clase del mapper se llama como la entidad seguida de `Mapper`: `ProductoMapper` para `Producto`.
2. Tiene un método público `toDto` que recibe la `List` de entidades y devuelve la lista de DTO.
3. La búsqueda manda `"resolverDto": true`.

Con MapStruct basta la interfaz: la implementación que genera (`ProductoMapperImpl`) es el bean.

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

Aplica en `/findBy` y `/findBy/page` cuando la respuesta son entidades, es decir, sin `columns` ni `functions`. Un
mapper escrito a mano también sirve si es un bean (`@Component`) con ese nombre y ese método. Si no hay mapper, se
devuelven las entidades y queda un aviso en el log. La librería no trae MapStruct: si lo usas, decláralo en tu
proyecto.

## Una búsqueda paginada

Productos cuyo nombre empieza con «caf», de la categoría «Bebidas», con precio entre 2,50 y 10, ordenados por nombre,
primera página de 20:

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

Respuesta (los datos son ilustrativos):

```http
HTTP/1.1 200
rootSize: 2
Content-Type: application/json

[
  { "id": 12, "codigo": "BEB-012", "nombre": "Cafe molido 250 g", "precio": 4.90, "categoria.nombre": "Bebidas" },
  { "id": 31, "codigo": "BEB-031", "nombre": "Cafe soluble 100 g", "precio": 6.75, "categoria.nombre": "Bebidas" }
]
```

Lo que pasa por dentro:

- `categoria.nombre` genera el join `Producto → Categoria`, tanto en el filtro como en las columnas.
- Un valor simple (`"Bebidas"`) es una igualdad. Un objeto con `comparador` y `values` permite `NE`, `GT`, `GTE`,
  `LT`, `LTE`, `LIKE`, `STARTS_WITH`, `ENDS_WITH`, `IN`, `NOT_IN`, `BETWEEN`, `IS_NULL`, `IS_NOT_NULL`, y
  combinaciones `OR`/`AND` sobre un mismo campo o sobre varios.
- En columnas de texto, cada condición aplica `UPPER` y `TRIM` por omisión (búsqueda sin distinguir mayúsculas).
  Con `"upper": false, "trim": false` la columna queda limpia y la base puede usar un índice.
- Si la página llega incompleta, el total se calcula sin lanzar el `COUNT`. En PostgreSQL, además, el `COUNT` se
  guarda en caché por entidad y filtros mientras la tabla no cambie.
- Una búsqueda sin resultados responde `[]` con `rootSize: 0`. Un error responde `409` con el detalle en el header
  `error`, para que el cliente distinga «no hay datos» de «algo falló».

Si consumes la API desde un navegador en otro origen, agrega `rootSize` a los headers expuestos de tu configuración
CORS; si no, el JavaScript no lo ve.

El mismo modelo sirve para contar. Pedidos de noviembre:

```http
POST /filters/findBy/count

{
  "entity": "Pedido",
  "filters": {
    "fecha": { "comparador": "BETWEEN", "values": ["2026-11-01", "2026-11-30"] }
  }
}
```

Responde un número. `/findBy/exists` responde `true` o `false`, y `/findBy/max` el máximo de una columna entera.

Desde Java se arma igual con el builder:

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

Para tablas grandes hay paginación por cursor (`seek`, `cursorField`, `cursorValue`, `cursorIdValue`), que evita el
`OFFSET`. Además, cuando una búsqueda paginada tarda más que `buho.aviso-indice-millis` (1500 ms por omisión), la
librería revisa `pg_indexes` y muestra en el log el índice que falta. Está diseñado solo para PostgreSQL y no crea nada.

## Seguridad: token JWT

Por omisión los endpoints **no tienen ninguna protección**. El filtro de token se activa así:

```yaml
buho:
  seguridad:
    exigir-token: true
    jwt:
      secret: ${JWT_SECRET}      # por variable de entorno, nunca en el repositorio
      algoritmos: HS256,HS512
      claim-usuario: sub
    rutas-publicas: /actuator/**
```

El filtro lee `Authorization: Bearer <JWT>` y valida la firma HMAC, el algoritmo permitido, la expiración y, si viene, `nbf`.
Si configuras `jwt.emisor` y `jwt.audiencia`, exige también `iss` y `aud`. Sin token válido responde `401` con un JSON.
El usuario del token queda disponible con `UsuarioActual.actual()`.

Para autorizar, y no solo autenticar, se declara un bean `VerificadorAcceso`. El filtro lo llama después de validar el
token. Por ejemplo, para que solo algunos usuarios escriban (si nadie debe escribir por estos endpoints, basta
`buho.escritura.habilitada=false`):

```java
@Component
public class EscrituraRestringida implements VerificadorAcceso {
    private static final Set<String> PUEDEN_ESCRIBIR = Set.of("admin-inventario");

    @Override
    public void verificar(HttpServletRequest request, String usuario, String token) {
        String uri = request.getRequestURI();
        boolean escribe = uri.contains("/filters/save/") || uri.contains("/filters/eliminar/");
        if (escribe && !PUEDEN_ESCRIBIR.contains(usuario)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Operación no permitida.");
        }
    }
}
```

Este filtro es solo HMAC (HS256, HS384, HS512). No valida tokens RSA ni consulta JWKS: si tu emisor es un servidor
OAuth2/OIDC, usa Spring Security.

## Consumir la búsqueda desde otro servicio

Cuando un servicio necesita datos que viven en otro que también usa Buho API, `ClienteBusquedaRemota` evita escribir
el cliente HTTP:

```java
ClienteBusquedaRemota<Producto> productos =
        ClienteBusquedaRemota.para(Producto.class, "Producto", "codigo", Producto::getCodigo)
                .url(urlInventario)
                .lote(100, 10_000)
                .vigencia(Duration.ofMinutes(5), Duration.ofSeconds(30))
                .encabezados(h -> h.setBearerAuth(tokenActual()))
                .build();

Map<String, Producto> porCodigo = productos.porClaves(codigosDelPedido); // un IN por cada 100 códigos
ClienteBusquedaRemota.Pagina<Producto> pagina = productos.buscar(q);    // filas + total (rootSize)
```

Agrupa las claves en lotes con un `IN`, guarda en caché lo encontrado y lo no encontrado con vigencias distintas, y
si el otro servicio no responde lanza una excepción configurable (por omisión, `503`).

## Límites: cuándo NO usarlo

En estos casos es mejor no usarlo, o usarlo con cuidado.

1. **Expone tu modelo de datos tal cual.** Por omisión, cualquier entidad del contexto de persistencia se puede
   consultar por su nombre, y cualquier atributo se puede filtrar o pedir en `columns`. Desde la 1.0.22,
   `buho.entidades-permitidas` limita qué entidades se leen o escriben, también a través de un join. Aun así, dentro
   de una entidad permitida todos sus atributos quedan a la vista: si hay datos sensibles (hashes de contraseña, datos
   personales), pon un control delante (un gateway, Spring Security o un `VerificadorAcceso`). Responder con DTO
   oculta campos en la respuesta, pero los filtros pueden seguir usando cualquier atributo.
2. **Escritura y borrado vienen montados.** Además de las búsquedas, la librería registra `/save/entiti`,
   `/save/entiti/map` y `/eliminar/entiti`. Desde la 1.0.22 se apagan con `buho.escritura.habilitada=false` (responden
   `403`). Si los dejas encendidos, protégelos.
3. **El token autentica, pero no autoriza por fila.** No sabe que el usuario A solo debe ver los pedidos de su
   tienda. Ese tipo de regla va en tu código.
4. **Sin tope de `pageSize` por omisión.** Si el cliente no lo manda, `/findBy` devuelve todas las filas que cumplan
   el filtro. Desde la 1.0.22, `buho.page-size-maximo` lo vuelve obligatorio y le pone tope. Cada consulta tiene un
   timeout fijo de 10 s.
5. **El contrato es tu esquema.** Renombrar un atributo de la entidad rompe a los clientes. En una API pública con
   versionado, un DTO y un controlador explícitos son mejor contrato. Con `resolverDto` la respuesta se mantiene
   aunque cambie la entidad, pero los nombres de los filtros siguen siendo los de la entidad.
6. **El error dice qué campo falló.** En un `409`, el header `error` nombra la entidad, el campo y el comparador (no
   los valores enviados). Eso revela nombres de tu modelo a quien llama.
7. **Las entidades completas se serializan con sus relaciones.** Con relaciones `LAZY`, pide `columns` o responde
   con un DTO en lugar de la entidad entera.

Si usas la 1.0.21 o una anterior, actualiza: esas versiones permiten inyección SQL a través de `functions`. Desde la
1.0.22 solo se aceptan las funciones de `buho.funciones-permitidas`, con rutas de la entidad como argumentos.

Donde mejor encaja es un backoffice o un servicio interno, detrás de un gateway, con muchas grillas de consulta y un
solo equipo dueño del esquema y del cliente. Para una API pública, multi-tenant o con reglas de acceso finas,
probablemente no te conviene.

## Probarlo

- Código y documentación: <https://github.com/AngelNavarroR/buho-api>
- Maven Central: `io.github.angelnavarror:buho-api:1.0.22`
- Licencia: Apache 2.0

Si lo pruebas, me interesa sobre todo la crítica: qué falta para que lo usarías, qué te parece riesgoso y qué
comportamiento te sorprendió. Los issues están abiertos.
