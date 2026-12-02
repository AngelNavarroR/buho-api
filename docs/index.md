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

Requisitos: Java 17+, Spring Boot 3 con Spring MVC (`spring-boot-starter-web`) y Spring Data JPA.

```xml
<dependency>
    <groupId>io.github.angelnavarror</groupId>
    <artifactId>buho-api</artifactId>
    <version>1.0.20</version>
</dependency>
```

```groovy
implementation 'io.github.angelnavarror:buho-api:1.0.20'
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

## 4. Consumir otro servicio con buho-api

```java
ClienteBusquedaRemota<ProductoDto> productos = ClienteBusquedaRemota
        .para(ProductoDto.class, "Producto", "codigo", ProductoDto::getCodigo)
        .url("http://catalogo:8080")
        .build();

Map<String, ProductoDto> porCodigo = productos.porClaves(List.of("LAP-001", "MON-002"));
```

Detalle en [Cliente de búsqueda remota](cliente-busqueda-remota.md).

## Enlaces

- Código fuente: [github.com/AngelNavarroR/buho-api](https://github.com/AngelNavarroR/buho-api)
- Maven Central: [io.github.angelnavarror:buho-api](https://central.sonatype.com/artifact/io.github.angelnavarror/buho-api)
- Cambios por versión: [CHANGELOG](https://github.com/AngelNavarroR/buho-api/blob/main/CHANGELOG.md)
- Cómo contribuir: [CONTRIBUTING](https://github.com/AngelNavarroR/buho-api/blob/main/CONTRIBUTING.md)
- Licencia: [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0)

## Patrocinadores

buho-api es software libre y el patrocinio ayuda a mantenerlo. Pronto habrá GitHub Sponsors y Open Collective; las
empresas patrocinadoras aparecerán aquí con su logo. Detalle en la sección
[Patrocinio del README](https://github.com/AngelNavarroR/buho-api#patrocinio).

<!--
Logos de empresas patrocinadoras (activar al tener la primera):
<a href="https://ejemplo.com"><img src="assets/patrocinadores/empresa.png" alt="Empresa" height="48"></a>
-->
