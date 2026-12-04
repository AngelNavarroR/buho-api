---
title: Preguntas frecuentes
---

# Preguntas frecuentes

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Seguridad JWT](seguridad-jwt.md) · [Cliente remoto](cliente-busqueda-remota.md) · [Configuración](configuracion.md) ·
[Caché e índices](cache-e-indices.md) · [Migración](migracion.md)

## La búsqueda responde 409

La petición no se pudo armar o ejecutar: campo inexistente, comparador desconocido, valor de otro tipo, función no
permitida, `pageSize` fuera del tope, tiempo agotado, ... El motivo viene en la cabecera `error` (sin los valores
enviados) y el detalle en el log de la aplicación. Desde 1.0.22 vale para todos los endpoints, también `count`,
`exists`, `max`, `/save/...` y `/eliminar/...`. Tabla de causas y correcciones en
[Errores 409 y 403](busqueda-filtros-paginacion.md#errores-409-y-403).

Si el navegador no ve la cabecera `error` (ni `rootSize`), añádalas a los encabezados expuestos de CORS.

## La escritura responde 403

La aplicación cerró la escritura (`buho.escritura.habilitada=false`) o la entidad no está en
`buho.entidades-permitidas`. Ver [Configuración](configuracion.md#límites-de-los-endpoints-desde-1022).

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

Hasta 1.0.21 no estaba implementado. Desde 1.0.22 devuelve el máximo de la primera columna de `columns`, que debe ser
entera (`"columns": ["stock"]`), con los filtros; `0` si no hay filas. Para otros tipos, ordene por el campo en `DESC`
con `pageSize: 1`.

## Con `columns` sale la misma fila varias veces

Si una columna pertenece a una colección (OneToMany o ManyToMany), sale una fila por cada elemento relacionado.
Es el resultado del JOIN; agrupe en el cliente o pida solo columnas de la entidad raíz.

## ¿Puedo usarlo con cualquier base de datos?

Sí, con cualquiera que soporte Hibernate 6. La caché del total y el aviso de índices usan catálogos de PostgreSQL
(`pg_stat_user_tables`, `pg_indexes`); en otros motores se desactivan solos y el total se cuenta siempre.

## ¿Los endpoints son seguros?

No por sí solos: permiten leer, guardar y eliminar cualquier entidad. Active el [filtro JWT](seguridad-jwt.md) con un
`VerificadorAcceso`, use Spring Security o déjelos solo en la red interna. Desde 1.0.22 además puede acotar lo que
se expone: `buho.entidades-permitidas`, `buho.escritura.habilitada=false` y `buho.page-size-maximo` (ver
[Configuración](configuracion.md#límites-de-los-endpoints-desde-1022)). La 1.0.21 y anteriores tienen un fallo de
inyección por `functions`: actualice. Ver también
[SECURITY.md](https://github.com/AngelNavarroR/buho-api/blob/main/SECURITY.md).

## ¿Puedo cambiar la ruta `/filters`?

Sí: `buho.path=/api/busquedas`. Quien use el [cliente remoto](cliente-busqueda-remota.md) debe indicar la misma
ruta con `rutaBusquedas("api/busquedas")`.

## `resolverDto` no encuentra mi mapper

`resolverDto: true` busca, entre los beans de Spring, uno cuya clase empiece por `<Entidad>Mapper` y tenga un
método público `toDto(List)`. Vale un mapper de MapStruct (`@Mapper(componentModel = "spring")`) o uno escrito a
mano con `@Component`. Compruebe que el mapper es un bean y que se llama así (`ProductoMapper`). El nombre no distingue
mayúsculas: `"producto"` también encuentra `ProductoMapperImpl`. Solo aplica cuando
la respuesta es la entidad completa (sin `columns` ni `functions`). Si no lo encuentra, devuelve las entidades y
lo avisa una vez en el log: `resolverDto: no hay un bean ProductoMapper con toDto(List); se devuelven las entidades
de Producto`. Hasta 1.0.21 nunca
encontraba los mappers de MapStruct (ver [migración](migracion.md#5-resolverdto-funciona)).

## ¿Cómo leo el usuario del token en mi código?

`UsuarioActual.actual()` durante la petición. Ver [Seguridad con JWT](seguridad-jwt.md#leer-el-usuario).
