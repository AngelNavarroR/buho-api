# Changelog

Cambios de cada versión publicada en Maven Central (`io.github.angelnavarror:buho-api`), de la más nueva a la más
vieja. Las versiones anteriores a 1.0.16 se reconstruyeron comparando las fuentes publicadas de cada versión.

## 1.0.21 (2026-12-02)

### Corregido
- Un filtro que no se puede construir (campo inexistente, valor que no corresponde al tipo del campo, comparador
  nulo) ya no se descarta en silencio devolviendo todas las filas: la búsqueda lanza `FiltroInvalidoException`
  (`org.angbyte.repositories`, `RuntimeException`) y `findBy`, `findBy/page`, `findBy/count` y
  `findBy/exists` responden **409** con el motivo en la cabecera `error`. Se registra una vez en WARNING con la
  entidad, el campo y el valor.
- `OffsetDateTime`, `ZonedDateTime` e `Instant` aceptan los mismos formatos que `LocalDateTime` y `LocalDate`
  (`"2026-12-02 00:00:00"`, `"2026-12-02"`, ...) además de ISO con zona, en la zona de `DateTimeSettings` (por omisión
  la del sistema). Antes solo ISO con zona: el valor quedaba como texto y el filtro se descartaba.
- `OR` con condiciones anidadas por JSON (`{"comparador": ..., "values": [...]}`) y con mapa de campos se descartaba y
  devolvía todas las filas; un `AND` armado con `WhereCondition` desde Java también se descartaba. Ahora se aplican.
  (El `AND` por JSON sobre un campo ya funcionaba.)
- `findBy/count` y `findBy/exists` con una entidad que no existe responden 409 «Entidad no encontrada», como
  `findBy/page`; antes daban 200 con cuerpo vacío o `false`.
- `/findBy/exists` incluye la cabecera `error` en el 409.
- El controlador registra un filtro inválido como aviso sin stacktrace (ya se registró al armarlo); los demás errores siguen en SEVERE.
- `META-INF/persistence.xml` (unidad `buho-test` de las pruebas) pasa a `src/test/resources` y ya no viaja en el jar.

### Cambiado
- `printStackTrace` y `System.err` de `BuhoPersistableImpl` y `JacksonDebugConfig` pasan al logger de la clase.
- `findBy/count` y `findBy/exists` siguen respondiendo `0` / `false` ante otros errores de consulta (tiempo agotado,
  SQL); solo un filtro inválido da 409.

## 1.0.20 (2026-12-02)

### Corregido
- La aplicación que usa la librería ya puede declarar sus propios `JpaRepository`: se quita
  `@EnableJpaRepositories(basePackages = "org.angbyte.repositories")` de `BuhoAutoConfiguration`, que desactivaba
  la autoconfiguración de repositorios de Spring Boot (el arranque fallaba con «required a bean of type ... that
  could not be found»). `BuhoPersistable` se sigue registrando como `@Bean`.
- El conteo de `findBy/page` solo consulta `pg_stat_user_tables` cuando el dialecto es PostgreSQL (se detecta una
  vez); en H2 u otras bases hace el `COUNT` directo y ya no deja `ERROR ... Table "PG_STAT_USER_TABLES" not found`
  en el log.
- Comparadores `GE` y `LE` (y `WhereCondition.gte()`): se tomaban como igualdad; ahora equivalen a `GTE`/`>=` y
  `LTE`/`<=`.
- Validación `<` de `GuardarModel`: fallaba con valores menores o iguales a 0, igual que `>`; ahora falla con valores
  mayores o iguales a 0 (exige menor que 0).
- `resolverDto` en `findAllDynamic` busca los `@Mapper` entre los beans de Spring, como `findAllDinamic`, en lugar de
  escanear un paquete fijo.

### Cambiado
- Sin `System.out`: las trazas van al logger de cada clase (debug/FINE) y los errores de conversión como aviso
  (WARNING).
- Javadoc, comentarios y tests con nombres de ejemplo neutros; se retira `src/site/asciidoc/manual-usuario.adoc`, que
  el build no usaba.
- `pom.xml`: `url` y `scm` apuntan a `https://github.com/AngelNavarroR/buho-api`.

## 1.0.19 (2026-12-02)

### Añadido
- `org.angbyte.cliente.ClienteBusquedaRemota<T>`: cliente genérico de los endpoints de búsqueda de otro servicio que
  use buho-api (`findBy/page`, `findBy/count`, `findBy/exists`), armado con builder: búsqueda por campo clave de uno o
  varios valores en lotes configurables, caché opcional con vigencia de halladas y de ausentes, búsqueda libre
  paginada con total (header `rootSize`), headers por callback (p. ej. autorización), timeouts, ruta de búsquedas
  configurable (`filters` por omisión) y excepción configurable cuando el servicio no responde (503 por omisión).
