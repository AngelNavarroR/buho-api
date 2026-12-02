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
| `dataMap` | `Map<String, Object>` | La entidad como objeto JSON (solo en `/save/entiti/map`). |
| `validaciones` | `Map<String, Validacion>` | Chequeos antes de guardar (opcional, ver abajo). |

## Guardar o actualizar

Si el id viene vacío, se inserta (`persist`); si trae id, se actualiza (`merge`).

```http
POST /filters/save/entiti
```

```json
{
  "entity": "Producto",
  "data": "{\"codigo\":\"LAP-003\",\"nombre\":\"Portátil 16\",\"precio\":1250.00,\"estado\":\"A\"}"
}
```

La misma entidad como objeto, sin escapar el JSON:

```http
POST /filters/save/entiti/map
```

```json
{
  "entity": "Producto",
  "dataMap": {
    "codigo": "LAP-003",
    "nombre": "Portátil 16",
    "precio": 1250.00,
    "estado": "A"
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
| `mensaje` | Texto de éxito o motivo del rechazo (validaciones, entidad inexistente, error). |

Otros campos de `Respuesta` pueden llegar en `null` según la configuración de Jackson de la aplicación.

## Validaciones

`validaciones` revisa campos de la entidad antes de guardar. La clave es el nombre del campo; si un chequeo falla, no
se guarda, `estado` es `false` y `mensaje` dice qué falta.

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

## Errores

- Si el cuerpo no se puede procesar, el endpoint responde **409 sin cuerpo**; el detalle queda en el log de la
  aplicación.
- Si la entidad no existe o falla una validación, responde 200 con `estado: false` y el motivo en `mensaje`
  (al eliminar, solo `estado: false`).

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
