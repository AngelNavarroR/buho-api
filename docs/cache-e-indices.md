---
title: Caché e índices
---

# Caché e índices

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Seguridad JWT](seguridad-jwt.md) · [Cliente remoto](cliente-busqueda-remota.md) · [Configuración](configuracion.md) ·
[Preguntas frecuentes](preguntas-frecuentes.md) · [Migración](migracion.md)

buho-api guarda en memoria lo que le cuesta calcular y avisa en el log cuando una búsqueda lenta necesita un índice.

## Caché de metadatos de entidades

Para no consultar el metamodelo JPA en cada petición, `BuhoCache` guarda los tipos de entidad ya resueltos.

| Propiedad | Por omisión |
|-----------|-------------|
| `buho.cache-ttl` (o `buho.cache-ttl-millis`) | `20h` |
| `buho.cache-cleanup-interval` (o `buho.cache-cleanup-interval-millis`) | `10m` |

Se puede reemplazar declarando un bean `BuhoCache` propio.

## Caché del total en `findBy/page`

El total de una búsqueda paginada (`rootSize`) se calcula con el menor trabajo posible:

1. Si la página llega incompleta, el total es `first + filas` y no se ejecuta `COUNT`.
2. Si llega llena, se ejecuta `COUNT` y, en **PostgreSQL**, el resultado se guarda por entidad y filtros.
3. Ese total se reutiliza mientras no cambie el contador de escrituras de la tabla en `pg_stat_user_tables`
   (`n_tup_ins + n_tup_upd + n_tup_del`). Cualquier `INSERT`, `UPDATE` o `DELETE`, incluso hecho fuera de la
   aplicación, provoca un recuento. No usa triggers.
4. Guarda hasta 5000 entradas. En otros motores, o sin permiso de lectura sobre `pg_stat_user_tables`, cuenta siempre.
5. Desde 1.0.22 la clave es un SHA-256 de la entidad y los filtros, incluidos `upper`, `trim` y el comparador. Una
   búsqueda con rutas con punto (`categoria.nombre`, o dentro de un `OR`) no se guarda: el contador de la tabla raíz
   no ve los cambios de las otras tablas.

## Aviso de índice faltante

Desde 1.0.15, cuando una búsqueda paginada tarda más que `buho.aviso-indice-millis` (1500 ms por omisión), buho-api
revisa `pg_indexes` (PostgreSQL) y, si ningún índice cubre las columnas filtradas por igualdad más las del orden,
escribe un WARNING con el índice sugerido:

```text
Busqueda lenta (2350 ms) sobre pedido: no hay indice que case con el filtro y el orden. Filtra por [estado]
y ordena por [fecha, id], asi que la base ordena TODAS las filas que pasan el filtro para devolver una pagina.
Indice que lo resolveria:
CREATE INDEX CONCURRENTLY <nombre>
        ON pedido (fecha, id)
     WHERE estado = 'ENVIADO';
  (comprobar antes con EXPLAIN: un indice se paga en cada insert de la tabla, ...)
```

Desde 1.0.22 el log no lleva los valores del filtro, que pueden ser datos: el índice parcial sale con `?` en el
`WHERE` (`WHERE estado = ?;`). El SQL con los valores sigue disponible en `AvisoIndice.sugerencias()`.

- Solo mira filtros por igualdad (`EQ`, `IN`) y órdenes sobre columnas propias de la entidad; las rutas con punto
  apuntan a otra tabla y no entran.
- Si todas las columnas de igualdad tienen un único valor (y van sin `upper`/`trim`), propone un índice **parcial**
  sobre las columnas del orden con esos valores en el `WHERE`, más barato de mantener. Si no, propone uno compuesto
  (columnas de igualdad + columnas de orden).
- Si el filtro viaja con `upper` o `trim` en `true`, avisa de que **ningún** índice sirve sobre esa columna: lo que
  sobra es el `upper`/`trim`, no falta un índice.
- Cada combinación tabla + columnas se revisa una sola vez. No crea nada: la decisión es de una persona.
- Guarda como máximo 10 000 sugerencias (desde 1.0.22).

Las sugerencias también se pueden consultar desde código, por ejemplo en un endpoint de mantenimiento:

```java
import org.angbyte.utils.AvisoIndice;

List<AvisoIndice.Sugerencia> lista = AvisoIndice.sugerencias();   // de la más lenta a la menos
for (AvisoIndice.Sugerencia s : lista) {
    log.info("{} filtrado por {} ordenado por {}: {} ms, {} veces\n{}",
            s.getTabla(), s.getFiltradoPor(), s.getOrdenadoPor(), s.getPeorMillis(), s.getVeces(), s.getSql());
}
AvisoIndice.limpiar();   // tras crear los índices, para ver si vuelve a aparecer algo
```

Para apagar el aviso: `buho.aviso-indice-millis=0`.

## Recomendaciones

- Filtros por código, estado o id: `"upper": false, "trim": false` y el valor ya normalizado.
- `distinct: false` en tablas grandes cuando no hay joins a colecciones.
- Para recorrer muchas páginas, la [paginación por cursor](busqueda-filtros-paginacion.md#paginación-por-cursor-seek).
