---
title: Preguntas frecuentes
---

# Preguntas frecuentes

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Seguridad JWT](seguridad-jwt.md) · [Cliente remoto](cliente-busqueda-remota.md) · [Configuración](configuracion.md) ·
[Caché e índices](cache-e-indices.md) · [Migración](migracion.md)

## La búsqueda responde 409

`/findBy` y `/findBy/page` responden **409** cuando la consulta falla (campo inexistente, tipo que no se puede
convertir, tiempo agotado). El motivo viene en la cabecera `error` y el detalle completo en el log de la aplicación.
`/findBy/count` y `/findBy/exists` también responden 409 con la cabecera cuando un filtro es inválido (desde 1.0.21;
antes el filtro se descartaba y salían todas las filas); ante otros errores responden `0` / `false` y el detalle va al
log. `/save/...` y `/eliminar/...` responden 409 sin cabecera; revise el log.

## La entidad «no existe»

`entity` es el nombre de entidad JPA, no el de la tabla: por omisión, el nombre simple de la clase (`"Producto"`), o
el de `@Entity(name = "...")` si lo tiene. La clase debe estar entre las entidades que gestiona el
`EntityManager` de la aplicación.

## La búsqueda es lenta en una tabla grande

1. Revise el log: si aparece «Busqueda lenta …», copie el índice sugerido y pruébelo con `EXPLAIN`
   (ver [Caché e índices](cache-e-indices.md)).
2. En filtros de código, estado o id use `"upper": false, "trim": false`: con los valores por omisión la columna va
   envuelta en `UPPER(TRIM(...))` y no usa índices. Ojo: un filtro de valor simple (`"estado": "A"`) también usa
   `upper` y `trim`.
3. Use `"distinct": false` si no filtra por colecciones (OneToMany, ManyToMany).
4. Para recorrer muchas páginas use la [paginación por cursor](busqueda-filtros-paginacion.md#paginación-por-cursor-seek).

Cada consulta tiene un tiempo máximo de 10 s.

## `GE` o `LE` devuelven solo los iguales

Los nombres principales son `GTE` y `LTE` (o `>=` y `<=`). `GE` y `LE` se aceptan como alias desde 1.0.20; en 1.0.19
y anteriores se evalúan como igualdad. Lo mismo pasa con la fábrica `WhereCondition.gte(v)`, que genera `GE`: en esas
versiones use `new WhereCondition("GTE", List.of(v))`, o actualice a 1.0.20.

## Quiero dos condiciones sobre el mismo campo

`filters` es un mapa: una clave por campo. Use un `WhereCondition` con `comparador` `AND` u `OR` y las condiciones en
`values` (ver [OR y AND](busqueda-filtros-paginacion.md#or-y-and)).

## Las funciones devuelven `col_0`, `col_1`

Es lo esperado: las columnas de `functions` no llevan alias y salen por posición. Si necesita nombres, use `columns`
(sin funciones), cuyas claves son las rutas pedidas.

## `/findBy/max` siempre responde 0

Está declarado pero no implementado. Para el máximo, ordene por el campo en `DESC` con `pageSize: 1`.

## Con `columns` sale la misma fila varias veces

Si una columna pertenece a una colección (OneToMany o ManyToMany), sale una fila por cada elemento relacionado.
Es el resultado del JOIN; agrupe en el cliente o pida solo columnas de la entidad raíz.

## ¿Puedo usarlo con cualquier base de datos?

Sí, con cualquiera que soporte Hibernate 6. La caché del total y el aviso de índices usan catálogos de PostgreSQL
(`pg_stat_user_tables`, `pg_indexes`); en otros motores se desactivan solos y el total se cuenta siempre.

## ¿Los endpoints son seguros?

No por sí solos: permiten leer, guardar y eliminar cualquier entidad. Active el [filtro JWT](seguridad-jwt.md) con un
`VerificadorAcceso`, use Spring Security o déjelos solo en la red interna. Ver también
[SECURITY.md](https://github.com/AngelNavarroR/buho-api/blob/main/SECURITY.md).

## ¿Puedo cambiar la ruta `/filters`?

Sí: `buho.path=/api/busquedas`. Quien use el [cliente remoto](cliente-busqueda-remota.md) debe indicar la misma
ruta con `rutaBusquedas("api/busquedas")`.

## `resolverDto` no encuentra mi mapper

`resolverDto: true` busca, entre los beans de Spring anotados con `@Mapper` (MapStruct con
`componentModel = "spring"`), uno cuyo nombre empiece por `<Entidad>Mapper` y tenga un método `toDto(List)`.
Compruebe que el mapper es un bean y que se llama así (`ProductoMapper`). Solo aplica cuando la respuesta es la
entidad completa (sin `columns` ni `functions`).

## ¿Cómo leo el usuario del token en mi código?

`UsuarioActual.actual()` durante la petición. Ver [Seguridad con JWT](seguridad-jwt.md#leer-el-usuario).
