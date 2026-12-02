# Cómo contribuir a buho-api

Gracias por su interés. Este documento explica cómo compilar, qué estilo seguir y cómo abrir issues y pull requests.
Al participar acepta el [código de conducta](CODE_OF_CONDUCT.md).

## Regla número uno: sin datos de clientes

buho-api es una librería genérica. En issues, pull requests, código, pruebas, comentarios y documentación **no**
incluya:

- datos reales de personas, clientes u organizaciones (nombres, documentos de identidad, correos, teléfonos);
- nombres de organizaciones, sistemas o proyectos de terceros;
- direcciones IP internas, nombres de servidores, rutas locales de su equipo;
- contraseñas, tokens, claves JWT u otros secretos (use `${JWT_CLAVE}` o un marcador similar).

Use el dominio de ejemplo de la documentación (`Producto`, `Categoria`, `Pedido`, `LineaPedido`) o datos inventados.
Un pull request con datos reales se cierra sin revisar.

## Compilar y probar

Requisitos: JDK 17 o superior y Maven 3.9+.

```bash
mvn -B verify          # compila y corre las pruebas (las mismas que corre la integración continua)
mvn -B -DskipTests package
```

Las pruebas están en `src/test/java` (JUnit 5) y no necesitan base de datos ni servicios externos.

## Estilo

- **Imite el código vecino**: capas, nombres en español, logger y forma de las clases del mismo paquete.
- Cambio mínimo que resuelva el problema; no reescriba código existente de paso.
- Comentarios y javadoc **cortos**: qué hace, en pocas líneas. La historia y los motivos largos van en el pull request.
- Sin dependencias nuevas salvo que se justifiquen en el pull request.
- Inyección por constructor en clases nuevas. Consultas parametrizadas; nunca concatene datos de entrada en JPQL/SQL.
- Si añade o cambia una propiedad `buho.*`, un endpoint o una firma pública, actualice en el mismo pull request:
  `README.md`, la página de `docs/` que corresponda y `CHANGELOG.md` (sección de la próxima versión).

## Issues

- **Error**: use la plantilla «Error» con la versión, el entorno, la petición JSON mínima y el mensaje de la cabecera
  `error` o el stacktrace.
- **Mejora**: use la plantilla «Mejora» con el caso de uso.
- **Vulnerabilidad**: no abra un issue; siga [SECURITY.md](SECURITY.md).
- Antes de abrir uno, busque si ya existe y revise las
  [preguntas frecuentes](https://angelnavarror.github.io/buho-api/preguntas-frecuentes.html).

### Etiquetas

| Etiqueta | Uso |
|----------|-----|
| `good first issue` | Tarea acotada, buena para una primera contribución. |
| `bug` | Algo no funciona como dice la documentación. |
| `mejora` | Función nueva o cambio de una existente. |
| `documentación` | README, `docs/`, javadoc o ejemplos. |

## Pull requests

1. Haga un fork y cree una rama desde `main` (`mejora/comparador-ge`, `bug/conteo-vacio`).
2. Haga el cambio con sus pruebas si toca lógica.
3. Ejecute `mvn -B verify` y compruebe que pasa.
4. Abra el pull request con la plantilla: qué cambia, cómo se probó y la lista de control.
5. Un pull request por tema; si es grande, abra antes un issue para acordar el enfoque.

## Publicación (mantenedor)

1. `mvn -B verify` en verde; versión nueva en `pom.xml`, `README.md` (instalación y versiones) y `CHANGELOG.md`.
2. Firmar y publicar en Maven Central con el perfil `release`.
3. Sincronizar el repositorio público revisando que no haya direcciones internas, rutas locales ni secretos, y crear
   el tag `vX.Y.Z` con su GitHub Release (texto de esa versión del CHANGELOG).
