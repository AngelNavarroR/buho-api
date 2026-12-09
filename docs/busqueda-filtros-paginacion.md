---
title: Búsqueda, filtros y paginación
---

# Búsqueda, filtros y paginación

[Inicio](index.md) · [Guardar y eliminar](guardar-eliminar.md) · [Seguridad JWT](seguridad-jwt.md) ·
[Cliente remoto](cliente-busqueda-remota.md) · [Configuración](configuracion.md) · [Caché e índices](cache-e-indices.md) ·
[Preguntas frecuentes](preguntas-frecuentes.md) · [Migración](migracion.md)

buho-api arma la consulta JPA (`CriteriaQuery`) a partir de un JSON con el nombre de la entidad, los filtros, el
orden y la página. No hace falta escribir repositorios ni controladores para cada pantalla de listado.

## Contenido

- [Modelo de ejemplo](#modelo-de-ejemplo)
- [Endpoints](#endpoints)
- [BusquedaModel](#busquedamodel)
- [WhereCondition y comparadores](#wherecondition-y-comparadores)
- [JOINs por rutas con punto](#joins-por-rutas-con-punto)
- [Columnas (SELECT específico)](#columnas-select-específico)
- [Paginación y total](#paginación-y-total)
- [Paginación por cursor (seek)](#paginación-por-cursor-seek)
- [OR y AND](#or-y-and)
- [Funciones y agrupación](#funciones-y-agrupación)
- [Resultado en DTO (`resolverDto`)](#resultado-en-dto-resolverdto)
- [Errores 409 y 403](#errores-409-y-403)
- [Ejemplos JSON](#ejemplos-json)
- [Builder en Java](#builder-en-java)
- [Fechas: DateTimeSettings](#fechas-datetimesettings)

---

## Modelo de ejemplo

Todos los ejemplos usan cuatro entidades: un catálogo de productos y sus pedidos.

```
┌──────────────┐  M:N  ┌──────────────┐  1:N  ┌──────────────┐  M:1  ┌──────────────┐
│  Categoria   │<──────│   Producto   │──────>│ LineaPedido  │──────>│    Pedido    │
├──────────────┤       ├──────────────┤       ├──────────────┤       ├──────────────┤
│ id           │       │ id           │       │ id           │       │ id           │
│ nombre       │       │ codigo       │       │ cantidad     │       │ numero       │
│ grupo        │       │ nombre       │       │ precioUnit.  │       │ cliente      │
└──────────────┘       │ precio       │       │ producto(FK) │       │ email        │
  producto_categoria   │ fechaAlta    │       │ pedido (FK)  │       │ fecha        │
  (tabla intermedia)   │ estado       │       └──────────────┘       │ estado       │
                       └──────────────┘                              │ total        │
                                                                     └──────────────┘
```

```java
@Entity
@Table(name = "categoria")
public class Categoria {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String nombre;
    private String grupo;
}

@Entity
@Table(name = "producto")
public class Producto {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String codigo;
    private String nombre;
    private BigDecimal precio;
    private Date fechaAlta;
    private String estado;                       // A = activo, I = inactivo

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "producto_categoria",
            joinColumns = @JoinColumn(name = "producto_id"),
            inverseJoinColumns = @JoinColumn(name = "categoria_id"))
    private List<Categoria> categorias;          // ManyToMany

    @OneToMany(mappedBy = "producto", fetch = FetchType.LAZY)
    private List<LineaPedido> lineas;            // OneToMany
}

@Entity
@Table(name = "pedido")
public class Pedido {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String numero;
    private String cliente;
    private String email;
    private Date fecha;
    private String estado;                       // PENDIENTE, ENVIADO, ENTREGADO, ANULADO
    private BigDecimal total;

    @OneToMany(mappedBy = "pedido", fetch = FetchType.LAZY)
    private List<LineaPedido> lineas;            // OneToMany
}

@Entity
@Table(name = "linea_pedido")
public class LineaPedido {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Integer cantidad;
    private BigDecimal precioUnitario;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "producto_id")
    private Producto producto;                   // ManyToOne

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "pedido_id")
    private Pedido pedido;                       // ManyToOne
}
```

> `entity` es el **nombre de entidad JPA** (por omisión, el nombre simple de la clase: `"Producto"`). Se compara sin
> distinguir mayúsculas.

---

## Endpoints

Todos son `POST`, reciben JSON y responden JSON. La ruta base es `buho.path` (por omisión `/filters`).

| Endpoint | Cuerpo | Respuesta | Si falla |
|----------|--------|-----------|----------|
| `/filters/findBy` | `BusquedaModel` | Lista de entidades o de mapas (`[]` sin resultados) | 409 + cabecera `error` |
| `/filters/findBy/page` | `BusquedaModel` | Página; total en la cabecera `rootSize` | 409 + cabecera `error` |
| `/filters/findBy/count` | `BusquedaModel` | `Long` con el total | 409 + cabecera `error` (desde 1.0.22 ante cualquier error; antes, `0` si no era un filtro inválido) |
| `/filters/findBy/exists` | `BusquedaModel` | `true` / `false` | 409 + cabecera `error` (desde 1.0.22 ante cualquier error; antes, `false` si no era un filtro inválido) |
| `/filters/findBy/max` | `BusquedaModel` | `Long`: máximo de la primera columna de `columns` (entera) con los filtros; `0` sin filas. Desde 1.0.22 (antes, siempre `0`) | 409 + cabecera `error` |
| `/filters/save/entiti` | `GuardarModel` | `Respuesta` | 409 o 403 + cabecera `error`; ver [Guardar y eliminar](guardar-eliminar.md) |
| `/filters/save/entiti/map` | `GuardarModel` | `Respuesta` | 409 o 403 + cabecera `error`; ver [Guardar y eliminar](guardar-eliminar.md) |
| `/filters/eliminar/entiti` | `GuardarModel` | `Respuesta` con `estado` | 409 o 403 + cabecera `error`; ver [Guardar y eliminar](guardar-eliminar.md) |

> Estos endpoints leen, guardan y eliminan **cualquier** entidad JPA de la aplicación. No los publique sin
> protección: active el [filtro JWT](seguridad-jwt.md), use Spring Security o déjelos solo en la red interna. Desde
> 1.0.22 puede además limitar las entidades, cerrar la escritura y poner un tope de página (ver
> [Configuración](configuracion.md#límites-de-los-endpoints-desde-1022)). Errores posibles en
> [Errores 409 y 403](#errores-409-y-403).

---

## BusquedaModel

### Campos principales

| Campo | Tipo | Por omisión | Descripción |
|-------|------|-------------|-------------|
| `entity` | `String` | *obligatorio* | Nombre de la entidad JPA (`"Producto"`). |
| `filters` | `Map<String, Object>` | `null` | Condiciones WHERE, unidas con AND. La clave es el campo o una ruta con punto; el valor es un valor simple (igualdad) o un `WhereCondition`. |
| `orders` | `Map<String, String>` | `null` | Orden: campo → `"ASC"` o `"DESC"` (sin distinguir mayúsculas; otro valor responde 409). Si hay orden y no incluye el id, se añade el id al final para que la página sea estable, salvo con `distinct` y `columns` o `functions`. |
| `columns` | `List<String>` | `null` | Columnas del SELECT. Sin columnas devuelve la entidad completa. |
| `functions` | `Map<String, Object>` | `null` | Funciones SQL por columna (ver [Funciones](#funciones-y-agrupación)). |
| `groupsBy` | `List<String>` | `null` | Campos del GROUP BY. |
| `first` | `Integer` | `null` | Desplazamiento (fila inicial, desde 0). |
| `pageSize` | `Integer` | `null` | Filas por página. Sin `pageSize` no hay límite, salvo que la aplicación fije `buho.page-size-maximo`: entonces es obligatorio y no puede pasar del tope (409). |
| `distinct` | `Boolean` | `true` | Aplica DISTINCT. En tablas grandes conviene `false` si no hay joins que dupliquen filas. |
| `unicoResultado` | `Boolean` | `false` | Devuelve un solo objeto en vez de una lista (`null` si no hay). |

### Paginación por cursor

| Campo | Tipo | Descripción |
|-------|------|-------------|
| `seek` | `Boolean` | `true` activa la paginación por cursor. |
| `cursorField` | `String` | Campo por el que se ordena (admite ruta con punto). |
| `cursorDirection` | `String` | `"ASC"` o `"DESC"`. |
| `cursorValue` | `Object` | Valor de `cursorField` en la última fila recibida. |
| `cursorIdValue` | `Object` | Id de la última fila recibida (desempate). |

### Serialización

| Campo | Tipo | Descripción |
|-------|------|-------------|
| `gson` | `Boolean` | Serializa el resultado con Gson. |
| `unproxy` | `Boolean` | Quita los proxies de Hibernate antes de serializar. |
| `ignoreFieldsGson` | `List<String>` | Campos que Gson omite. |
| `ignoreClassGson` | `List<Class>` | Clases que Gson omite. **Solo desde Java** (desde 1.0.22 no se lee del JSON). |
| `ignoreClassGsonw` | `List<String>` | Entidades que Gson omite, por su nombre JPA (`"Categoria"`). Es la forma de hacerlo desde JSON. |
| `resolverDto` | `Boolean` | Convierte la lista con el bean `<Entidad>Mapper` (método `toDto(List)`). Ver [Resultado en DTO](#resultado-en-dto-resolverdto). |

---

## WhereCondition y comparadores

Un filtro con valor simple (`"estado": "A"`) es una igualdad. Para otro operador se usa un objeto `WhereCondition`:

| Campo | Tipo | Por omisión | Descripción |
|-------|------|-------------|-------------|
| `comparador` | `String` | `"EQ"` | Operador (tabla de abajo). No distingue mayúsculas: `startsWith` = `STARTSWITH`. |
| `values` | `List<Object>` | — | Valores. Los operadores `OR` y `AND` reciben aquí otros `WhereCondition`. |
| `upper` | `Boolean` | `true` | Compara en mayúsculas (columna y valor). |
| `trim` | `Boolean` | `true` | Recorta espacios de la columna y del valor. |

> **Índices.** Con `upper` o `trim` en `true`, la columna va envuelta en `UPPER(TRIM(col))` y la base no puede usar
> su índice. En columnas de código, estado o id use `"upper": false, "trim": false` y mande el valor ya normalizado.
> Un valor simple (`"estado": "A"`) usa los valores por omisión, o sea `upper` y `trim` en `true`.

### Comparadores

| Comparador (y alias) | SQL aproximado | Valores |
|----------------------|----------------|---------|
| `EQ`, `=`, `EQUAL` | `= v` | 1 |
| `NE`, `NOT_EQUAL`, `NOTEQUAL` | `<> v`; con varios valores, `NOT IN (v1, v2, …)` | 1+ |
| `GT`, `>` | `> v` | 1 |
| `GTE`, `>=` (y `GE` desde 1.0.20) | `>= v` | 1 |
| `LT`, `<` | `< v` | 1 |
| `LTE`, `<=` (y `LE` desde 1.0.20) | `<= v` | 1 |
| `LIKE`, `CONTAINS` | `LIKE '%v%'` (los `%` y `_` del valor se escapan); con varios valores, unidos con `OR` | 1+ |
| `NOT_LIKE`, `NOTLIKE`, `NOT_CONTAINS`, `NOTCONTAINS` | `NOT LIKE '%v%'`; con varios valores, no contiene ninguno | 1+ |
| `STARTS_WITH`, `STARTSWITH` | `LIKE 'v%'`; con varios valores, unidos con `OR` | 1+ |
| `ENDS_WITH`, `ENDSWITH` | `LIKE '%v'`; con varios valores, unidos con `OR` | 1+ |
| `IN` | `IN (v1, v2, …)` | 1+ |
| `NOT_IN`, `NOTIN` | `NOT IN (v1, v2, …)` | 1+ |
| `BETWEEN` | `BETWEEN v1 AND v2` | 2 |
| `IS_NULL`, `ISNULL` | `IS NULL` | 0 |
| `IS_NOT_NULL`, `ISNOTNULL` | `IS NOT NULL` | 0 |
| `IS_EMPTY`, `ISEMPTY` | colección vacía | 0 |
| `IS_NOT_EMPTY`, `ISNOTEMPTY` | colección no vacía | 0 |
| `OR` | `(c1 OR c2 …)` | condiciones |
| `AND` | `(c1 AND c2 …)` | condiciones |

> **`GE` y `LE`.** Se aceptan como alias de `GTE`/`LTE` desde 1.0.20. En 1.0.19 y anteriores no están reconocidos
> y se evalúan como **igualdad**; ahí use `GTE`/`LTE` (o `>=`/`<=`). La fábrica Java `WhereCondition.gte(v)` genera
> `GE`, así que en esas versiones use `new WhereCondition("GTE", List.of(v))`.

> **Fechas en igualdad y `STARTS_WITH`.** Sobre un campo `Date`, `EQ` y `STARTS_WITH` comparan el día completo
> (de 00:00:00 a 23:59:59).

> **Comparador desconocido.** Desde 1.0.22 un comparador que no está en la tabla (`"XX"`, `"EQQ"`) responde 409. Antes
> se tomaba como igualdad. También responde 409 una condición sin `values` (salvo `IS_NULL`, `IS_NOT_NULL`,
> `IS_EMPTY` e `IS_NOT_EMPTY`) o con claves que no son de condición (`"comparator"`, `"valores"`): una condición solo
> admite `comparador`, `values`, `upper` y `trim`.

### Valor directo

| Valor en `filters` | Equivale a |
|--------------------|------------|
| `"estado": "A"` | `EQ` con `upper` y `trim` en `true` |
| `"estado": ["A", "B"]` | `IN` exacto, sin `upper` ni `trim` (desde 1.0.22) |
| `"estado": null` | 409: para buscar nulos use `IS_NULL` |

### Tipos admitidos en `values`

`String`, `Long`, `Integer`, `Short`, `Byte`, `Double`, `Float`, `Boolean`, `BigDecimal`, `BigInteger`, `Date`,
`LocalDate`, `LocalDateTime`, `OffsetDateTime`, `ZonedDateTime`, `Instant` y enums. El valor se convierte al tipo del
campo; si no se puede (campo inexistente, `"abc"` en un número, fecha ilegible) la búsqueda responde 409 con la
cabecera `error` (desde 1.0.21; antes el filtro se descartaba y salían todas las filas).

Desde 1.0.22 la conversión es estricta: un booleano solo acepta `true` o `false` (sin distinguir mayúsculas), una fecha
imposible (`2024-02-30`) responde 409 en lugar de ajustarse, y un número solo se lee como epoch con 10 dígitos o más
(`"123"` ya no es una fecha de 1970).

### Formatos de fecha

| Formato | Ejemplo |
|---------|---------|
| ISO-8601 instante | `2024-06-15T10:30:00Z` |
| `yyyy-MM-dd'T'HH:mm:ss` | `2024-06-15T10:30:00` |
| `yyyy-MM-dd HH:mm:ss` | `2024-06-15 10:30:00` |
| `dd/MM/yyyy HH:mm:ss` | `15/06/2024 10:30:00` |
| `yyyy-MM-dd` | `2024-06-15` |
| `dd/MM/yyyy` | `15/06/2024` |
| Milisegundos epoch | `1718441400000` |

Los campos `Date`, `OffsetDateTime`, `ZonedDateTime` e `Instant` aceptan todos estos formatos (los tres últimos desde
1.0.21); sin zona, el valor se toma en la zona de [DateTimeSettings](#fechas-datetimesettings). Una fecha sin hora es
el inicio del día, salvo el tope de un `BETWEEN`, que llega al fin del día.

---

## JOINs por rutas con punto

Una ruta con punto en `filters`, `columns`, `orders`, `groupsBy`, `functions` o `cursorField` crea los JOIN.

| Ruta (raíz) | Relación | JOIN |
|-------------|----------|------|
| `producto.nombre` (`LineaPedido`) | ManyToOne | `linea_pedido → producto` |
| `lineas.cantidad` (`Producto`) | OneToMany | `producto → linea_pedido` |
| `categorias.nombre` (`Producto`) | ManyToMany | `producto → producto_categoria → categoria` |
| `lineas.producto.codigo` (`Pedido`) | encadenado | `pedido → linea_pedido → producto` |

Los JOIN de un mismo segmento se reutilizan dentro de la consulta. En relaciones OneToMany y ManyToMany una fila
raíz puede repetirse; `distinct: true` (por omisión) lo evita.

Desde 1.0.22:

- Los JOIN son `LEFT`: ordenar o seleccionar por una relación nula, o filtrarla con `IS_NULL`, ya no quita filas.
- Una ruta tiene como máximo 6 segmentos (`a.b.c.d.e.f`) y cada segmento debe ser un nombre de atributo. Una ruta
  inexistente, en cualquier parte de la petición, responde 409.
- Si la aplicación fija `buho.entidades-permitidas`, una ruta que llega a una entidad fuera de la lista responde 409.

---

## Columnas (SELECT específico)

Con `columns`, la respuesta deja de ser una lista de entidades y pasa a ser una lista de mapas cuya clave es la ruta
pedida.

```json
{
  "entity": "Producto",
  "columns": ["id", "codigo", "nombre", "categorias.nombre"],
  "filters": { "estado": "A" },
  "first": 0,
  "pageSize": 10
}
```

```json
[
  { "id": 1, "codigo": "LAP-001", "nombre": "Portátil 14", "categorias.nombre": "Informática" },
  { "id": 1, "codigo": "LAP-001", "nombre": "Portátil 14", "categorias.nombre": "Oficina" }
]
```

> Con una columna de una relación OneToMany o ManyToMany sale una fila por cada elemento relacionado.

---

## Paginación y total

`/findBy/page` usa `first` y `pageSize` y devuelve el total en la cabecera `rootSize`:

- Si la página llega incompleta (vacía, única o última), el total es `first + filas` y no se ejecuta `COUNT`.
- Si llega llena, se ejecuta `COUNT`. En PostgreSQL el resultado se guarda en caché por entidad y filtros y se
  invalida cuando cambia el contador de escrituras de la tabla (ver [Caché e índices](cache-e-indices.md)).
- Si `first` pasa del final, o `pageSize` es 0, también se ejecuta `COUNT`: `rootSize` siempre es el total real
  (desde 1.0.22).
- Una búsqueda sin resultados responde `[]` con `rootSize: 0`.
- `first` y `pageSize` negativos responden 409. Con `buho.page-size-maximo`, `pageSize` es obligatorio y no puede
  pasar del tope.

Cada consulta, y su `COUNT`, tiene un tiempo máximo de 10 s.

---

## Paginación por cursor (seek)

Más eficiente que `first` en tablas grandes: en vez de saltar filas, filtra desde la última recibida.

1. Primera página: `seek: true`, `cursorField`, `cursorDirection`, `orders` con ese campo y sin `cursorValue`.
2. Páginas siguientes: los mismos datos más `cursorValue` (valor del campo en la última fila) y `cursorIdValue` (su
   id), con `first` en `0` o sin enviarlo.

El cursor no añade el `ORDER BY`: inclúyalo en `orders`. `cursorDirection` acepta `ASC` o `DESC` sin distinguir mayúsculas.
Desde 1.0.22, `seek` sin `cursorField` o `cursorDirection`, con otra dirección, o con `cursorIdValue` sin
`cursorValue` responde 409; `cursorValue` se convierte al tipo del campo con las mismas reglas que los filtros.

```json
{
  "entity": "Pedido",
  "filters": { "estado": "ENVIADO" },
  "orders": { "fecha": "DESC" },
  "seek": true,
  "cursorField": "fecha",
  "cursorDirection": "DESC",
  "cursorValue": "2024-06-15 10:30:00",
  "cursorIdValue": 5120,
  "pageSize": 50
}
```

---

## OR y AND

Los filtros de primer nivel se unen con AND. Para agrupar con OR, o para poner dos condiciones sobre el mismo campo,
use un `WhereCondition` con `comparador` `OR` o `AND` y las condiciones en `values`.

```json
{
  "entity": "Producto",
  "filters": {
    "codigo": {
      "comparador": "OR",
      "values": [
        { "comparador": "STARTS_WITH", "values": ["LAP"], "upper": false, "trim": false },
        { "comparador": "STARTS_WITH", "values": ["MON"], "upper": false, "trim": false }
      ]
    }
  },
  "orders": { "nombre": "ASC" }
}
```

SQL aproximado: `WHERE (p.codigo LIKE 'LAP%' OR p.codigo LIKE 'MON%') ORDER BY p.nombre, p.id`.

Para un OR entre **campos distintos**, cada elemento de `values` puede ser un mapa `{"campo": condición}`. La clave de
fuera tiene que ser un atributo real de la entidad aunque no se use (si no, responde 409 «Unable to locate Attribute»):

```json
{
  "entity": "Producto",
  "filters": {
    "id": {
      "comparador": "OR",
      "values": [
        { "codigo": { "comparador": "STARTS_WITH", "values": ["LAP"], "upper": false, "trim": false },
          "stock":  { "comparador": "EQ", "values": [0] } }
      ]
    }
  }
}
```

---

## Funciones y agrupación

En `functions` la **clave** es el nombre de la función SQL y el **valor** la columna (o lista de columnas). Si clave
y valor son iguales, la columna se selecciona tal cual.

Desde 1.0.22 la función debe estar en `buho.funciones-permitidas` (por omisión `count`, `sum`, `avg`, `min`, `max`,
`upper`, `lower`, `trim`, `length`, `coalesce`, `concat`, `abs`, `round`, `date_trunc` y `extract`; sin distinguir
mayúsculas) y cada argumento debe ser una ruta de la entidad. `date_trunc` y `extract` admiten además la unidad
como primer argumento (`{"date_trunc": ["month", "fecha"]}`). Lo demás responde 409 sin llegar a la base. Ver
[Configuración](configuracion.md#buhofunciones-permitidas).

```json
{
  "entity": "LineaPedido",
  "functions": {
    "producto.codigo": "producto.codigo",
    "sum": "cantidad"
  },
  "groupsBy": ["producto.codigo"],
  "filters": { "pedido.estado": "ENTREGADO" }
}
```

```json
[
  { "col_0": "LAP-001", "col_1": 42 },
  { "col_0": "MON-002", "col_1": 17 }
]
```

- Las columnas de una función no llevan alias: salen como `col_0`, `col_1`, … en el orden de `functions`.
- Una sola entrada en `functions` también funciona desde 1.0.22 (antes había que usar al menos dos).
- Como la clave es el nombre de la función, cada función aparece una sola vez por consulta.

---

## Resultado en DTO (`resolverDto`)

Con `"resolverDto": true`, la lista de entidades pasa por el `toDto(List)` de un bean de Spring cuya clase empiece
por `<Entidad>Mapper` (`ProductoMapper`, `ProductoMapperImpl`). Vale en `findBy`, `findBy/page` (el total no cambia)
y `unicoResultado`.

- El mapper puede ser de MapStruct (`@Mapper(componentModel = "spring")`) o una clase escrita a mano registrada
  como bean (`@Component`). Lo que cuenta es el nombre de la clase y el método público `toDto` cuyo primer
  parámetro es `List`.
- Solo con la entidad completa: con `columns` o `functions` la respuesta ya son mapas y `resolverDto` no se aplica.
- El prefijo se arma con `entity` tal como llega en la petición: escriba `"Producto"`, no `"producto"`, aunque la
  búsqueda acepte las dos formas.
- Si no hay mapper, se devuelven las entidades y se avisa una vez por entidad en el log (WARNING).
- buho-api no trae MapStruct (desde 1.0.22 tampoco como dependencia): si lo usa, declare `org.mapstruct:mapstruct` y
  su procesador de anotaciones en la aplicación.

```java
@Mapper(componentModel = "spring")
public interface ProductoMapper {
    List<ProductoDto> toDto(List<Producto> productos);
}
```

```json
{ "entity": "Producto", "first": 0, "pageSize": 20, "resolverDto": true }
```

Respuesta: `[{ "id": 1, "nombre": "...", "precio": 1200.00 }, ...]` con solo los campos del DTO.

---

## Errores 409 y 403

Todos los endpoints (`/findBy`, `/findBy/page`, `/findBy/count`, `/findBy/exists`, `/findBy/max`, `/save/entiti`,
`/save/entiti/map` y `/eliminar/entiti`) responden ante un `409` o `403` **sin cuerpo** y con el motivo en la cabecera
HTTP `error`, siempre en una sola línea limpia **sin stacktrace ni saltos de línea**:

- **Error de petición o filtro (`FiltroInvalidoException`, 409):** la cabecera `error` incluye el mensaje de la excepción
  (nombra la entidad, el campo y el comparador, nunca los valores enviados).
- **Operación no permitida (`OperacionNoPermitidaException`, 403):** la cabecera `error` indica el motivo de la
  restricción configurada.
- **Error interno o de base de datos (409):** desde 1.0.22 la cabecera `error` responde
  «Error al procesar <ruta> (<Excepción>)» (sin stacktrace) y la traza completa queda registrada únicamente en el log del
  servidor.

| Estado | Causa | Cómo corregirla |
|--------|-------|-----------------|
| 409 | `entity` vacía o que no es una entidad JPA («Entidad no encontrada»). | Use el nombre de la entidad (`"Producto"`), no el de la tabla. |
| 409 | Campo o ruta inexistente en `filters`, `columns`, `orders`, `groupsBy`, `functions`, `cursorField` o dentro de un `OR`/`AND`. | Corrija el nombre del atributo. |
| 409 | Ruta de más de 6 segmentos, o segmento que no es un nombre de atributo. | Acorte la ruta. |
| 409 | Comparador desconocido. | Use uno de la [tabla de comparadores](#comparadores). |
| 409 | Condición sin `values` (salvo `IS_NULL`, `IS_NOT_NULL`, `IS_EMPTY`, `IS_NOT_EMPTY`), con claves que no son de condición, o filtro con valor `null`. | Mande `comparador` y `values`; para nulos, `IS_NULL`. |
| 409 | Valor que no se puede convertir al tipo del campo (`"abc"` en un número, `"si"` en un booleano, fecha imposible o ilegible). | Mande el valor en el tipo del campo (ver [Tipos](#tipos-admitidos-en-values)). |
| 409 | `OR`/`AND` anidados en más de 32 niveles. | Aplane la condición. |
| 409 | Dirección de orden distinta de `ASC`/`DESC`, o función de orden (`campo:func`) que no es `length` ni `trim`. | Corrija `orders`. |
| 409 | Función fuera de `buho.funciones-permitidas`, o argumento de función que no es una ruta. | Use una función permitida o pida que la añadan a la propiedad. |
| 409 | `seek` sin `cursorField` o `cursorDirection`, dirección inválida, o `cursorIdValue` sin `cursorValue`. | Complete los datos del cursor. |
| 409 | `first` o `pageSize` negativos; sin `pageSize` o mayor que `buho.page-size-maximo` (si está fijado). | Mande `pageSize` dentro del tope. |
| 409 | Entidad, o entidad alcanzada por una ruta, fuera de `buho.entidades-permitidas` (lectura). | Quite la ruta o pida que añadan la entidad. |
| 409 | `findBy/max` sin `columns` o con una columna que no es entera. | Ponga una columna entera en `columns`. |
| 409 | Error de la base o tiempo agotado (10 s), también en `count` y `exists` desde 1.0.22. | Revise el log; acote los filtros o añada un índice. |
| 409 | Guardar o eliminar con datos inválidos (ver [Guardar y eliminar](guardar-eliminar.md#errores)). | Corrija `entity` o `data`. |
| 403 | Escritura con `buho.escritura.habilitada=false`, o sobre una entidad fuera de `buho.entidades-permitidas`. | Escriba desde un servicio propio o pida que habiliten la escritura. |
| 400 | Con el filtro de token activo, URI con `..` o `%2e`. | Use la ruta sin `..`. |
| 401 | Con el filtro de token activo, token ausente, inválido o vencido. | Ver [Seguridad con JWT](seguridad-jwt.md). |

Desde Java, el repositorio lanza `FiltroInvalidoException` (409) u `OperacionNoPermitidaException` (403), las dos en
`org.angbyte.repositories`.

---

## Ejemplos JSON

### 1. Igualdad simple

```http
POST /filters/findBy
```

```json
{ "entity": "Producto", "filters": { "estado": "A" } }
```

### 2. Página ordenada

```http
POST /filters/findBy/page
```

```json
{
  "entity": "Producto",
  "filters": { "estado": "A" },
  "orders": { "nombre": "ASC" },
  "first": 0,
  "pageSize": 20
}
```

Cabecera de respuesta: `rootSize: 135`.

### 3. Empieza por (con índice)

```json
{
  "entity": "Producto",
  "filters": {
    "codigo": { "comparador": "STARTS_WITH", "values": ["LAP"], "upper": false, "trim": false }
  }
}
```

### 4. Rango de fechas

```json
{
  "entity": "Pedido",
  "filters": {
    "fecha": { "comparador": "BETWEEN", "values": ["2024-01-01", "2024-12-31"] }
  },
  "orders": { "fecha": "DESC" }
}
```

Con la configuración por omisión, el límite superior incluye todo el 31 de diciembre.

### 5. Varios valores (IN)

```json
{
  "entity": "Pedido",
  "filters": {
    "estado": { "comparador": "IN", "values": ["PENDIENTE", "ENVIADO"], "upper": false, "trim": false }
  }
}
```

### 6. Nulos

```json
{
  "entity": "Pedido",
  "filters": {
    "email": { "comparador": "IS_NOT_NULL", "values": [] }
  }
}
```

### 7. Mayor o igual

```json
{
  "entity": "Producto",
  "filters": {
    "precio": { "comparador": "GTE", "values": [100] }
  }
}
```

### 8. ManyToOne: líneas de un producto

```json
{
  "entity": "LineaPedido",
  "filters": {
    "producto.codigo": { "comparador": "EQ", "values": ["LAP-001"], "upper": false, "trim": false },
    "pedido.estado": "ENTREGADO"
  }
}
```

### 9. OneToMany: productos con alguna línea grande

```json
{
  "entity": "Producto",
  "filters": {
    "lineas.cantidad": { "comparador": "GT", "values": [10] }
  },
  "distinct": true
}
```

### 10. ManyToMany: productos de una categoría

```json
{
  "entity": "Producto",
  "filters": {
    "categorias.nombre": { "comparador": "LIKE", "values": ["informát"] }
  },
  "orders": { "nombre": "ASC" },
  "first": 0,
  "pageSize": 20
}
```

### 11. Ruta encadenada: pedidos que contienen un producto

```json
{
  "entity": "Pedido",
  "columns": ["numero", "cliente", "fecha", "lineas.cantidad"],
  "filters": {
    "lineas.producto.codigo": { "comparador": "EQ", "values": ["LAP-001"], "upper": false, "trim": false }
  },
  "orders": { "fecha": "DESC" }
}
```

### 12. AND sobre el mismo campo

```json
{
  "entity": "Producto",
  "filters": {
    "nombre": {
      "comparador": "AND",
      "values": [
        { "comparador": "LIKE", "values": ["port"] },
        { "comparador": "ENDS_WITH", "values": ["14"] }
      ]
    }
  }
}
```

### 13. AND + OR combinados

```json
{
  "entity": "Pedido",
  "filters": {
    "estado": "ENVIADO",
    "cliente": {
      "comparador": "OR",
      "values": [
        { "comparador": "STARTS_WITH", "values": ["ana"] },
        { "comparador": "STARTS_WITH", "values": ["luis"] }
      ]
    }
  },
  "orders": { "fecha": "DESC" }
}
```

### 14. Conteo y existencia

```http
POST /filters/findBy/count
```

```json
{ "entity": "Pedido", "filters": { "estado": "PENDIENTE" } }
```

Respuesta: `27`. Con el mismo cuerpo, `POST /filters/findBy/exists` responde `true`.

### 15. Un solo resultado

```json
{
  "entity": "Producto",
  "filters": { "codigo": { "comparador": "EQ", "values": ["LAP-001"], "upper": false, "trim": false } },
  "unicoResultado": true
}
```

Respuesta: el objeto, o `null` si no existe.

---

## Builder en Java

Para armar el modelo desde Java (por ejemplo, con el [cliente remoto](cliente-busqueda-remota.md)):

```java
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.BusquedaModel.WhereCondition;

import java.util.List;
```

### Página con filtros

```java
BusquedaModel q = BusquedaModel.builder("Producto")
        .where("estado", "A")
        .whereCondition("codigo", WhereCondition.in(List.of("LAP-001", "MON-002"), false, false))
        .whereCondition("precio", new WhereCondition("GTE", List.of(100)))
        .order("nombre", "ASC")
        .first(0)
        .pageSize(20)
        .build();
```

### Columnas y joins

```java
BusquedaModel q = BusquedaModel.builder("Pedido")
        .columns("numero", "cliente", "lineas.producto.codigo", "lineas.cantidad")
        .whereCondition("fecha", WhereCondition.between("2024-01-01", "2024-12-31"))
        .order("fecha", "DESC")
        .distinct(false)
        .build();
```

### OR sobre el mismo campo

```java
BusquedaModel q = BusquedaModel.builder("Producto")
        .whereCondition("codigo", new WhereCondition("OR", List.of(
                new WhereCondition("STARTS_WITH", List.of("LAP")),
                new WhereCondition("STARTS_WITH", List.of("MON")))))
        .order("nombre", "ASC")
        .build();
```

### Paginación por cursor

Active la paginación por cursor con `seek(true)`.

```java
BusquedaModel q = BusquedaModel.builder("Pedido")
        .where("estado", "ENVIADO")
        .order("id", "ASC")
        .seek(true)
        .cursorField("id")
        .cursorDirection("ASC")
        .cursorValue(ultimoId)
        .cursorIdValue(ultimoId)
        .pageSize(50)
        .build();
```

### Funciones con GROUP BY

Indique los campos de agrupación con `groupsBy(...)`.

```java
BusquedaModel q = BusquedaModel.builder("LineaPedido")
        .functions("producto.codigo", "producto.codigo")
        .functions("sum", "cantidad")
        .where("pedido.estado", "ENTREGADO")
        .groupsBy("producto.codigo")
        .build();
```

Para configurar `distinct`, use `distinct(Boolean)`. El método `pageSize(Boolean)` está obsoleto;
`pageSize(Integer)` sigue configurando el tamaño de página.

### Fábricas de `WhereCondition`

| Fábrica | Comparador |
|---------|------------|
| `eq(v)` | `EQ` |
| `in(lista)` / `in(lista, upper, trim)` | `IN` |
| `between(desde, hasta)` | `BETWEEN` |
| `like(v)` | `LIKE` (`%v%`) |
| `isNull()` / `isNotNull()` | `IS_NULL` / `IS_NOT_NULL` |
| `gte(v)` | `GE` (= `GTE` desde 1.0.20; en 1.0.19 se evalúa como igualdad: use `new WhereCondition("GTE", List.of(v))`) |
| `lte(v)` | `LE` (= `LTE`) |
| `lt(v)` | `LT` |
| `gt(v)` | `GT` |
| `ne(v)` | `NE` |

---

## Fechas: DateTimeSettings

Configuración global del análisis de fechas y del escape de LIKE en `WhereCondition`:

```java
@Configuration
public class FechasBusquedaConfig {

    @PostConstruct
    void configurar() {
        BusquedaModel.WhereCondition.setDateTimeSettings(
                BusquedaModel.WhereCondition.DateTimeSettings.builder()
                        .zoneId(ZoneId.of("UTC"))
                        .addLocalDatePattern("yyyy-MM-dd")
                        .addLocalDatePattern("dd/MM/yyyy")
                        .addLocalDateTimePattern("yyyy-MM-dd'T'HH:mm:ss")
                        .addLocalDateTimePattern("yyyy-MM-dd HH:mm:ss")
                        .addLocalDateTimePattern("dd/MM/yyyy HH:mm:ss")
                        .likeEscape('\\')
                        .endOfDayOnBetweenUpperBound(true)
                        .build());
    }
}
```

Sin esta configuración se usan esos mismos formatos con la zona horaria del sistema (`ZoneId.systemDefault()`).

Con `endOfDayOnBetweenUpperBound(true)` (por omisión), el límite superior de un `BETWEEN` con fecha sin hora
(`"2024-12-31"`) se toma como `2024-12-31 23:59:59.999`.
