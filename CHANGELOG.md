# Changelog

Cambios de cada versión publicada en Maven Central (`io.github.angelnavarror:buho-api`), de la más nueva a la más
vieja. Las versiones anteriores a 1.0.16 se reconstruyeron comparando las fuentes publicadas de cada versión.

## Sin publicar

Los filtros inválidos se registran en FINE desde el repositorio para evitar avisos duplicados. La API mantiene un único WARNING con la ruta y el motivo del error.

## 1.0.25 (2026-12-22)

- La cabecera `error` nunca sale vacía: si la excepción no trae mensaje, dice «Error al procesar <ruta> (<Excepción>)».
  También se quitan los tabuladores. En `/findBy`, `<ruta>` es `/findBy`, como en los demás endpoints, y no la URI completa.
- Pruebas `MockMvc` de los errores 409 y 403 de todos los endpoints.

## 1.0.24 (2026-12-22)

- `buho.seguridad.rutas-sensibles`: patrones Ant de rutas que llevan datos sensibles (p. ej. una clave). En sus avisos,
  el filtro de token escribe el patrón en el log y no la URI.
- El builder de `BusquedaModel` admite `seek(Boolean)` y `groupsBy(String...)`. `pageSize(Boolean)` queda
  obsoleto; use `distinct(Boolean)` para configurar `distinct`.
- Fábricas `WhereCondition.lte`, `lt`, `gt` y `ne` para crear condiciones de comparación desde Java.
- Piso de compatibilidad subido a Spring Boot 3.3 (se compila contra 3.3.13). Con 3.2, una prueba de autoconfiguración
  fallaba a ratos en el CI por un error de CGLIB de Spring 6.1 al crear proxies.

## 1.0.23 (2026-12-04)

- `LIKE` / `CONTAINS` mandan el carácter de escape a la consulta (`like(path, patron, escape)`). Antes Hibernate 6
  agregaba `ESCAPE ''` en PostgreSQL y un valor con `_` o `%` (p. ej. `codigo_barras`) no encontraba nada.
- `DateTimeSettings.getLikeEscape()`.

## 1.0.22 (2026-12-04)

> **Nota de seguridad.** La versión 1.0.21 y las anteriores tienen dos fallos que se pueden explotar desde el JSON de
> una búsqueda:
>
> - **Inyección por `functions`:** la clave de cada entrada (el nombre de la función) llegaba cruda a la función SQL,
>   así que una petición podía meter SQL propio en la consulta.
> - **Carga de clases por `ignoreClassGson`:** el campo se leía del JSON y Jackson cargaba la clase indicada, fuera
>   cual fuera.
>
> Desde 1.0.22 las funciones se validan contra `buho.funciones-permitidas` y sus argumentos deben ser rutas de la
> entidad; `ignoreClassGson` solo se puede fijar desde Java. **Se recomienda actualizar** toda aplicación que exponga
> los endpoints, aunque estén detrás de un token.

### Seguridad
- `functions`: el nombre de la función debe ser un identificador simple y estar en `buho.funciones-permitidas` (sin
  distinguir mayúsculas); cada argumento debe ser una ruta existente (`date_trunc` y `extract` admiten además la
  unidad como primer argumento). Si clave y valor son iguales, sigue siendo una columna. Lo demás responde 409 sin
  llegar a la base.
- `ignoreClassGson` ya no se lee ni se escribe en JSON. Desde JSON se usa `ignoreClassGsonw`, que recibe nombres de
  entidad y los resuelve con el metamodelo JPA.
- Topes: rutas de hasta 6 segmentos (`a.b.c.d.e.f`) y condiciones `OR`/`AND` anidadas hasta 32 niveles (también en
  el JSON escrito como texto); pasarse responde 409. El `COUNT` de `findBy/page`, `count` y `exists` lleva el mismo
  tiempo máximo de 10 s que la búsqueda.
- La cabecera `error` y el log ya no llevan los valores de los filtros: solo entidad, campo y comparador, o el tipo de
  error. Un error que no es de filtro responde «Error al procesar <ruta> (<Excepción>)» en lugar del mensaje interno.
