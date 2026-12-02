# 🦉 buho-api

**Español** · [English](README.en.md)

**Búsquedas, filtros, paginación, guardado y borrado de entidades JPA por JSON para Spring Boot**, sin escribir un
repositorio ni un controlador por pantalla: se manda el nombre de la entidad y los filtros, y buho-api arma la
`CriteriaQuery`.

[![Maven Central](https://img.shields.io/maven-central/v/io.github.angelnavarror/buho-api)](https://central.sonatype.com/artifact/io.github.angelnavarror/buho-api)
[![Licencia](https://img.shields.io/badge/licencia-Apache%202.0-blue.svg)](https://www.apache.org/licenses/LICENSE-2.0)
[![Java](https://img.shields.io/badge/Java-17%2B-orange.svg)](https://adoptium.net/)
[![Build](https://github.com/AngelNavarroR/buho-api/actions/workflows/build.yml/badge.svg)](https://github.com/AngelNavarroR/buho-api/actions/workflows/build.yml)

[Documentación](https://angelnavarror.github.io/buho-api/) · [CHANGELOG](CHANGELOG.md) ·
[Contribuir](CONTRIBUTING.md) · [Patrocinio](#patrocinio) · [Proyecto de ejemplo](examples/README.md)

---

## Para quién

- Equipos con aplicaciones Spring Boot + JPA que repiten el mismo endpoint de «listar con filtros y página» para cada
  pantalla o grilla.
- Frontends (Angular, React, JSF, móviles) que necesitan filtrar, ordenar y paginar cualquier entidad con un solo
  contrato JSON.
- Microservicios que consultan datos de otro servicio con buho-api y quieren un cliente con lotes y caché.
- Servicios que reciben tokens JWT firmados con HMAC y necesitan validarlos sin montar Spring Security.

## Compatibilidad

| Componente | Versión |
|------------|---------|
| Java | 17 o superior (se compila con `release 17`) |
| Spring Boot | 3.x (se compila contra 3.2.3) |
| JPA / Hibernate | Jakarta Persistence 3, Hibernate 6 |
| Servidor web | Spring MVC servlet (`spring-boot-starter-web`, lo aporta la aplicación) |
| Base de datos | Cualquiera soportada por Hibernate. La caché del total y el aviso de índices usan PostgreSQL. |

## Instalación

Maven:

```xml
<dependency>
    <groupId>io.github.angelnavarror</groupId>
    <artifactId>buho-api</artifactId>
    <version>1.0.21</version>
</dependency>
```

Gradle:

```groovy
implementation 'io.github.angelnavarror:buho-api:1.0.21'
```

No hace falta `@ComponentScan`: la autoconfiguración registra los endpoints en `/filters` (cambie la ruta con
`buho.path`).

## Inicio rápido

### a) Búsqueda con filtros y paginación

Con cualquier entidad JPA, por ejemplo `Producto`:

```bash
curl -i -X POST http://localhost:8080/filters/findBy/page \
     -H "Content-Type: application/json" \
     -d '{
           "entity": "Producto",
           "filters": {
             "estado": "A",
             "precio": { "comparador": "GTE", "values": [100] },
             "categorias.nombre": { "comparador": "LIKE", "values": ["informát"] }
           },
           "orders": { "nombre": "ASC" },
           "first": 0,
           "pageSize": 20
         }'
```

Responde la página en el cuerpo y el total en la cabecera `rootSize`. `categorias.nombre` crea el JOIN solo.

### b) Proteger con JWT

```yaml
buho:
  seguridad:
    exigir-token: true
    jwt:
      secret: ${JWT_CLAVE}       # clave HMAC compartida con el emisor; nunca en el repositorio
```

Desde ese momento toda petición necesita `Authorization: Bearer <JWT>` (HS512 por omisión, usuario en `sub`), salvo
`/actuator/**`. En el código, `UsuarioActual.actual()` devuelve el usuario del token.

### c) Consultar otro servicio con buho-api

```java
ClienteBusquedaRemota<ProductoDto> productos = ClienteBusquedaRemota
        .para(ProductoDto.class, "Producto", "codigo", ProductoDto::getCodigo)
        .url("http://catalogo:8080")
        .build();

ProductoDto uno = productos.porClave("LAP-001");                                  // null si no existe
Map<String, ProductoDto> varios = productos.porClaves(List.of("LAP-001", "MON-002")); // lotes + caché
```

> **Seguridad.** Los endpoints leen, guardan y eliminan **cualquier** entidad JPA de la aplicación. No los publique
> sin protección: filtro JWT (con un `VerificadorAcceso` para permisos), Spring Security o solo red interna.

---

## Referencia esencial

### Endpoints

Todos son `POST` con cuerpo JSON. Ruta base `buho.path` (por omisión `/filters`).

| Endpoint | Cuerpo | Responde |
|----------|--------|----------|
| `/filters/findBy` | `BusquedaModel` | Lista (`[]` sin resultados); 409 + cabecera `error` si falla |
| `/filters/findBy/page` | `BusquedaModel` | Página + cabecera `rootSize` con el total; 409 + `error` si falla |
| `/filters/findBy/count` | `BusquedaModel` | `Long` |
| `/filters/findBy/exists` | `BusquedaModel` | `true` / `false` |
| `/filters/findBy/max` | `BusquedaModel` | Siempre `0` (no implementado) |
| `/filters/save/entiti` | `GuardarModel` (`data` como texto JSON) | `Respuesta` |
| `/filters/save/entiti/map` | `GuardarModel` (`dataMap` como objeto) | `Respuesta` |
| `/filters/eliminar/entiti` | `GuardarModel` | `Respuesta` con `estado` |

### BusquedaModel

| Campo | Descripción |
|-------|-------------|
| `entity` | Nombre de la entidad JPA (obligatorio). |
| `filters` | Campo o ruta con punto → valor (igualdad) o `WhereCondition`. Se unen con AND. |
| `orders` | Campo → `ASC` / `DESC`. |
| `columns` | Columnas del SELECT; la respuesta pasa a ser una lista de mapas. |
| `first`, `pageSize` | Desplazamiento y tamaño de página. |
| `distinct` | `true` por omisión. |
| `unicoResultado` | Devuelve un objeto en vez de una lista. |
| `functions`, `groupsBy` | Funciones SQL y GROUP BY. |
| `seek`, `cursorField`, `cursorDirection`, `cursorValue`, `cursorIdValue` | Paginación por cursor. |

### Comparadores de `WhereCondition`

`{"comparador": "...", "values": [...], "upper": true, "trim": true}`

| Comparador | SQL | | Comparador | SQL |
|------------|-----|-|------------|-----|
| `EQ` | `=` | | `IN` / `NOT_IN` | `IN (...)` / `NOT IN (...)` |
| `NE` | `<>` | | `BETWEEN` | `BETWEEN a AND b` |
| `GT` / `GTE` | `>` / `>=` | | `IS_NULL` / `IS_NOT_NULL` | `IS NULL` / `IS NOT NULL` |
| `LT` / `LTE` | `<` / `<=` | | `IS_EMPTY` / `IS_NOT_EMPTY` | colección vacía / no vacía |
| `LIKE` (`CONTAINS`) | `LIKE '%v%'` | | `NOT_LIKE` | `NOT LIKE '%v%'` |
| `STARTS_WITH` | `LIKE 'v%'` | | `ENDS_WITH` | `LIKE '%v'` |
| `OR` / `AND` | agrupan otras condiciones | | | |

- `GTE` y `LTE` son los nombres principales (también `>=` y `<=`). `GE` y `LE` se aceptan como alias **desde
  1.0.20**; en 1.0.19 y anteriores se evalúan como igualdad.
- Con `upper`/`trim` en `true` (por omisión) la columna va en `UPPER(TRIM(col))` y no usa índices; en códigos y
  estados mande `"upper": false, "trim": false`.

Tabla completa, alias, tipos, fechas, JOINs y 15 ejemplos:
[Búsqueda, filtros y paginación](https://angelnavarror.github.io/buho-api/busqueda-filtros-paginacion.html).

### Propiedades `buho.*`

| Propiedad | Por omisión | Qué hace |
|-----------|-------------|----------|
| `buho.path` | `/filters` | Ruta base de los endpoints. |
| `buho.debug` | `false` | Logs detallados. |
| `buho.cache-ttl` (o `buho.cache-ttl-millis`) | `20h` | Vigencia de la caché de metadatos de entidades. |
| `buho.cache-cleanup-interval` (o `buho.cache-cleanup-interval-millis`) | `10m` | Cada cuánto se limpia esa caché. |
| `buho.aviso-indice-millis` | `1500` | Búsqueda paginada más lenta que esto: revisa si falta un índice (PostgreSQL); `0` lo apaga. |
| `buho.seguridad.exigir-token` | `false` | Activa el filtro JWT. |
| `buho.seguridad.jwt.secret` | vacío | Clave HMAC (secreto; obligatoria con el filtro activo). |
| `buho.seguridad.jwt.codificacion-clave` | `BASE64` | `BASE64` o `TEXTO`. |
| `buho.seguridad.jwt.algoritmos` | `HS512` | `HS256`, `HS384`, `HS512`. |
| `buho.seguridad.jwt.claim-usuario` | `sub` | Claim con el usuario. |
| `buho.seguridad.rutas-publicas` | `/actuator/**` | Patrones Ant sin token. |
| `buho.seguridad.encabezado-token` | `Authorization` | Cabecera del token. |
| `buho.seguridad.prefijo-token` | `Bearer ` | Prefijo del valor; vacío = sin prefijo. |
| `buho.seguridad.encabezado-usuario` | `user` | Cabecera con el usuario del token; vacío = no se toca. |
| `buho.seguridad.campo-mensaje` | `mensaje` | Campo del JSON de error. |
| `buho.seguridad.mensaje-no-autorizado` | `No autorizado: token ausente, inválido o vencido` | Texto del 401. |

Detalle: [Configuración](https://angelnavarror.github.io/buho-api/configuracion.html).

## Documentación

| Página | Contenido |
|--------|-----------|
| [Guía rápida](https://angelnavarror.github.io/buho-api/) | Instalación y primeros pasos. |
| [Búsqueda, filtros y paginación](https://angelnavarror.github.io/buho-api/busqueda-filtros-paginacion.html) | `BusquedaModel`, comparadores, JOINs, columnas, cursor, funciones, builder Java, fechas. |
| [Guardar y eliminar](https://angelnavarror.github.io/buho-api/guardar-eliminar.html) | `GuardarModel`, validaciones, `Respuesta`. |
| [Seguridad con JWT](https://angelnavarror.github.io/buho-api/seguridad-jwt.html) | Filtro de token, `UsuarioActual`, `VerificadorAcceso`. |
| [Cliente de búsqueda remota](https://angelnavarror.github.io/buho-api/cliente-busqueda-remota.html) | `ClienteBusquedaRemota<T>`: lotes, caché, páginas. |
| [Configuración](https://angelnavarror.github.io/buho-api/configuracion.html) | Todas las propiedades y valores de Hibernate. |
| [Caché e índices](https://angelnavarror.github.io/buho-api/cache-e-indices.html) | Caché del total, aviso de índice faltante. |
| [Preguntas frecuentes](https://angelnavarror.github.io/buho-api/preguntas-frecuentes.html) | Errores 409, lentitud, `GE`/`LE`, `col_N`. |
| [Migración](https://angelnavarror.github.io/buho-api/migracion.html) | Cambios con impacto entre versiones. |

## Proyecto de ejemplo

En [examples/](examples/README.md) hay una aplicación Spring Boot mínima con buho-api lista para arrancar y probar
los endpoints.

## Arquitectura

| Paquete | Qué contiene |
|---------|--------------|
| `org.angbyte.config` | Autoconfiguración (`BuhoAutoConfiguration`) y `BuhoProperties`. |
| `org.angbyte.resources` | Controlador REST `BuhoApi`. |
| `org.angbyte.service` | `BuhoService`, inyectable en la aplicación. |
| `org.angbyte.repositories` | `BuhoPersistable` / `BuhoPersistableImpl`: arma y ejecuta la `CriteriaQuery`. |
| `org.angbyte.model` | `BusquedaModel`, `WhereCondition`, `GuardarModel`, `Respuesta`. |
| `org.angbyte.seguridad` | Filtro JWT (desde 1.0.17, apagado por omisión). |
| `org.angbyte.cliente` | `ClienteBusquedaRemota<T>` (desde 1.0.19). |
| `org.angbyte.utils` | `BuhoCache`, `AvisoIndice` y utilidades. |

## Contribuir

Issues y pull requests son bienvenidos. Lea [CONTRIBUTING.md](CONTRIBUTING.md) (cómo compilar, estilo, etiquetas) y
el [código de conducta](CODE_OF_CONDUCT.md). Para reportar una vulnerabilidad, siga [SECURITY.md](SECURITY.md): no
abra un issue público.

## Patrocinio

buho-api es software libre. Si le ahorra trabajo a usted o a su empresa, puede ayudar a mantenerlo. **Pronto habrá
GitHub Sponsors y Open Collective**; mientras tanto, estos son los niveles previstos:

| Nivel | Qué recibe |
|-------|------------|
| **Persona** | Su nombre en la lista de patrocinadores de este README. |
| **Empresa** | El logo de la empresa en este README y en la documentación. |
| **Soporte** | Soporte de integración o consultoría de pago (configuración, rendimiento, migración de endpoints propios). |

<!--
Enlaces para activar cuando existan las cuentas (y descomentar también .github/FUNDING.yml):
- GitHub Sponsors: https://github.com/sponsors/<usuario>
- Open Collective: https://opencollective.com/<proyecto>
- Contacto para Soporte: <correo-o-formulario-de-contacto>

Patrocinadores — Personas:
- <Nombre Apellido>

Patrocinadores — Empresas:
<a href="https://ejemplo.com"><img src="docs/assets/patrocinadores/empresa.png" alt="Empresa" height="48"></a>
-->

## Versiones

Última: **1.0.21** (2026-12-02). Cambios de cada versión en [CHANGELOG.md](CHANGELOG.md); cambios con impacto al
actualizar en [Migración](https://angelnavarror.github.io/buho-api/migracion.html).

## Licencia

[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).

## Autor

**Angel Navarro** — [github.com/AngelNavarroR](https://github.com/AngelNavarroR)
