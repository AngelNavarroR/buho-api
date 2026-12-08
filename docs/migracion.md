---
title: Migración entre versiones
---

# Migración entre versiones

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Seguridad JWT](seguridad-jwt.md) · [Cliente remoto](cliente-busqueda-remota.md) · [Configuración](configuracion.md) ·
[Caché e índices](cache-e-indices.md) · [Preguntas frecuentes](preguntas-frecuentes.md)

Solo los cambios que pueden obligar a tocar código o configuración al subir de versión. La lista completa está en el
[CHANGELOG](https://github.com/AngelNavarroR/buho-api/blob/main/CHANGELOG.md).

## Resumen

| Desde → hasta | ¿Hay que tocar algo? |
|---------------|----------------------|
| 1.0.21 → 1.0.22 | **Sí.** Dependencias que aporta la aplicación, peticiones inválidas que pasan de 200 a 409/403, JOIN `LEFT` y `resolverDto` que ahora funciona. Ver [De 1.0.21 a 1.0.22](#de-1021-a-1022). |
| 1.0.20 → 1.0.21 | Revisar: un filtro inválido (campo inexistente, valor de otro tipo) ahora da 409 con la cabecera `error` en vez de devolver todas las filas, también en `count` y `exists`. OR/AND anidados por JSON ahora filtran. |
| 1.0.19 → 1.0.20 | Revisar: `GE`/`LE` (y `gte()`) dejan de comportarse como igualdad; la validación `<` ahora exige menor que 0; los repositorios JPA propios de la aplicación vuelven a registrarse. |
| 1.0.18 → 1.0.19 | No. Solo se añade `ClienteBusquedaRemota`. |
| 1.0.17 → 1.0.18 | Sí, si usaba `org.angbyte.personas.ClientePersonas` (retirado). |
| 1.0.16 → 1.0.17 | No. El filtro JWT viene apagado. |
| 1.0.15 → 1.0.16 | No. |
| 1.0.13 → 1.0.15 | Revisar manejo de errores de `findAllDynamic`. |
| 1.0.12 → 1.0.13 | Revisar clientes que esperaban cuerpo vacío o errores ocultos. |
| 1.0.10 → 1.0.12 | Revisar búsquedas que dependían de `upper` siempre activo y de `resolverDto`. |
| 1.0.8 → 1.0.10 | Revisar quien implementa `BuhoPersistable`. |
| 1.0.6 → 1.0.8 | Revisar quien llama a `BuhoPersistable.save(Object)`. |

## De 1.0.21 a 1.0.22

La 1.0.22 cierra dos fallos de seguridad (inyección por `functions` y carga de clases por `ignoreClassGson`; ver el
[CHANGELOG](https://github.com/AngelNavarroR/buho-api/blob/main/CHANGELOG.md)) y valida las peticiones con más
rigor. Revise estos puntos, en este orden.

### 1. Dependencias de la aplicación

La librería ya no fija versiones de Spring ni trae Logback, Guava, MapStruct, Tomcat ni SnakeYAML.

- Use Spring Boot 3.3 o superior, con `spring-boot-starter-web` y `spring-boot-starter-data-jpa`.
- Si la aplicación usaba Guava o MapStruct sin declararlos (le llegaban por buho-api), declárelos en su pom.
- Si usa `resolverDto` con MapStruct, declare `org.mapstruct:mapstruct` y su procesador de anotaciones.
- La librería ya no trae `application.yml` ni `JacksonConfig`. Si la aplicación escaneaba el paquete `org.angbyte`
  (`@ComponentScan`), recibía de ahí un Jackson que omitía los `null` y no fallaba con beans vacíos. Para conservarlo:
  `spring.jackson.default-property-inclusion=non_null` y `spring.jackson.serialization.fail-on-empty-beans=false`.
- Una aplicación sin proveedor de Bean Validation (`hibernate-validator`) ya arranca: la librería no lo exige.

### 2. Peticiones que pasan de 200 a 409 o 403

Antes respondían 200, a veces con datos equivocados. Ahora responden 409 con el motivo en la cabecera `error`, o
403. Busque en el log de la aplicación los WARNING «Filtro invalido en ...» tras actualizar.

| Petición | Antes | Ahora | Corrección |
|----------|-------|-------|------------|
| `{"estado": {"comparador": "XX", "values": ["A"]}}` | igualdad | 409 | Use un comparador válido (`EQ`, `IN`, ...). |
| `{"estado": {"comparador": "EQ"}}` (sin `values`) | 200 | 409 | Añada `values`; para nulos, `IS_NULL`. |
| `{"estado": {"comparator": "EQ", "valores": ["A"]}}` | 200 | 409 | Las claves son `comparador` y `values`. |
| `{"estado": null}` | 200 | 409 | `{"estado": {"comparador": "IS_NULL"}}`. |
| `"columns": ["noExiste"]`, `"orders": {"noExiste": "ASC"}`, `"groupsBy": ["noExiste"]` | 200 | 409 | Corrija el atributo. |
| `"orders": {"nombre": "ASCX"}` | 200 | 409 | `ASC` o `DESC`. |
| `{"activo": "si"}` en un booleano | `false` | 409 | `true` / `false`. |
| `{"fecha": "2024-02-30"}` o `{"fecha": "123"}` | fecha ajustada o 1970 | 409 | Fecha válida, o epoch en milisegundos. |
| `"functions": {"pg_sleep": "id"}` o con un argumento que no es ruta | se ejecutaba | 409 | Función de `buho.funciones-permitidas`; argumentos, rutas. |
| `seek: true` sin `cursorDirection`, o `cursorIdValue` sin `cursorValue` | 200 | 409 | Complete el cursor. |
| `findBy/count` o `findBy/exists` con un error de base o tiempo agotado | `0` / `false` | 409 | Trate el 409 como error, no como «sin datos». |
| `findBy/max` sin `columns` | `0` | 409 | `"columns": ["stock"]` (columna entera). |
| `/save/entiti` con `entity` inexistente | 200, `estado: false` | 409 | Corrija `entity`. |
| `validaciones` con una acción desconocida, un campo inexistente o `>` sobre texto | 200 | 409 | Acciones `ISNOTNULL`, `>`, `<` sobre campos que existan. |
| `/eliminar/entiti` con un id que no existe | 200, `estado: true` | 409, no borra nada | Mande ids existentes. |
| `/save/entiti/map` con una clave inexistente o `@JsonIgnore` | 200 | 409 | Solo atributos editables. |

Las propiedades nuevas (`buho.page-size-maximo`, `buho.entidades-permitidas`, `buho.escritura.habilitada`) no
cambian nada mientras no se configuren. Al activarlas, aparecen más 409 y 403: ver
[Errores 409 y 403](busqueda-filtros-paginacion.md#errores-409-y-403).

### 3. Respuestas que cambian sin error

- `resolverDto: true` ahora funciona: quien lo mandaba recibirá DTO en vez de entidades (ver el apartado siguiente).
- Los JOIN son `LEFT`: ordenar o seleccionar por una relación que puede ser nula devuelve también las filas sin
  relación. Una búsqueda así puede traer más filas que antes.
- Una lista como valor (`"estado": ["A", "B"]`) es un `IN` exacto: ya no aplica `upper` ni `trim`. Mande los valores
  con las mayúsculas de la base.
- `NE` con varios valores es `NOT IN`; `LIKE`, `STARTS_WITH` y `ENDS_WITH` con varios valores son un `OR`.
- `/save/entiti/map` usa `dataMap`: con id, cambia solo las claves enviadas. Antes ignoraba `dataMap`.
- Gson: un proxy de Hibernate sin cargar sale como `{"id": ...}` y un ciclo entre entidades se corta en el id.
- La cabecera `error` ya no lleva los valores del filtro, y un error que no es de filtro dice solo el tipo de
  excepción. Un cliente que leía el mensaje interno debe mirar el log.
- `ignoreClassGson` ya no se lee del JSON. Desde JSON use `ignoreClassGsonw` con nombres de entidad.

### 4. Filtro de token

Nada cambia si no se configuran las propiedades nuevas, salvo:

- un token con `nbf` en el futuro se rechaza (401);
- una URI con `..` o `%2e` responde 400;
- las rutas públicas se comparan con la ruta decodificada (`servletPath` + `pathInfo`): revise patrones que
  dependían de la URI cruda (por ejemplo con `;` o `%2F`).

Ver [Seguridad con JWT](seguridad-jwt.md).

### 5. `resolverDto` funciona

Hasta 1.0.21, `resolverDto: true` buscaba los mappers por la anotación `@Mapper` de MapStruct, que no llega al
programa en ejecución: nunca encontraba ninguno y devolvía las entidades sin avisar. Desde 1.0.22 se busca un bean
cuya clase tenga un nombre que empiece por `<Entidad>Mapper`, así que **quien mandaba `resolverDto: true` recibirá DTO
en vez de entidades**. Si un cliente dependía de los campos de la entidad, quite `resolverDto` de su búsqueda o ajuste
el DTO. Sin mapper, se devuelven las entidades y se avisa una vez en el log. Ver
[Resultado en DTO](busqueda-filtros-paginacion.md#resultado-en-dto-resolverdto).

## 1.0.21: un filtro inválido da 409

Hasta 1.0.20, un filtro que no se podía construir (campo que no existe, `"abc"` en un campo numérico, una fecha con
un formato no admitido) se descartaba y la búsqueda devolvía **todas las filas** con 200. Ahora `findBy`,
`findBy/page`, `findBy/count` y `findBy/exists` responden **409** con el motivo en la cabecera `error`, por ejemplo
`Filtro invalido en Pedido.total (GE [abc]): Error coercing value`. Quien llame al repositorio desde Java recibe
`FiltroInvalidoException`.

Qué revisar: clientes que mandaban filtros con campos o valores incorrectos y no lo notaban (antes recibían todo).
Los `OR`/`AND` anidados enviados por JSON también se descartaban; ahora filtran, así que pueden devolver menos filas
que antes.

## 1.0.18: se retira el cliente de personas

`org.angbyte.personas.ClientePersonas<T>` (añadido en 1.0.17) ya no existe. Reemplácelo por
[`ClienteBusquedaRemota<T>`](cliente-busqueda-remota.md) (1.0.19), que cubre el mismo caso para cualquier entidad:

```java
ClienteBusquedaRemota<MiFila> cliente = ClienteBusquedaRemota
        .para(MiFila.class, "MiEntidad", "campoClave", MiFila::getCampoClave)
        .url(urlDelServicio)
        .build();
```

En 1.0.18 el filtro de token pasó a ser configurable, con valores por omisión **iguales** a los de 1.0.17: no hay
que cambiar nada si no se quiere. El constructor `TokenUsuarioFilter(String, List, VerificadorAcceso)` se mantiene.

## 1.0.15: los errores de consulta ya no se ocultan

`BuhoPersistableImpl.findAllDynamic` devolvía `Optional.empty()` cuando la consulta fallaba; ahora lanza la
excepción. Si llamaba a ese método directamente, capture la excepción donde antes revisaba el `Optional` vacío.

## 1.0.13: listas vacías y 409

- `/findBy` y `/findBy/page` responden `[]` (con `rootSize: 0`) cuando no hay resultados, en vez de un cuerpo vacío.
  Con `unicoResultado: true` sigue respondiendo `null`.
- Los errores de búsqueda responden **409** con el motivo en la cabecera `error`, en vez de una respuesta vacía.
  Un cliente que trataba la respuesta vacía como «sin datos» debe tratar ahora el 409 como error.
- `BuhoPersistableImpl.changeToken` pasa de `private` a `protected` (solo afecta a subclases).

## 1.0.11 y 1.0.12: `upper` se respeta

Antes de 1.0.11 la columna iba **siempre** en `UPPER(...)`, aunque `upper` fuera `false`. Ahora `upper` y `trim` se
aplican por separado y solo si están en `true`. Una búsqueda con `"upper": false` que funcionaba por accidente
gracias al `UPPER` forzado ahora distingue mayúsculas: mande el valor ya normalizado o quite `"upper": false`.

Con `resolverDto: true`, el mapper se busca entre los beans `@Mapper` del contexto (antes, escaneo de paquete).

En 1.0.12 se añade la caché del `COUNT` paginado (PostgreSQL). No requiere cambios; necesita permiso de lectura
sobre `pg_stat_user_tables` para activarse.

## 1.0.9 y 1.0.10: interfaz del repositorio

- 1.0.9 añade `count(BusquedaModel)` a `BuhoPersistable`, y `/findBy/count` devuelve `Long`. Si tenía una
  implementación propia de `BuhoPersistable`, añada el método.
- 1.0.10 añade alias con guion bajo (`NOT_IN`, `STARTS_WITH`, …); los nombres sin guion siguen funcionando.

## 1.0.8: `save(Object)` pasa a `saveUpdate(Object)`

En `BuhoPersistable`, el método interno `save(Object)` se llama ahora `saveUpdate(Object)`. Los endpoints y
`BuhoService.save(Object)` no cambian.

También desde 1.0.8: valores de rendimiento de Hibernate por omisión (solo si la aplicación no los define) y un
tiempo máximo de 10 s por consulta.