- README: sección «Cliente de búsqueda remota» con tabla de opciones y ejemplo.

## 1.0.18 (2026-12-02)

### Cambiado
- Filtro de token (`org.angbyte.seguridad`) configurable con valores por omisión iguales a 1.0.17:
  `buho.seguridad.jwt.algoritmos` (HS256, HS384, HS512; por omisión HS512), `jwt.claim-usuario` (`sub`),
  `jwt.codificacion-clave` (`BASE64` o `TEXTO`), `encabezado-token` (`Authorization`), `prefijo-token` (`Bearer `),
  `encabezado-usuario` (`user`; vacío = no se toca ningún encabezado), `campo-mensaje` (`mensaje`) y
  `mensaje-no-autorizado`.
- `TokenUsuarioFilter(SeguridadTokenProperties, VerificadorAcceso)` nuevo; el constructor de 1.0.17 se mantiene.
- `TokenJwt(secreto, codificacion, algoritmos, claimUsuario)` nuevo; `UsuarioActual.de(request, encabezado)` nuevo.
- Javadoc y README sin suponer un emisor de tokens concreto; README con secciones «Versiones» y «Publicación» y
  CHANGELOG completo desde la primera versión publicada.

### Retirado
- `org.angbyte.personas.ClientePersonas` (agregado en 1.0.17): se retira el cliente de personas; volverá como pieza
  genérica. Quien lo use debe mantener su propio cliente.

## 1.0.17 (2026-12-02)

### Añadido
- `org.angbyte.seguridad`: filtro de token JWT HS512 (`TokenUsuarioFilter`), `UsuarioActual` y `VerificadorAcceso`
  opcional. Se activa con `buho.seguridad.exigir-token=true` (apagado por omisión).
- `org.angbyte.personas.ClientePersonas<T>`: cliente remoto de `busquedas/findBy/page` con caché (retirado en 1.0.18).
- README: tabla de propiedades `buho.*` y arquitectura de paquetes.

## 1.0.16 (2026-11-25)

### Corregido
- `BuhoPersistableImpl.findAllDinamic` seguro con peticiones simultáneas: los mapas internos de joins y de tipos de
  entidad por petición pasan a `ConcurrentHashMap` (ya no salta `ConcurrentModificationException`).
- El id de cada petición sale de un contador atómico en vez de `Math.random()`; dos peticiones ya no comparten joins.
- Cada 1024 peticiones se limpian las entradas que quedaron sin borrar (p. ej. tras una excepción).

## 1.0.15 (2026-09-17)

### Añadido
- Aviso de índice faltante: una búsqueda paginada más lenta que `buho.aviso-indice-millis` (1500 ms; 0 lo apaga)
  revisa `pg_indexes` y deja en el log el índice sugerido (columnas por igualdad más las de orden).
- `org.angbyte.utils.AvisoIndice` con `sugerencias()` y `limpiar()`; propiedad `BuhoProperties.avisoIndiceMillis`.
- Si el filtro lento usa `upper`/`trim`, el aviso dice que la columna envuelta no puede usar índice.

### Cambiado
- `findAllDynamic` ya no devuelve `Optional.empty()` cuando la consulta falla: lanza la excepción.

## 1.0.14

No publicada.

## 1.0.13 (2026-09-17)

### Corregido
- Una búsqueda sin resultados devuelve `[]` en `/findBy` y `/findBy/page` (con `rootSize` 0), no un cuerpo vacío;
  con `unicoResultado=true` sigue devolviendo `null`.
- `BuhoService.findBy` y `findAllDinamic` ya no ocultan los errores: el controlador responde 409 con el detalle en la
  cabecera `error`.

### Cambiado
- `BuhoPersistableImpl.changeToken` pasa de `private` a `protected`.

## 1.0.12 (2026-06-23)

### Añadido
- COUNT de la búsqueda paginada en caché por entidad y filtros, sin triggers: se invalida cuando cambia el contador de
  DML de `pg_stat_user_tables`. Sin ese contador (otro motor o sin permisos) cuenta siempre. Tope de 5000 entradas.

## 1.0.11 (2026-06-23)

### Añadido
- Conteo diferido: si la página llega incompleta, el total es `first + filas` sin lanzar el COUNT.

