---
title: Cliente de búsqueda remota
---

# Cliente de búsqueda remota

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Seguridad JWT](seguridad-jwt.md) · [Configuración](configuracion.md) · [Caché e índices](cache-e-indices.md) ·
[Preguntas frecuentes](preguntas-frecuentes.md) · [Migración](migracion.md)

Desde 1.0.19, `org.angbyte.cliente.ClienteBusquedaRemota<T>` consume desde un servicio los endpoints de búsqueda de
**otro** servicio que use buho-api (`findBy/page`, `findBy/count`, `findBy/exists`). No es un bean: cada aplicación
lo arma con su builder, con su tipo de fila, su entidad y su campo clave.

## Ejemplo mínimo

Un servicio de pedidos necesita los datos de los productos, que viven en un servicio de catálogo con buho-api:

```java
import org.angbyte.cliente.ClienteBusquedaRemota;

ClienteBusquedaRemota<ProductoDto> productos = ClienteBusquedaRemota
        .para(ProductoDto.class, "Producto", "codigo", ProductoDto::getCodigo)
        .url("http://catalogo:8080")
        .build();

ProductoDto uno = productos.porClave("LAP-001");                       // null si no existe
Map<String, ProductoDto> varios = productos.porClaves(List.of("LAP-001", "MON-002"));
```

`ProductoDto` es una clase propia con los campos que se quieran leer (Jackson ignora o rellena el resto según la
configuración del `RestTemplate`).

## Qué hace

| Método | Endpoint | Descripción |
|--------|----------|-------------|
| `porClave(valor)` | `findBy/page` | Fila cuyo campo clave es exactamente `valor`; `null` si no existe. |
| `porClaves(valores)` | `findBy/page` | Mapa valor → fila. Recorta los valores, quita repetidos y pide en lotes con un `IN` sin `upper`/`trim` (usa el índice). Los ausentes no salen en el mapa. |
| `buscar(BusquedaModel)` | `findBy/page` | Búsqueda libre, sin caché. Devuelve `Pagina(filas, total)`; `total` sale de la cabecera `rootSize`. Si el modelo no trae `entity`, usa la del cliente. |
| `contar(BusquedaModel)` | `findBy/count` | Total de filas. |
| `existe(BusquedaModel)` | `findBy/exists` | `true` si hay alguna fila. |
| `olvidar(valor)` | — | Quita un valor de la caché (tras un alta o un cambio). |
| `vaciarCache()` | — | Vacía la caché y devuelve cuántas entradas tenía. |
| `base()` / `entidad()` | — | Url base de los endpoints y entidad del cliente. |

La caché solo la usan `porClave` y `porClaves`. Recuerda también los valores que **no** existen, con una vigencia
más corta.

`porClaves` pide páginas del doble de las claves del lote (por omisión, hasta 400 filas). Si una página llega
llena, pide la siguiente, hasta 10 por lote; si aun así queda llena, avisa en el log y no guarda como ausentes las
claves no halladas (desde 1.0.22). Si el servicio remoto fija `buho.page-size-maximo`, use un lote de como mucho la
mitad del tope: con un tope de 200, `.lote(100, ...)`; si no, cada llamada responde 409.

## Opciones del builder

| Opción | Por omisión | Qué hace |
|--------|-------------|----------|
| `para(tipo, entidad, campoClave, clave)` | obligatoria | Tipo de fila, entidad remota, campo de búsqueda por clave y cómo leer la clave de una fila. |
| `url(String)` | obligatoria | Url base del servicio remoto. Sin url, `build()` lanza `IllegalArgumentException`. |
| `rutaBusquedas(String)` | `filters` | Ruta de los endpoints en el servicio remoto (su `buho.path`). |
| `timeouts(conexion, lectura)` | 3 s / 15 s | Timeouts HTTP. |
| `lote(lote, cacheMax)` | 200 / 20 000 | Valores por llamada y tope de la caché (al pasarlo, se vacía). |
| `vigencia(halladas, ausentes)` | 10 min / 1 min | Vigencia en caché. |
| `sinCache()` | con caché | Cada `porClave` consulta el servicio. |
| `encabezados(Consumer<HttpHeaders>)` | ninguno | Completa las cabeceras de cada llamada (p. ej. reenviar el token). |
| `convertidores(List<HttpMessageConverter<?>>)` | los de `RestTemplate` | Convertidores propios (formato de fechas, módulos de Jackson). |
| `mensajeSinServicio(String)` | `El servicio remoto no responde. Intente de nuevo en unos minutos.` | 503 con ese texto si el servicio no responde. |
| `errorSinServicio(Function<RestClientException, RuntimeException>)` | 503 | Excepción propia si el servicio no responde o devuelve error. |

Si el servicio no responde o devuelve error (incluido el 409 con la cabecera `error`), el cliente escribe un WARN
`[BusquedaRemota]` con el detalle y lanza la excepción configurada (por omisión `ResponseStatusException` 503).

## Ejemplo completo

```java
import org.angbyte.cliente.ClienteBusquedaRemota;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.BusquedaModel.WhereCondition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Service
public class CatalogoRemoto {

    private final ClienteBusquedaRemota<ProductoDto> cliente;

    public CatalogoRemoto(@Value("${catalogo.url}") String url) {
        this.cliente = ClienteBusquedaRemota
                .para(ProductoDto.class, "Producto", "codigo", ProductoDto::getCodigo)
                .url(url)
                .rutaBusquedas("filters")
                .timeouts(Duration.ofSeconds(2), Duration.ofSeconds(10))
                .lote(100, 10_000)
                .vigencia(Duration.ofMinutes(5), Duration.ofSeconds(30))
                .encabezados(h -> {
                    String token = tokenDeLaPeticion();
                    if (token != null) {
                        h.set("Authorization", token);   // reenvía el mismo Bearer
                    }
                })
                .mensajeSinServicio("El catálogo no responde. Intente de nuevo en unos minutos.")
                .build();
    }

    /** Un IN por cada 100 códigos; los ya consultados salen de la caché. */
    public Map<String, ProductoDto> porCodigos(List<String> codigos) {
        return cliente.porClaves(codigos);
    }

    /** Página de productos activos cuyo nombre empieza por el texto. */
    public ClienteBusquedaRemota.Pagina<ProductoDto> porNombre(String texto, int pagina) {
        BusquedaModel q = BusquedaModel.builder("Producto")
                .where("estado", "A")
                .whereCondition("nombre", new WhereCondition("STARTS_WITH", List.of(texto)))
                .order("nombre", "ASC")
                .first(pagina * 20)
                .pageSize(20)
                .build();
        return cliente.buscar(q);   // filas de la página y total (rootSize)
    }

    private static String tokenDeLaPeticion() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a
                ? a.getRequest().getHeader("Authorization") : null;
    }
}
```

> `WhereCondition.like(texto)` ya rodea el valor con `%` y escapa los `%` que traiga. Para «empieza por» use
> `STARTS_WITH`, no `like(texto + "%")`.

## Pruebas

El `RestTemplate` es interno del cliente, así que en pruebas se apunta `url(...)` a un servidor HTTP local. El
repositorio incluye `ClienteBusquedaRemotaTest`, que levanta un `com.sun.net.httpserver.HttpServer` en un puerto libre
y responde como lo haría `findBy/page` (filas en el cuerpo y total en `rootSize`).