- Gson: un proxy de Hibernate sin cargar sale solo con su id, sin cargarlo, y un ciclo entre entidades se corta en el
  id en lugar de desbordar la pila.
- La caché del total de `findBy/page` usa una clave SHA-256 que incluye `upper`, `trim` y el comparador, y no guarda
  búsquedas con rutas con punto (el contador de la tabla raíz no ve los cambios de las otras tablas).
- `AvisoIndice`: la clave y el log no llevan valores del cliente (el índice parcial sale con `?`; el SQL completo
  sigue en `AvisoIndice.sugerencias()`), y sus mapas no pasan de 10 000 entradas.
- Los mapas internos por petición (`joinMappings`, `entityTypes`) se limpian también cuando la búsqueda falla.

### Añadido
Propiedades nuevas, todas opcionales. Con los valores por omisión la librería se comporta como antes, salvo lo que
se lista en «Cambios que pueden romper clientes». Detalle en
[Configuración](https://angelnavarror.github.io/buho-api/configuracion.html).

| Propiedad | Por omisión | Qué hace |
|-----------|-------------|----------|
| `buho.funciones-permitidas` | `count, sum, avg, min, max, upper, lower, trim, length, coalesce, concat, abs, round, date_trunc, extract` | Funciones SQL aceptadas en `functions`. |
| `buho.page-size-maximo` | `0` (sin tope) | Con un valor mayor que 0, `findBy` y `findBy/page` exigen `pageSize` y no aceptan uno mayor. |
| `buho.entidades-permitidas` | vacía (todas) | Entidades que se pueden leer o escribir, también como destino de un JOIN. |
| `buho.escritura.habilitada` | `true` | `false` hace que `/save/entiti`, `/save/entiti/map` y `/eliminar/entiti` respondan 403 sin tocar la base. |
| `buho.hibernate.ajustes` | `true` | `false` apaga los valores de Hibernate que la librería añade cuando la aplicación no los fija. |
| `buho.seguridad.url-patterns` | `/*` | Patrones del contenedor servlet donde se registra el filtro de token. |
| `buho.seguridad.jwt.emisor` | vacío (no se exige) | Si tiene valor, el token debe traer ese `iss`. |
| `buho.seguridad.jwt.audiencia` | vacío (no se exige) | Si tiene valor, el `aud` del token (texto o lista) debe incluirlo. |

- `OperacionNoPermitidaException` (`org.angbyte.repositories`): escritura deshabilitada o sobre una entidad no
  permitida; la capa REST la responde con 403.

### Cambios que pueden romper clientes (200 → 409 / 403)
Peticiones que antes respondían 200 (a veces con datos equivocados) y ahora responden 409 con el motivo en la cabecera
`error`, o 403. Con ejemplos en
[Migración](https://angelnavarror.github.io/buho-api/migracion.html#de-1021-a-1022).

| Petición | Antes | Ahora | Cómo corregirla |
|----------|-------|-------|-----------------|
| Comparador desconocido (`"XX"`, `"EQQ"`) | igualdad | 409 | Use un comparador de la tabla de la documentación. |
| Filtro con valor `null`, condición sin `values` (salvo `IS_NULL`, `IS_NOT_NULL`, `IS_EMPTY`, `IS_NOT_EMPTY`) o con claves que no son de condición (`"comparator"`, `"valores"`) | 200 | 409 | Mande `comparador` y `values` con al menos un valor; para nulos, `IS_NULL`. |
| Ruta inexistente en `columns`, `orders`, `groupsBy`, `functions` o dentro de un `OR` | 200 | 409 | Corrija el nombre del atributo. |
| Dirección de orden distinta de `ASC`/`DESC` | 200 | 409 | Mande `ASC` o `DESC` (se aceptan minúsculas y espacios). |
| Valor que no corresponde al tipo: `"si"` en un booleano, fecha imposible (`2024-02-30`), número corto en una fecha (`"123"`) | `false`, fecha ajustada o 1970 | 409 | Mande `true`/`false`, una fecha válida o epoch en milisegundos (10 dígitos o más). |
| `functions` con una función fuera de `buho.funciones-permitidas` o con un argumento que no es ruta | se ejecutaba | 409 | Use una función permitida o añádala a la propiedad. |
| `seek` sin `cursorDirection`, con una dirección inválida o con `cursorIdValue` sin `cursorValue` | 200 | 409 | Mande `cursorField` y `cursorDirection`, y desde la segunda página `cursorValue` y `cursorIdValue`. |
| `findBy/count` o `findBy/exists` con un error que no es de filtro | `0` / `false` | 409 | Revise la cabecera `error` y el log. |
| `findBy/max` sin `columns` o con una columna no entera | siempre `0` | 409 | Ponga en `columns` una columna entera (el máximo ya se calcula). |
| `findBy` o `findBy/page` sin `pageSize`, o con uno mayor que `buho.page-size-maximo` (solo si la propiedad es mayor que 0) | todas las filas | 409 | Mande `pageSize` dentro del tope. |
| Lectura de una entidad, o JOIN a una entidad, fuera de `buho.entidades-permitidas` | 200 | 409 | Añádala a la propiedad o quite la ruta. |
| Escritura con `buho.escritura.habilitada=false`, o sobre una entidad fuera de `buho.entidades-permitidas` | 200 | 403 | Escriba desde un servicio propio o habilite la escritura. |
| `/save/entiti` con entidad inexistente, datos ilegibles o lista vacía | 200 con `estado: false` | 409 | Corrija `entity` o `data`. |
| `validaciones` sobre un campo inexistente, con una acción desconocida o con `>`/`<` sobre un campo no numérico | 200 | 409 | Use `ISNOTNULL`, `>` o `<` sobre campos que existan (admite rutas `a.b`). |
| `/eliminar/entiti` con lista vacía, un elemento sin id o un id que no existe | 200 (`estado: true` aunque no borrara nada) | 409, y no se borra nada | Mande solo ids existentes. |
| `/save/entiti/map` con una clave inexistente o `@JsonIgnore`, o con un id que no existe | 200 | 409 | Mande solo atributos editables de una fila existente. |

### Corregido
- `resolverDto: true` nunca aplicaba el mapper: se buscaba con `getBeansWithAnnotation(org.mapstruct.Mapper.class)`
  y `@Mapper` no se conserva en ejecución, así que se devolvían las entidades sin avisar. Ahora se busca un bean cuya
  clase tenga un nombre que empiece por `<Entidad>Mapper`, sin distinguir mayúsculas (por ejemplo `ProductoMapperImpl`), y un método público
  `toDto(List)`, sin crear beans, y se guarda por entidad. Vale MapStruct o un mapper a mano registrado como bean.
  Solo se aplica cuando la respuesta son entidades (sin `columns` ni `functions`). Quien mandaba `resolverDto`
  recibirá DTO.
- Sin mapper para la entidad, se devuelven las entidades y se avisa una vez por entidad en WARNING. La búsqueda
  del mapper se guarda en `BuhoCache`, compartida por todos los repositorios, así que también vale para quien crea
  un repositorio por operación.
- El mapper se aplica una sola vez por búsqueda (`findAllDynamic` lo volvía a aplicar sobre la lista ya convertida).
- `/save/entiti/map` ignoraba `dataMap` y guardaba `data` como `/save/entiti`. Ahora usa `dataMap`: sin id crea la
  entidad; con id carga la existente y cambia solo las claves enviadas, sin poner en null lo demás. Una relación se
  fija por su id.
- `/save/entiti` conserva las autorreferencias (una entidad que apunta a otra de su misma clase).
- `/save/entiti` y `/eliminar/entiti` revisan toda la lista antes de escribir y revierten la transacción si algo
  falla: ya no queda una parte guardada o borrada.
- `validaciones` admite rutas (`cliente.nombre`) y busca el campo también en las clases padre.
- Los JOIN son `LEFT`: ordenar, seleccionar o filtrar con `IS_NULL` por una relación nula ya no quita filas.
- `NE` con varios valores es `NOT IN`; `LIKE`, `CONTAINS`, `STARTS_WITH` y `ENDS_WITH` con varios valores son un `OR`;
  `NOT_LIKE` y `NOT_CONTAINS` con varios valores exigen que no contenga ninguno.
- Una lista como valor directo (`"estado": ["A", "B"]`) es un `IN` exacto, sin `upper` ni `trim`.
- `functions` con una sola entrada devuelve esa columna (antes fallaba al instanciar la entidad).
- Con `distinct` y `columns` o `functions` ya no se añade el id al `ORDER BY` (la base lo rechazaba).
- `rootSize` es el total real también cuando `first` pasa del final o `pageSize` es 0.
- Sin resultados, la respuesta es `[]` también con `columns` y `functions`.
- `findBy/max` devuelve el máximo de la primera columna de `columns` (entera) con los filtros; `0` si no hay filas.
- Fechas: los formatos son estrictos (no aceptan el 30 de febrero) y un número solo se lee como epoch con 10 dígitos o
  más.
- `ClienteBusquedaRemota.porClaves`: si una página de un lote llega llena, pide la siguiente (hasta 10). Si aun así
  queda llena, avisa en el log y no guarda como ausentes las claves no halladas.

### Empaque y autoconfiguración
- La librería ya no fija versiones de Spring ni trae Logback, Guava, MapStruct, Tomcat ni SnakeYAML: los aporta la
  aplicación (Spring Boot 3.2 o superior; probada también con 3.5). `spring-webmvc` y `jakarta.servlet-api` pasan a
  `provided`; `hibernate-validator` es opcional.
- Se retiran `application.yml`, `images/logo.png`, `META-INF/spring.factories`, `JacksonConfig`,
  `JacksonDebugConfig`, `AutoConfigurationDiagnostic` y `AutoConfigurationLoggerInit`. La librería ya no registra
  configuración de Jackson propia que pise la de la aplicación.
- `BuhoProperties` deja de ser `@Validated`: una aplicación sin proveedor de Bean Validation ya arranca. Un
  `buho.path` sin `/` inicial se corrige solo.
- La autoconfiguración se activa solo con un `EntityManagerFactory` (sin JPA no rompe el arranque) y después de la de
  Hibernate. `BuhoApi`, `BuhoService`, `BuhoPersistable` y `BuhoCache` se reemplazan declarando un bean propio.
- Al arrancar se avisa en WARN si la aplicación declara `buho.escritura.habilitada=true` con
  `buho.seguridad.exigir-token=false` (escritura expuesta sin token).

### Filtro de token
- Se registra en `buho.seguridad.url-patterns` (por omisión `/*`); un bean propio llamado `tokenUsuarioFilter` lo
  reemplaza.
- Valida `nbf` si viene en el token, y `iss` y `aud` si se configuran `buho.seguridad.jwt.emisor` y
  `buho.seguridad.jwt.audiencia`. El motivo de cada rechazo va al log en FINE, sin el token.
- Avisa en WARN si la clave es más corta de lo que pide el algoritmo (32, 48 o 64 bytes para HS256, HS384 y HS512) o
  si la decodificación BASE64 descartó caracteres.
- Una URI con `..` o `%2e` (sin distinguir mayúsculas, también después de `;`) responde 400 «Ruta no válida»;
  `;jsessionid=...` pasa normal.
- Las rutas públicas se comparan con `servletPath` + `pathInfo` (ya decodificados, sin barras dobles ni `.`), no con
  la URI cruda.

### Cambiado
- El código ya no usa `org.mapstruct` y la dependencia sale del pom: la aplicación que use MapStruct la declara.
- `TypeToken` de Gson en lugar del de Guava.
- Gson serializa `java.time` (`LocalDate`, `LocalDateTime`, ...) con un adaptador propio.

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