### Cambiado
- Con `resolverDto=true`, el mapper `<Entidad>Mapper` (método `toDto(List)`) se busca entre los beans `@Mapper` del
  contexto de Spring (antes, escaneo de un paquete fijo y reflexión).

### Corregido
- `WhereCondition.upper` se respeta en LIKE, STARTS_WITH, ENDS_WITH, CONTAINS y sus negaciones (antes la columna
  siempre iba en `upper()`); `upper` y `trim` se aplican por separado.

## 1.0.10 (2026-02-27)

### Añadido
- Alias con guion bajo para los comparadores: `NOT_EQUAL`, `NOT_IN`, `NOT_LIKE`, `NOT_CONTAINS`, `STARTS_WITH`,
  `ENDS_WITH`, `IS_NULL`, `IS_NOT_NULL`, `IS_EMPTY`, `IS_NOT_EMPTY`.

## 1.0.9 (2026-02-27)

### Añadido
- `BusquedaModel.columns` (y `Builder.columns(...)`): columnas del SELECT, también por joins (`a.b.campo`).
- `BuhoPersistable.count(BusquedaModel)` y `BuhoService.count(...)`; `/findBy/count` devuelve `Long`.
- Fábricas en `WhereCondition`: `in(vals, upper, trim)`, `gte`, `isNull`, `isNotNull`, `like`.
- `JacksonConfig` (sin nulos, tolerante a propiedades desconocidas) y `JacksonDebugConfig`.

### Corregido
- Búsquedas por rutas a entidades relacionadas (`a.b.c`): joins intermedios por segmento y reusados; sin join sobre
  claves embebidas ni tipos básicos; caché de tipos por entidad.
- Tuplas sin alias salen como `col_N` en orden; `WhereCondition.getValuesCast` devuelve lista vacía en vez de `null`.

## 1.0.8 (2025-11-05)

### Añadido
- Paginación por cursor (seek) en `BusquedaModel`: `seek`, `cursorField`, `cursorDirection`, `cursorValue`,
  `cursorIdValue`, con orden por id para desempatar.
- `WhereCondition`: enum `ComparatorOp`, `validate()`, fábricas `eq`, `in`, `between`, `DateTimeSettings`
  configurable, más tipos en `getValuesCast` (`LocalDate`, `LocalDateTime`, `OffsetDateTime`, `Instant`, enums) y
  escape de `%` y `_` en LIKE.
- `find(BusquedaModel)`, `saveAll(Collection)` (flush cada 50) y `deleteAll(Collection)`.
- `buho.cache-ttl` / `buho.cache-cleanup-interval` (o `*-millis`): 20 h y limpieza cada 10 min por omisión.
- Valores de rendimiento de Hibernate por omisión (batch de 50, orden de inserts/updates, padding de IN) si la
  aplicación no los define; consultas con fetch size 500 y timeout de 10 s.

### Cambiado
- `BuhoPersistable`: el método interno `save(Object)` pasa a `saveUpdate(Object)`.

## 1.0.7 (2025-09-12)

### Añadido
- Log de las peticiones REST con `buho.debug=true`; `BuhoCache.size()`.

### Cambiado
- Tipos de entidad en caché por petición; se recarga solo la entidad pedida.
- `findAllDinamic` usa la misma consulta que `findAllDynamic`; la conversión a DTO pasa a `findAllDynamic`.
- `toString()` de `GuardarModel` corta `data` a 500 caracteres; se quita `@ComponentScan` de la autoconfiguración.

## 1.0.6 (2025-08-19)

### Añadido
- Primera versión publicada en Maven Central: autoconfiguración Spring Boot (`buho.path`, por omisión `/filters`;
  `buho.debug`).
- Endpoints POST `/findBy`, `/findBy/page` (total en `rootSize`), `/findBy/count`, `/findBy/max`, `/findBy/exists`,
  `/save/entiti`, `/save/entiti/map` y `/eliminar/entiti`.
- `BusquedaModel` (filtros, orden, funciones, agrupación, paginación, `distinct`, `unicoResultado`, `resolverDto`,
  exclusiones) y `WhereCondition` con comparadores EQ, NE, GT/GTE, LT/LTE, LIKE, CONTAINS, STARTSWITH, ENDSWITH, IN,
  BETWEEN, ISNULL, ISEMPTY y sus negaciones; filtros por rutas con joins.
- `GuardarModel` para guardar o eliminar por nombre de entidad; `EjecucionFuncion` para funciones de base de datos;
  `BuhoCache` en memoria con vencimiento.

## 1.0.0 – 1.0.5

No publicadas en Maven Central; sin detalle disponible.
