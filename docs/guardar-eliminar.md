---
title: Guardar y eliminar
---

# Guardar y eliminar

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Seguridad JWT](seguridad-jwt.md) ·
[Cliente remoto](cliente-busqueda-remota.md) · [Configuración](configuracion.md) · [Caché e índices](cache-e-indices.md) ·
[Preguntas frecuentes](preguntas-frecuentes.md) · [Migración](migracion.md)

Tres endpoints guardan o eliminan cualquier entidad JPA a partir de su nombre. Usan `GuardarModel` y responden con
`Respuesta`. Los ejemplos usan el [modelo de ejemplo](busqueda-filtros-paginacion.md#modelo-de-ejemplo).

> Estos endpoints escriben en **cualquier** tabla mapeada. Protéjalos siempre: [filtro JWT](seguridad-jwt.md) con un
> `VerificadorAcceso` que revise permisos, Spring Security o acceso solo desde la red interna.

## GuardarModel

| Campo | Tipo | Descripción |
|-------|------|-------------|
| `entity` | `String` | Nombre de la entidad JPA (`"Producto"`). |
| `data` | `String` | La entidad como **texto JSON**. Si empieza por `[`, es una lista de entidades. |
| `dataMap` | `Map<String, Object>` | La entidad como objeto JSON (solo en `/save/entiti/map`; desde 1.0.22, antes se ignoraba). |
| `validaciones` | `Map<String, Validacion>` | Chequeos antes de guardar (opcional, ver abajo). |

Con `buho.escritura.habilitada=false`, los tres endpoints responden **403** sin tocar la base. Con
`buho.entidades-permitidas`, escribir una entidad fuera de la lista también responde 403. Ver
[Configuración](configuracion.md#límites-de-los-endpoints-desde-1022).

## Guardar o actualizar

Si el id viene vacío, se inserta (`persist`); si trae id, se actualiza (`merge`): la entidad enviada reemplaza a la
guardada, así que un campo que no venga queda en `null`. Con una lista, se revisa toda antes de escribir y, si algo
falla, no se guarda ninguna.

```http
POST /filters/save/entiti
```

```json
{
  "entity": "Producto",
  "data": "{\"codigo\":\"LAP-003\",\"nombre\":\"Portátil 16\",\"precio\":1250.00,\"estado\":\"A\"}"
}
```

Para cambiar solo algunos campos, use `/save/entiti/map` con `dataMap` (desde 1.0.22). Sin id crea la entidad; con
id carga la existente y cambia **solo** las claves enviadas, sin poner en `null` lo demás. Una relación se fija por su
id (en `LineaPedido`, `"producto": {"id": 3}`). Una clave que no existe o tiene `@JsonIgnore`, o un id que no existe,
responde 409. Hasta 1.0.21 este endpoint ignoraba `dataMap`.

```http
POST /filters/save/entiti/map
```

Cambia el precio del producto 58 y deja igual el resto de sus campos:

```json
{
  "entity": "Producto",
  "dataMap": {
    "id": 58,
    "precio": 1199.00
  }
}
```

Varias entidades en una llamada (`data` con una lista):

```json
{
  "entity": "Categoria",
  "data": "[{\"nombre\":\"Audio\",\"grupo\":\"Electrónica\"},{\"nombre\":\"Video\",\"grupo\":\"Electrónica\"}]"
}
```

### Respuesta

```json
{
  "id": 58,
  "estado": true,
  "mensaje": "Datos creados correctamente.",
  "data": "[{\"id\":58,\"codigo\":\"LAP-003\",\"nombre\":\"Portátil 16\",\"precio\":1250.00,\"estado\":\"A\"}]"
}
```

| Campo | Contenido |
|-------|-----------|
| `estado` | `true` si se guardó todo. |
| `id` | Id de la última entidad guardada, si es numérico. Si no lo es, va en `info`. |
| `data` | Lista de entidades guardadas, como texto JSON. |
| `mensaje` | Texto de éxito o validaciones que no se cumplieron. Los demás errores van en la cabecera `error` (ver [Errores](#errores)). |

Otros campos de `Respuesta` pueden llegar en `null` según la configuración de Jackson de la aplicación.

## Validaciones

`validaciones` revisa campos de la entidad antes de guardar. La clave es el nombre del campo, o una ruta con punto
(`"producto.nombre"` en `LineaPedido`, desde 1.0.22); el campo se busca también en las clases padre. Si un chequeo falla, no se guarda
ninguna entidad de la petición, `estado` es `false` y `mensaje` dice qué falta (respuesta 200).

```json
{
  "entity": "Producto",
  "data": "{\"codigo\":\"LAP-004\",\"precio\":0}",
  "validaciones": {
    "nombre": { "descripcionCampo": "Nombre", "acciones": ["ISNOTNULL"] },
    "precio": { "descripcionCampo": "Precio", "acciones": [">"] }
  }
}
```

| Acción | Falla cuando |
|--------|--------------|
| `ISNOTNULL` | El campo es nulo o texto vacío. |
| `>` | El campo numérico es menor o igual a 0. |
| `<` | Exige un valor menor que 0. Hasta 1.0.19 se comportaba igual que `>`. |

Un campo nulo no falla con `>` ni con `<`. Desde 1.0.22, una validación que no se puede aplicar responde **409**: campo
inexistente, acción distinta de `ISNOTNULL`, `>` o `<`, o `>`/`<` sobre un campo que no es numérico.

## Eliminar

```http
POST /filters/eliminar/entiti
```

```json
{
  "entity": "Producto",
  "data": "{\"id\": 58}"
}
```

`data` también admite una lista (`"[{\"id\":58},{\"id\":59}]"`). Respuesta: `{"estado": true}` si se eliminó.

Se elimina por id. Desde 1.0.22 se revisa toda la lista antes de borrar: una lista vacía, un elemento sin id o un id
que no existe responden 409 y no se borra nada (antes respondía `estado: true` aunque no borrara).

## Errores

Desde 1.0.22 los tres endpoints (`/save/entiti`, `/save/entiti/map` y `/eliminar/entiti`) responden ante un error `409` o
`403` **sin cuerpo**, revierten la transacción y devuelven el motivo en la cabecera HTTP `error`, siempre en una sola
línea limpia **sin stacktrace ni saltos de línea**:

- En errores de entrada o validación estructural (`FiltroInvalidoException`, `409`), la cabecera `error` contiene el
  mensaje de error limpio (por ejemplo, entidad inexistente, campo no editable o id inexistente).
- En errores de base de datos o inesperados (`409`), la cabecera `error` devuelve
  «Error al procesar <ruta> (<Excepción>)» y el stacktrace completo queda solo en el log del servidor.

| Estado | Causa |
|--------|-------|
| 200 con `estado: false` | Una validación no se cumple (`mensaje` dice cuál). |
| 409 | La entidad no existe, falta `data`, el JSON no se puede leer o la lista está vacía. |
| 409 | Una validación no se puede aplicar (campo inexistente, acción desconocida, `>`/`<` sobre un campo no numérico). |
| 409 | `/save/entiti/map`: clave inexistente o con `@JsonIgnore`, o id que no existe. |
| 409 | `/eliminar/entiti`: elemento sin id o id que no existe. |
| 409 | Error de la base (restricción, clave duplicada); el detalle queda en el log. |
| 403 | `buho.escritura.habilitada=false`, o entidad fuera de `buho.entidades-permitidas`. |

Hasta 1.0.21, una entidad inexistente respondía 200 con `estado: false` y los demás errores, 409 sin cabecera.

## Desde Java

El servicio `BuhoService` es un bean y se puede inyectar:

```java
@Service
public class AltaProducto {

    private final BuhoService buho;

    public AltaProducto(BuhoService buho) {
        this.buho = buho;
    }

    public Object guardar(Producto producto) {
        return buho.save(producto);                 // persist o merge según el id
    }

    public Object guardarVarios(List<Producto> productos) {
        return buho.saveAll(productos);
    }
}
```
