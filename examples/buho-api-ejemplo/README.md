# buho-api-ejemplo

Tienda mínima (Spring Boot 3.2.3, Java 17, H2 en memoria) que usa
[`io.github.angelnavarror:buho-api:1.0.23`](https://central.sonatype.com/artifact/io.github.angelnavarror/buho-api)
desde Maven Central. No hay controladores propios: los endpoints de búsqueda y guardado los registra
buho-api por autoconfiguración sobre las entidades JPA del proyecto.

## Modelo

| Entidad | Campos | Relación |
|---|---|---|
| `Categoria` | id, nombre | — |
| `Producto` | id, nombre, precio, stock, activo | `categoria` (ManyToOne) |
| `Pedido` | id, fecha, estado (`PENDIENTE` / `ENTREGADO`) | — |
| `LineaPedido` | id, cantidad, precioUnitario | `pedido`, `producto` (ManyToOne) |

`src/main/resources/data.sql` carga 3 categorías, 10 productos, 3 pedidos y 6 líneas.

## Cómo correrlo

```bash
mvn spring-boot:run
# o: mvn package && java -jar target/buho-api-ejemplo-1.0.0.jar
```

Escucha en `http://localhost:8089` (cambia con `PORT`). Los endpoints quedan bajo `buho.path`
(`/filters` en `application.yml`):

| Endpoint | Qué hace |
|---|---|
| `POST /filters/findBy` | Lista filtrada y ordenada (`[]` si no hay filas) |
| `POST /filters/findBy/page` | Página (`first`, `pageSize`); el total va en la cabecera `rootSize` |
| `POST /filters/findBy/count` | Conteo con los mismos filtros |
| `POST /filters/findBy/exists`, `/findBy/max` | Existencia y máximo |
| `POST /filters/save/entiti` | Guarda (alta si no trae id, si no actualiza); `data` es el JSON de la entidad como texto |
| `POST /filters/save/entiti/map` | Igual, pero con `dataMap` como objeto JSON |
| `POST /filters/eliminar/entiti` | Elimina |

`entity` es el nombre de la entidad JPA (`Producto`, `LineaPedido`...). Los filtros aceptan rutas con
join (`categoria.nombre`, `pedido.estado`) y, además del valor directo (igualdad), un objeto
`{"comparador": ..., "values": [...]}` con `EQ, NE, GT, GE, LT, LE, LIKE, STARTS_WITH, ENDS_WITH, IN,
NOT_IN, BETWEEN, IS_NULL, IS_NOT_NULL`. En texto, por defecto se compara sin distinguir mayúsculas y
sin espacios en los extremos (`"upper": true, "trim": true`).

## Peticiones de ejemplo

```bash
U=http://localhost:8089/filters
H='Content-Type: application/json'
```

**1. Filtro por join + igualdad, ordenado.** Bebidas activas por precio: devuelve 3 productos
(Agua mineral 0.50, Te helado 1.20, Jugo de naranja 1.80).

```bash
curl -s -X POST $U/findBy -H "$H" \
  -d '{"entity":"Producto","filters":{"categoria.nombre":"Bebidas","activo":true},"orders":{"precio":"ASC"}}'
```

**2. Paginada.** Productos por nombre, de 4 en 4. Página 1: Agua mineral, Cloro, Detergente,
Galletas; con `"first":8` salen Papas fritas y Te helado. En ambas, cabecera `rootSize: 10`.

```bash
curl -s -i -X POST $U/findBy/page -H "$H" \
  -d '{"entity":"Producto","orders":{"nombre":"ASC"},"first":0,"pageSize":4}'
```

**3. Comparadores.** Precio entre 1.00 y 2.00, de mayor a menor (6 productos, de Jugo 1.80 a
Galletas 1.10); nombre que contiene "1l" (Jugo de naranja 1L y Cloro 1L); pedidos entre dos fechas
(pedidos 2 y 3).

```bash
curl -s -X POST $U/findBy -H "$H" \
  -d '{"entity":"Producto","filters":{"precio":{"comparador":"BETWEEN","values":["1.00","2.00"]}},"orders":{"precio":"DESC"}}'

curl -s -X POST $U/findBy -H "$H" \
  -d '{"entity":"Producto","filters":{"nombre":{"comparador":"LIKE","values":["1l"]}}}'

curl -s -X POST $U/findBy -H "$H" \
  -d '{"entity":"Pedido","filters":{"fecha":{"comparador":"BETWEEN","values":["2026-11-10","2026-11-30"]}},"orders":{"fecha":"ASC"}}'
```

**4. Join con IN y conteo.** Líneas de pedidos pendientes (4 líneas, ids 3 a 6); productos sin stock
(`2`).

```bash
curl -s -X POST $U/findBy -H "$H" \
  -d '{"entity":"LineaPedido","filters":{"pedido.estado":{"comparador":"IN","values":["PENDIENTE"]}},"orders":{"id":"ASC"}}'

curl -s -X POST $U/findBy/count -H "$H" -d '{"entity":"Producto","filters":{"stock":0}}'
```

**5. Guardar.** Alta de un producto en la categoría 2: responde `"estado":true` y `"id":11`; después
`findBy/count` de `Producto` da `11`. Con `save/entiti/map` se manda el objeto sin escapar.

```bash
curl -s -X POST $U/save/entiti -H "$H" \
  -d '{"entity":"Producto","data":"{\"nombre\":\"Palomitas 100g\",\"precio\":0.95,\"stock\":70,\"activo\":true,\"categoria\":{\"id\":2}}"}'

curl -s -X POST $U/save/entiti/map -H "$H" -d '{"entity":"Categoria","dataMap":{"nombre":"Panaderia"}}'
```

**6. Resultado en DTO.** Con `"resolverDto": true` la lista pasa por `ProductoMapper.toDto(List)` (MapStruct,
`src/main/java/org/ejemplo/tienda/dto`) y cada producto trae solo `id`, `nombre` y `precio`; sin él, la entidad
completa (con `stock`, `activo` y `categoria`). En `findBy/page` la cabecera `rootSize: 10` no cambia. Una entidad
sin mapper (`Categoria`) devuelve las entidades y deja un aviso en el log una sola vez.

```bash
curl -s -X POST $U/findBy -H "$H" \
  -d '{"entity":"Producto","orders":{"id":"ASC"},"first":0,"pageSize":3,"resolverDto":true}'
# [{"id":1,"nombre":"Agua mineral 500ml","precio":0.50},{"id":2,"nombre":"Jugo de naranja 1L","precio":1.80},...]

curl -s -i -X POST $U/findBy/page -H "$H" \
  -d '{"entity":"Producto","orders":{"id":"ASC"},"first":0,"pageSize":3,"resolverDto":true}'
```

**7. Con token JWT (perfil `seguridad`).** El perfil activa `buho.seguridad.exigir-token`: sin token,
con firma alterada, vencido o firmado con otra clave responde `401`
(`{"mensaje":"No autorizado: token ausente, inválido o vencido"}`); con un token válido, `200`.

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=seguridad

TOKEN=$(./generar-token.sh demo 30)   # usuario "demo", vence en 30 minutos (necesita openssl)
curl -s -X POST $U/findBy -H "$H" -H "Authorization: Bearer $TOKEN" -d '{"entity":"Categoria"}'
```

La clave del perfil (`buho.seguridad.jwt.secret`) sale de la variable `BUHO_JWT_CLAVE`; si no está
definida usa `cambia-esta-clave-de-demo-de-32-bytes-min`, **que es solo de demostración**. En un
despliegue real define `BUHO_JWT_CLAVE` con una clave propia (y la misma en quien emite los tokens).

## Propiedades usadas

| Clave | Valor en el ejemplo | Para qué |
|---|---|---|
| `buho.path` | `/filters` | Prefijo de los endpoints |
| `buho.debug` | `false` | `true` registra cada búsqueda en el log |
| `buho.seguridad.exigir-token` | `true` solo en el perfil `seguridad` | Registra el filtro de token |
| `buho.seguridad.jwt.secret` | `${BUHO_JWT_CLAVE:...}` | Clave HMAC (secreto) |
| `buho.seguridad.jwt.codificacion-clave` | `TEXTO` | La clave se toma tal cual (por omisión es BASE64) |
| `buho.seguridad.jwt.algoritmos` | `HS256` | Algoritmos aceptados (por omisión HS512) |

## Notas

- Con buho-api 1.0.19 y H2 (o cualquier base que no sea PostgreSQL), una página **llena** de `findBy/page` deja en el
  log un `ERROR ... Table "PG_STAT_USER_TABLES" not found`; el resultado es correcto. Desde 1.0.20 ya no aparece.
- `spring.jpa.hibernate.ddl-auto=create-drop` es solo para este ejemplo en memoria.
- Hasta buho-api 1.0.21, `resolverDto` nunca encontraba los mappers de MapStruct y devolvía las entidades sin avisar;
  la demostración del punto 6 necesita 1.0.22. Si aún no está en Maven Central, instálela desde la raíz del repositorio
  con `mvn -q -DskipTests install`.
