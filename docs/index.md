---
title: Guía rápida
---

# buho-api

Búsquedas, filtros, paginación, guardado y borrado de entidades JPA por JSON para Spring Boot, sin escribir un
repositorio ni un controlador por pantalla.

[Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Seguridad JWT](seguridad-jwt.md) · [Cliente remoto](cliente-busqueda-remota.md) · [Configuración](configuracion.md) ·
[Caché e índices](cache-e-indices.md) · [Preguntas frecuentes](preguntas-frecuentes.md) · [Migración](migracion.md)

## 1. Añadir la dependencia

Requisitos: Java 17+, Spring Boot 3.3 o superior con Spring MVC (`spring-boot-starter-web`) y Spring Data JPA
(`spring-boot-starter-data-jpa`). La librería no fija versiones de Spring: usa las de la aplicación.

```xml
<dependency>
    <groupId>io.github.angelnavarror</groupId>
    <artifactId>buho-api</artifactId>
    <version>1.0.23</version>
</dependency>
```

```groovy
implementation 'io.github.angelnavarror:buho-api:1.0.23'
```

No hace falta `@ComponentScan` ni anotaciones: la autoconfiguración registra los endpoints en `/filters`.

## 2. Buscar

Con una entidad JPA `Producto` cualquiera:

```bash
curl -i -X POST http://localhost:8080/filters/findBy/page \
     -H "Content-Type: application/json" \
     -d '{
           "entity": "Producto",
           "filters": { "estado": "A" },
           "orders": { "nombre": "ASC" },
           "first": 0,
           "pageSize": 20
         }'
```

La respuesta trae la página en el cuerpo y el total en la cabecera `rootSize`. Filtros con operadores, rutas con
JOIN, columnas, cursor y funciones: [Búsqueda, filtros y paginación](busqueda-filtros-paginacion.md).

## 3. Proteger los endpoints

Los endpoints leen y escriben cualquier entidad. Active el filtro de token:

```yaml
buho:
  seguridad:
    exigir-token: true
    jwt:
      secret: ${JWT_CLAVE}
```

Detalle en [Seguridad con JWT](seguridad-jwt.md).

El token autentica, pero no limita qué se puede pedir. Desde 1.0.22 puede acotarlo por configuración:

```yaml
buho:
  entidades-permitidas: Producto,Categoria,Pedido   # el resto responde 409
  page-size-maximo: 500                           # pageSize obligatorio y con tope
  escritura:
    habilitada: false                             # /save y /eliminar responden 403
```

Detalle en [Configuración](configuracion.md#límites-de-los-endpoints-desde-1022). La 1.0.21 y anteriores tienen un
fallo de inyección por `functions`: actualice a la 1.0.22.

## 4. Consumir otro servicio con buho-api

```java
ClienteBusquedaRemota<ProductoDto> productos = ClienteBusquedaRemota
        .para(ProductoDto.class, "Producto", "codigo", ProductoDto::getCodigo)
        .url("http://catalogo:8080")
        .build();

Map<String, ProductoDto> porCodigo = productos.porClaves(List.of("LAP-001", "MON-002"));
```

Detalle en [Cliente de búsqueda remota](cliente-busqueda-remota.md).

## Artículos

- [Búsquedas filtradas y paginadas sobre entidades JPA sin usar un controlador por entidad](articulos/busquedas-jpa-sin-controladores.md):
  qué resuelve, cómo se usa y cuándo no conviene.
- In English: [Filtered, paginated queries over your JPA entities without one controller per entity](articles/jpa-searches-without-controllers.md).

## Enlaces

- Código fuente: [github.com/AngelNavarroR/buho-api](https://github.com/AngelNavarroR/buho-api)
- Maven Central: [io.github.angelnavarror:buho-api](https://central.sonatype.com/artifact/io.github.angelnavarror/buho-api)
- Cambios por versión: [CHANGELOG](https://github.com/AngelNavarroR/buho-api/blob/main/CHANGELOG.md)
- Cómo contribuir: [CONTRIBUTING](https://github.com/AngelNavarroR/buho-api/blob/main/CONTRIBUTING.md)
- Licencia: [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0)

## Apoyo

buho-api es software libre: úsela y colabore con issues y pull requests. Si quiere apoyar su mantenimiento, puede
patrocinarlo en [GitHub Sponsors](https://github.com/sponsors/AngelNavarroR) o dejar un aporte en [Ko-fi](https://ko-fi.com/angelnavarror).
