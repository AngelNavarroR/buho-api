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
