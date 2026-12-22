---
title: Configuración
---

# Configuración

[Inicio](index.md) · [Búsqueda](busqueda-filtros-paginacion.md) · [Guardar y eliminar](guardar-eliminar.md) ·
[Seguridad JWT](seguridad-jwt.md) · [Cliente remoto](cliente-busqueda-remota.md) · [Caché e índices](cache-e-indices.md) ·
[Preguntas frecuentes](preguntas-frecuentes.md) · [Migración](migracion.md)

Todas las propiedades de buho-api empiezan por `buho.`. Salen de `BuhoProperties` (`buho.*`) y de
`SeguridadTokenProperties` (`buho.seguridad.*`). Ninguna es obligatoria salvo `buho.seguridad.jwt.secret` cuando se
activa el filtro de token.

## Búsquedas, caché y avisos (`buho.*`)

| Propiedad | Tipo | Por omisión | Qué hace |
|-----------|------|-------------|----------|
| `buho.path` | texto | `/filters` | Ruta base de los endpoints. Sin `/` inicial, se añade. |
| `buho.debug` | booleano | `false` | Logs detallados de peticiones y consultas. |
| `buho.cache-ttl` | duración | `20h` | Vigencia de la caché de metadatos de entidades. |
| `buho.cache-ttl-millis` | milisegundos | — | Lo mismo en milisegundos; se usa solo si `cache-ttl` no está definido. |
| `buho.cache-cleanup-interval` | duración | `10m` | Cada cuánto se limpia esa caché. |
| `buho.cache-cleanup-interval-millis` | milisegundos | — | Lo mismo en milisegundos; se usa solo si `cache-cleanup-interval` no está definido. |
| `buho.aviso-indice-millis` | milisegundos | `1500` | Una búsqueda paginada más lenta que esto revisa si le falta un índice (PostgreSQL). `0` o negativo lo apaga. |
| `buho.hibernate.ajustes` | booleano | `true` | Añade los [valores de Hibernate por omisión](#valores-de-hibernate-por-omisión). `false` los apaga (desde 1.0.22). |

## Límites de los endpoints (desde 1.0.22)

Estas propiedades acotan lo que un cliente puede pedir. Con sus valores por omisión no cambian nada: todas las
entidades se pueden leer y escribir y no hay tope de página. Un pedido fuera de los límites responde **409** (lectura)
o **403** (escritura) con el motivo en la cabecera `error`, sin llegar a la base. Ver
[Errores 409 y 403](busqueda-filtros-paginacion.md#errores-409-y-403).

| Propiedad | Tipo | Por omisión | Qué hace |
|-----------|------|-------------|----------|
| `buho.funciones-permitidas` | lista | `count, sum, avg, min, max, upper, lower, trim, length, coalesce, concat, abs, round, date_trunc, extract` | Funciones SQL que se aceptan en `functions`. |
| `buho.page-size-maximo` | entero | `0` | Tope de `pageSize`; `0` = sin tope. |
| `buho.entidades-permitidas` | lista | vacía | Entidades que se pueden leer o escribir; vacía = todas. |
| `buho.escritura.habilitada` | booleano | `true` | `false` cierra `/save/entiti`, `/save/entiti/map` y `/eliminar/entiti` (403). |

### `buho.funciones-permitidas`

En `functions`, una entrada cuya clave es distinta del valor es una llamada a función (`"sum": "cantidad"`). Su
nombre debe estar en esta lista (sin distinguir mayúsculas) y sus argumentos deben ser rutas de la entidad;
`date_trunc` y `extract` admiten además la unidad (`year`, `month`, `day`, ...) como primer argumento. Una función que
no está en la lista responde 409.

**Cuándo cambiarla.** Para usar otra función de la base (por ejemplo `string_agg` o `to_char`), escriba la lista
completa: al definirla se reemplaza el valor por omisión. Para no aceptar ninguna función, déjela vacía
(`buho.funciones-permitidas=`); las columnas con clave igual al valor siguen funcionando. Añada solo funciones que
lean datos; nunca una que escriba o llame a procedimientos.

```yaml
buho:
  funciones-permitidas: count,sum,avg,min,max,upper,lower,trim,length,coalesce,concat,abs,round,date_trunc,extract,string_agg
```

### `buho.page-size-maximo`

Con un valor mayor que 0, `findBy` y `findBy/page` exigen `pageSize` y no aceptan uno mayor (409 «pageSize
obligatorio y como maximo N»). Vale también para `unicoResultado`. No afecta a `count`, `exists` ni `max`.

**Cuándo cambiarla.** En cuanto los endpoints los use un cliente que usted no controla, para que nadie pida una tabla
entera de una vez. Elija un tope igual o mayor que la página más grande de sus pantallas. Si otro servicio lo consulta
con [`ClienteBusquedaRemota`](cliente-busqueda-remota.md), `porClaves` pide páginas del doble del lote (por omisión
lote 200, páginas de hasta 400): el tope debe ser al menos el doble del lote, o baje el lote con `.lote(...)`.

```yaml
buho:
  page-size-maximo: 500
```

### `buho.entidades-permitidas`

Lista blanca de entidades por su nombre JPA (sin distinguir mayúsculas). Se revisa la entidad de la petición y cada
entidad a la que llega una ruta con punto: con `Producto` permitida y `Categoria` no, el filtro `categoria.nombre`
responde 409. Leer una entidad no permitida responde **409**; escribirla, **403**.

**Cuándo cambiarla.** Siempre que el modelo tenga entidades que nadie debe ver por estos endpoints (usuarios,
contraseñas, auditoría, configuración). Es más seguro enumerar lo que se puede consultar que confiar en que nadie
pida lo demás.

```yaml
buho:
  entidades-permitidas: Producto,Categoria,Pedido,LineaPedido
```

### `buho.escritura.habilitada`

Con `false`, los tres endpoints de escritura responden **403** sin tocar la base. Las búsquedas siguen igual, y
`BuhoService.save(...)` y `saveAll(...)` desde Java siguen funcionando.

**Cuándo cambiarla.** Si los clientes solo consultan y la aplicación guarda por sus propios servicios. Al arrancar, la
librería avisa en el log si se declara `buho.escritura.habilitada=true` con `buho.seguridad.exigir-token=false`.

```yaml
buho:
  escritura:
    habilitada: false
```

## Filtro de token (`buho.seguridad.*`)

| Propiedad | Tipo | Por omisión | Qué hace |
|-----------|------|-------------|----------|
| `buho.seguridad.exigir-token` | booleano | `false` | `true` registra el filtro JWT. |
| `buho.seguridad.jwt.secret` | texto (secreto) | vacío | Clave HMAC. Obligatoria con el filtro activo. |
| `buho.seguridad.jwt.codificacion-clave` | `BASE64` \| `TEXTO` | `BASE64` | Cómo leer la clave. |
| `buho.seguridad.jwt.algoritmos` | lista | `HS512` | `HS256`, `HS384`, `HS512`. |
| `buho.seguridad.jwt.claim-usuario` | texto | `sub` | Claim con el usuario. |
| `buho.seguridad.rutas-publicas` | lista | `/actuator/**` | Patrones Ant sin token. Al definirla se reemplaza el valor por omisión: incluya `/actuator/**` si lo necesita. |
| `buho.seguridad.rutas-sensibles` | lista | (vacío) | Patrones Ant, sin el context-path, de rutas con datos sensibles: el log escribe el patrón y no la URI. |
| `buho.seguridad.encabezado-token` | texto | `Authorization` | Cabecera del token. |
| `buho.seguridad.prefijo-token` | texto | `Bearer ` | Prefijo del valor; vacío = sin prefijo. |
| `buho.seguridad.encabezado-usuario` | texto | `user` | Cabecera con el usuario del token; vacío = no se toca. |
| `buho.seguridad.campo-mensaje` | texto | `mensaje` | Campo del JSON de error. |
| `buho.seguridad.mensaje-no-autorizado` | texto | `No autorizado: token ausente, inválido o vencido` | Texto del 401. |
| `buho.seguridad.url-patterns` | lista | `/*` | Patrones del contenedor servlet donde se registra el filtro (desde 1.0.22). |
| `buho.seguridad.jwt.emisor` | texto | vacío | Si tiene valor, exige ese `iss` en el token (desde 1.0.22). |
| `buho.seguridad.jwt.audiencia` | texto | vacío | Si tiene valor, el `aud` del token debe incluirlo (desde 1.0.22). |

Detalle y ejemplos en [Seguridad con JWT](seguridad-jwt.md).

## Ejemplo completo

```yaml
buho:
  path: /filters
  debug: false
  cache-ttl: 20h
  cache-cleanup-interval: 10m
  aviso-indice-millis: 1500
  page-size-maximo: 500
  entidades-permitidas: Producto,Categoria,Pedido,LineaPedido
  escritura:
    habilitada: false
  seguridad:
    exigir-token: true
    jwt:
      secret: ${JWT_CLAVE}
      algoritmos: HS512
      claim-usuario: sub
      emisor: https://auth.ejemplo.com
      audiencia: catalogo
    rutas-publicas: /actuator/**,/publico/**
```

El mismo ejemplo en `application.properties`:

```properties
buho.path=/filters
buho.debug=false
buho.cache-ttl=20h
buho.cache-cleanup-interval=10m
buho.aviso-indice-millis=1500
buho.page-size-maximo=500
buho.entidades-permitidas=Producto,Categoria,Pedido,LineaPedido
buho.escritura.habilitada=false
buho.seguridad.exigir-token=true
buho.seguridad.jwt.secret=${JWT_CLAVE}
buho.seguridad.jwt.algoritmos=HS512
buho.seguridad.jwt.claim-usuario=sub
buho.seguridad.jwt.emisor=https://auth.ejemplo.com
buho.seguridad.jwt.audiencia=catalogo
buho.seguridad.rutas-publicas=/actuator/**,/publico/**
```

## Valores de Hibernate por omisión

La autoconfiguración añade estos valores de rendimiento **solo si la aplicación no los define**:

| Propiedad de Hibernate | Valor |
|------------------------|-------|
| `hibernate.jdbc.batch_size` | `50` |
| `hibernate.order_inserts` | `true` |
| `hibernate.order_updates` | `true` |
| `hibernate.generate_statistics` | `false` |
| `hibernate.default_batch_fetch_size` | `50` |
| `hibernate.query.in_clause_parameter_padding` | `true` |

Para no añadir ninguno: `buho.hibernate.ajustes=false` (desde 1.0.22). Sirve cuando la aplicación quiere los valores
de Hibernate tal cual o los fija en otro lugar.

## Reemplazar piezas

`BuhoApi`, `BuhoService`, `BuhoPersistable` y `BuhoCache` se declaran con `@ConditionalOnMissingBean`: si la
aplicación declara su propio bean de ese tipo, se usa el suyo. El filtro de token se reemplaza con un bean llamado
`tokenUsuarioFilter`.

La autoconfiguración solo se activa en aplicaciones web servlet con Spring MVC y con un `EntityManagerFactory` (JPA)
en el contexto. Desde 1.0.22 la librería no trae `application.yml` ni configuración de Jackson propia: no cambia la
configuración de la aplicación. Tampoco fija versiones de Spring, Logback ni MapStruct; los aporta la aplicación
(Spring Boot 3.3 o superior).
