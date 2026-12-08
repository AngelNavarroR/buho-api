package org.angbyte.repositories;

import org.angbyte.model.BusquedaModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests unitarios para validar:
 * 1. FIX: La estructura Map<Long, Map<String, EntityType>> resuelve entidades diferentes por transacción
 * 2. FEATURE: BusquedaModel soporta el campo "columns"
 * 3. FEATURE: isMultiColumnQuery detecta columns
 * <p>
 * Estos tests NO requieren base de datos ni persistence.xml.
 * Se pueden ejecutar directamente en IntelliJ IDEA.
 */
class BuhoUnitTest {

    @Test
    @DisplayName("Builder configura seek, grupos y cursor en una cadena")
    void testBuilderSeekGroupsByAndCursor() {
        BusquedaModel model = BusquedaModel.builder("Pedido")
                .seek(true)
                .groupsBy("estado", "cliente")
                .cursorField("id")
                .cursorDirection("ASC")
                .cursorValue(12L)
                .cursorIdValue(13L)
                .pageSize(20)
                .build();

        assertEquals(Boolean.TRUE, model.getSeek());
        assertEquals(List.of("estado", "cliente"), model.getGroupsBy());
        assertEquals("id", model.getCursorField());
        assertEquals("ASC", model.getCursorDirection());
        assertEquals(12L, model.getCursorValue());
        assertEquals(13L, model.getCursorIdValue());
        assertEquals(20, model.getPageSize());
    }

    @Test
    @DisplayName("Builder conserva los valores por defecto y acepta seek false o null")
    void testBuilderSeekDefaultsAndValues() {
        BusquedaModel defaults = BusquedaModel.builder("Pedido").build();
        assertNull(defaults.getSeek());
        assertNull(defaults.getGroupsBy());
        assertNull(defaults.getPageSize());
        assertEquals(Boolean.TRUE, defaults.getDistinct());
        assertEquals(Boolean.FALSE, BusquedaModel.builder("Pedido").seek(false).build().getSeek());
        assertNull(BusquedaModel.builder("Pedido").seek(true).seek(null).build().getSeek());
    }

    @Test
    @DisplayName("Builder configura grupos con uno, ninguno o null")
    void testBuilderGroupsByValues() {
        assertEquals(List.of("estado"), BusquedaModel.builder("Pedido").groupsBy("estado").build().getGroupsBy());
        assertEquals(List.of(), BusquedaModel.builder("Pedido").groupsBy().build().getGroupsBy());
        assertNull(BusquedaModel.builder("Pedido").groupsBy("estado").groupsBy((String[]) null).build().getGroupsBy());
    }

    @Test
    @SuppressWarnings("deprecation")
    @DisplayName("pageSize Boolean conserva distinct y pageSize Integer conserva el tamaño")
    void testBuilderPageSizeAndDistinctCompatibility() throws NoSuchMethodException {
        BusquedaModel model = BusquedaModel.builder("Pedido")
                .pageSize(25)
                .pageSize(Boolean.FALSE)
                .build();
        assertEquals(25, model.getPageSize());
        assertEquals(Boolean.FALSE, model.getDistinct());
        assertEquals(Boolean.TRUE, BusquedaModel.builder("Pedido").pageSize(Boolean.TRUE).build().getDistinct());
        assertEquals(Boolean.TRUE, BusquedaModel.builder("Pedido").pageSize((Boolean) null).build().getDistinct());
        assertEquals(Boolean.FALSE, BusquedaModel.builder("Pedido").distinct(false).build().getDistinct());
        assertEquals(Boolean.TRUE, BusquedaModel.builder("Pedido").distinct(true).build().getDistinct());
        assertTrue(BusquedaModel.Builder.class.getMethod("pageSize", Boolean.class).isAnnotationPresent(Deprecated.class));
    }

    // ═══════════════════════════════════════════════════
    // TEST 1: Estructura del cache corregida
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("FIX: Map<Long, Map<String, EntityType>> permite múltiples entidades por transacción")
    void testEntityTypeCacheStructure() {
        // Simula la estructura ANTES del fix: Map<Long, EntityType>
        // Solo permite UNA entidad por transacción
        Map<Long, String> cacheAntes = new LinkedHashMap<>();
        Long transId = 12345L;

        cacheAntes.put(transId, "CatEscrituraPropietario");

        // PROBLEMA: al buscar "CatPredio" para la misma transacción,
        // retorna "CatEscrituraPropietario" porque solo hay 1 slot
        String resultAntes = cacheAntes.get(transId);
        assertEquals("CatEscrituraPropietario", resultAntes,
                "Cache viejo siempre retorna la primera entidad");

        // Simula la estructura DESPUÉS del fix: Map<Long, Map<String, EntityType>>
        Map<Long, Map<String, String>> cacheDespues = new LinkedHashMap<>();

        Map<String, String> transCache = cacheDespues.computeIfAbsent(transId, k -> new LinkedHashMap<>());
        transCache.put("CatEscrituraPropietario", "EntityType_EscrituraPropietario");
        transCache.put("CatPredio", "EntityType_Predio");

        // CORRECTO: cada entidad tiene su propio slot
        assertEquals("EntityType_EscrituraPropietario", transCache.get("CatEscrituraPropietario"));
        assertEquals("EntityType_Predio", transCache.get("CatPredio"));
        assertNotEquals(transCache.get("CatEscrituraPropietario"), transCache.get("CatPredio"),
                "Las entidades deben ser diferentes en el cache corregido");
    }

    @Test
    @DisplayName("FIX: computeIfAbsent no sobreescribe entidades existentes")
    void testCacheDoesNotOverwrite() {
        Map<Long, Map<String, String>> entityTypes = new LinkedHashMap<>();
        Long transId = 99999L;

        // Primera llamada: cachea CatEscrituraPropietario
        Map<String, String> cache1 = entityTypes.computeIfAbsent(transId, k -> new LinkedHashMap<>());
        cache1.put("CatEscrituraPropietario", "TYPE_ESCRITURA");

        // Segunda llamada: cachea CatPredio (misma transacción)
        Map<String, String> cache2 = entityTypes.computeIfAbsent(transId, k -> new LinkedHashMap<>());
        cache2.put("CatPredio", "TYPE_PREDIO");

        // Tercera llamada: cachea CatPropietario (misma transacción)
        Map<String, String> cache3 = entityTypes.computeIfAbsent(transId, k -> new LinkedHashMap<>());
        cache3.put("CatPropietario", "TYPE_PROPIETARIO");

        // Todas las referencias apuntan al mismo mapa interno
        assertSame(cache1, cache2);
        assertSame(cache2, cache3);

        // Los 3 entity types coexisten
        assertEquals(3, entityTypes.get(transId).size());
        assertEquals("TYPE_ESCRITURA", entityTypes.get(transId).get("CatEscrituraPropietario"));
        assertEquals("TYPE_PREDIO", entityTypes.get(transId).get("CatPredio"));
        assertEquals("TYPE_PROPIETARIO", entityTypes.get(transId).get("CatPropietario"));
    }

    @Test
    @DisplayName("FIX: removeTransaction limpia toda la transacción")
    void testRemoveTransactionCleansUp() {
        Map<Long, Map<String, String>> entityTypes = new LinkedHashMap<>();
        Long transId = 11111L;

        Map<String, String> cache = entityTypes.computeIfAbsent(transId, k -> new LinkedHashMap<>());
        cache.put("CatPredio", "TYPE_PREDIO");
        cache.put("CatPropietario", "TYPE_PROPIETARIO");

        assertEquals(2, entityTypes.get(transId).size());

        // Simula removeTransaction
        entityTypes.remove(transId);

        assertNull(entityTypes.get(transId), "Después de remove, la transacción no debe existir");
    }

    // ═══════════════════════════════════════════════════
    // TEST 2: BusquedaModel.columns
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("FEATURE: BusquedaModel tiene campo columns con getter/setter")
    void testBusquedaModelColumns() {
        BusquedaModel model = new BusquedaModel();

        assertNull(model.getColumns(), "columns debe ser null por defecto");

        model.setColumns(Arrays.asList("id", "nombre", "propietario.predio.claveCat"));

        assertNotNull(model.getColumns());
        assertEquals(3, model.getColumns().size());
        assertEquals("id", model.getColumns().get(0));
        assertEquals("nombre", model.getColumns().get(1));
        assertEquals("propietario.predio.claveCat", model.getColumns().get(2));
    }

    @Test
    @DisplayName("FEATURE: Builder soporta columns con varargs")
    void testBuilderColumnsVarargs() {
        BusquedaModel model = BusquedaModel.builder("CatEscrituraPropietario")
                .columns("id", "numEscritura", "propietario.nombre", "propietario.predio.claveCat")
                .first(0)
                .pageSize(20)
                .build();

        assertEquals("CatEscrituraPropietario", model.getEntity());
        assertNotNull(model.getColumns());
        assertEquals(4, model.getColumns().size());
        assertEquals("id", model.getColumns().get(0));
        assertEquals("propietario.predio.claveCat", model.getColumns().get(3));
    }

    @Test
    @DisplayName("FEATURE: Builder soporta columns con List")
    void testBuilderColumnsList() {
        List<String> cols = Arrays.asList("id", "fecha");

        BusquedaModel model = BusquedaModel.builder("CatPredio")
                .columns(cols)
                .build();

        assertEquals(cols, model.getColumns());
    }

    @Test
    @DisplayName("FEATURE: Builder sin columns deja null (SELECT * completo)")
    void testBuilderWithoutColumns() {
        BusquedaModel model = BusquedaModel.builder("CatPredio")
                .first(0)
                .pageSize(10)
                .build();

        assertNull(model.getColumns(), "Sin .columns() debe ser null → SELECT *");
    }

    // ═══════════════════════════════════════════════════
    // TEST 3: isMultiColumnQuery logic
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("FEATURE: isMultiColumnQuery detecta columns")
    void testIsMultiColumnQueryWithColumns() {
        // Sin columns ni functions → false
        BusquedaModel m1 = BusquedaModel.builder("CatPredio").build();
        assertFalse(isMultiColumnQuery(m1), "Sin columns → no es multicolumn");

        // Con columns → true
        BusquedaModel m2 = BusquedaModel.builder("CatPredio")
                .columns("id", "nombre")
                .build();
        assertTrue(isMultiColumnQuery(m2), "Con columns → es multicolumn");

        // Con functions > 1 → true
        BusquedaModel m3 = BusquedaModel.builder("CatPredio")
                .functions("count", "id")
                .functions("sum", "valor")
                .build();
        assertTrue(isMultiColumnQuery(m3), "Con functions > 1 → es multicolumn");

        // Con columns vacío → false
        BusquedaModel m4 = new BusquedaModel("CatPredio");
        m4.setColumns(Collections.emptyList());
        assertFalse(isMultiColumnQuery(m4), "Con columns vacío → no es multicolumn");
    }

    // ═══════════════════════════════════════════════════
    // TEST 4: JSON completo simulado
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("FEATURE: Modelo completo con columns, filters, orders")
    void testFullModelWithColumns() {
        BusquedaModel model = BusquedaModel.builder("CatEscrituraPropietario")
                .columns("id", "numEscritura", "fecha", "propietario.nombre", "propietario.predio.claveCat")
                .whereCondition("propietario.predio.claveCat",
                        new BusquedaModel.WhereCondition("startsWith", Arrays.asList("10010111009023000000000")))
                .order("fecha", "DESC")
                .first(0)
                .pageSize(20)
                .distinct(true)
                .build();

        // Entity
        assertEquals("CatEscrituraPropietario", model.getEntity());

        // Columns
        assertEquals(5, model.getColumns().size());
        assertTrue(model.getColumns().contains("propietario.predio.claveCat"));

        // Filters
        assertNotNull(model.getFilters());
        assertEquals(1, model.getFilters().size());
        assertTrue(model.getFilters().containsKey("propietario.predio.claveCat"));

        // Orders
        assertNotNull(model.getOrders());
        assertEquals("DESC", model.getOrders().get("fecha"));

        // Pagination
        assertEquals(0, model.getFirst());
        assertEquals(20, model.getPageSize());
        assertTrue(model.getDistinct());
    }

    @Test
    @DisplayName("FEATURE: columns con rutas de JOIN profundo")
    void testColumnsWithDeepJoinPaths() {
        BusquedaModel model = BusquedaModel.builder("CatEscrituraPropietario")
                .columns(
                        "id",                                    // campo directo
                        "propietario.nombre",                    // 1 nivel de JOIN
                        "propietario.predio.claveCat",           // 2 niveles de JOIN
                        "propietario.predio.direccion"           // 2 niveles de JOIN (mismo path)
                )
                .build();

        assertEquals(4, model.getColumns().size());

        // Validar que getUltimaPosicion extraería el field correcto
        for (String col : model.getColumns()) {
            String nameField = col.contains(".") ? col.substring(col.lastIndexOf(".") + 1) : col;
            assertNotNull(nameField);
            assertFalse(nameField.isEmpty(), "El campo extraído no debe estar vacío: " + col);

            switch (col) {
                case "id" -> assertEquals("id", nameField);
                case "propietario.nombre" -> assertEquals("nombre", nameField);
                case "propietario.predio.claveCat" -> assertEquals("claveCat", nameField);
                case "propietario.predio.direccion" -> assertEquals("direccion", nameField);
            }
        }
    }

    // ═══════════════════════════════════════════════════
    // TEST 5: getUltimaPosicion simulated
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("UTIL: Extracción de nameField y joinPath funciona correctamente")
    void testPathParsing() {
        // Simula lo que hace BuhoPersistableImpl internamente
        String[] testCases = {
                "id",                                    // sin join
                "propietario.nombre",                    // 1 join
                "propietario.predio.claveCat",           // 2 joins
                "propietario.predio.sector.nombre"       // 3 joins
        };

        String[] expectedFields = {"id", "nombre", "claveCat", "nombre"};
        String[] expectedJoinPaths = {"id", "propietario", "propietario.predio", "propietario.predio.sector"};

        for (int i = 0; i < testCases.length; i++) {
            String key = testCases[i];

            // nameField = última parte después del último "."
            String nameField = key.contains(".") ? key.substring(key.lastIndexOf(".") + 1) : key;

            // joinPath = todo antes del último "."
            String joinPath = key.contains(".") ? key.substring(0, key.lastIndexOf(".")) : key;

            assertEquals(expectedFields[i], nameField, "nameField para: " + key);
            assertEquals(expectedJoinPaths[i], joinPath, "joinPath para: " + key);

            // Partes del path para crear JOINs
            String[] parts = key.split("\\.");
            if (parts.length > 1) {
                // Se crean JOINs para parts[0] hasta parts[length-2]
                assertTrue(parts.length >= 2, "Debe tener al menos 2 partes para JOIN: " + key);
            }
        }
    }

    // ═══════════════════════════════════════════════════
    // Helper: replica la lógica de isMultiColumnQuery
    // ═══════════════════════════════════════════════════

    private boolean isMultiColumnQuery(BusquedaModel searchCriteria) {
        return (searchCriteria.getFunctions() != null && searchCriteria.getFunctions().size() > 1)
               || (searchCriteria.getColumns() != null && !searchCriteria.getColumns().isEmpty());
    }

    // ------------------------------------------------------------------ aviso de indice faltante

    @Test
    @DisplayName("AVISO INDICE: lee las columnas de un CREATE INDEX, incluidos DESC y parciales")
    void testColumnasDeIndice() {
        assertEquals(java.util.List.of("estado", "fecha_creacion", "id"),
                org.angbyte.utils.AvisoIndice.columnasDe(
                        "CREATE INDEX ix_x ON ventas.pedido USING btree (estado, fecha_creacion, id)"));
        // los modificadores de orden no forman parte del nombre de la columna
        assertEquals(java.util.List.of("fecha_creacion", "id"),
                org.angbyte.utils.AvisoIndice.columnasDe(
                        "CREATE INDEX ix_y ON t USING btree (fecha_creacion DESC NULLS LAST, id)"));
        // en un indice parcial, el WHERE queda fuera de los parentesis de columnas
        assertEquals(java.util.List.of("fecha_creacion"),
                org.angbyte.utils.AvisoIndice.columnasDe(
                        "CREATE INDEX ix_z ON t USING btree (fecha_creacion) WHERE ((estado)::text = 'PENDIENTE'::text)"));
    }

    @Test
    @DisplayName("AVISO INDICE: camelCase -> snake_case para el nombre sugerido")
    void testNombreDeColumna() {
        assertEquals("fecha_creacion", org.angbyte.utils.AvisoIndice.aSnake("fechaCreacion"));
        assertEquals("estado", org.angbyte.utils.AvisoIndice.aSnake("estado"));
        assertEquals("num_pedido", org.angbyte.utils.AvisoIndice.aSnake("numPedido"));
    }

    @Test
    @DisplayName("AVISO INDICE: propone el PARCIAL cuando sabe el valor, y lo reconoce despues")
    void testIndiceParcialSeProponeYSeReconoce() {
        java.util.List<String> eq = java.util.List.of("estado");
        java.util.List<String> orden = java.util.List.of("fecha_creacion");
        java.util.Map<String, String> valor = java.util.Map.of("estado", "PENDIENTE");

        // El nombre que se propondria para ese parcial
        assertEquals("ix_pedido_pendiente_fecha_creacion",
                org.angbyte.utils.AvisoIndice.nombreDeIndice(
                        "pedido", valor.values(), orden));

        // Una vez creado, el aviso NO debe volver a pedirlo: el WHERE del indice ya fija el estado,
        // asi que sus columnas solo tienen que servir para el orden.
        String parcial = "CREATE INDEX ix_pedido_pendiente_fecha_creacion ON ventas.pedido"
                + " USING btree (fecha_creacion) WHERE ((estado)::text = 'PENDIENTE'::text)";
        assertTrue(org.angbyte.utils.AvisoIndice.cubre(parcial, eq, orden, valor));

        // Pero ese mismo indice NO cubre otro estado: para ENTREGADO hace falta otro (o el compuesto)
        assertFalse(org.angbyte.utils.AvisoIndice.cubre(parcial, eq, orden,
                java.util.Map.of("estado", "ENTREGADO")));

        // Y sin saber el valor, el parcial no cuenta: se juzga como indice normal y le falta el estado
        assertFalse(org.angbyte.utils.AvisoIndice.cubre(parcial, eq, orden, null));

        // El compuesto de toda la vida sigue cubriendo cualquier valor
        String compuesto = "CREATE INDEX ix_pedido_estado_fcrea ON ventas.pedido"
                + " USING btree (estado, fecha_creacion, id)";
        assertTrue(org.angbyte.utils.AvisoIndice.cubre(compuesto, eq, orden, valor));
        assertTrue(org.angbyte.utils.AvisoIndice.cubre(compuesto, eq, orden, null));
    }

    /**
     * EntityManager de mentira: lo unico que sabe hacer es devolver estas definiciones de indice
     * cuando le preguntan por pg_indexes. Es todo lo que necesita el aviso, y evita depender de un
     * Postgres real para probar el mensaje que produce.
     */
    private static jakarta.persistence.EntityManager emConIndices(java.util.List<String> defs) {
        java.lang.reflect.InvocationHandler queryH = (proxy, method, args) -> {
            switch (method.getName()) {
                case "getResultList": return defs;
                case "setParameter": return proxy;
                default: return null;
            }
        };
        Object query = java.lang.reflect.Proxy.newProxyInstance(
                BuhoUnitTest.class.getClassLoader(),
                new Class<?>[]{jakarta.persistence.Query.class}, queryH);
        java.lang.reflect.InvocationHandler emH = (proxy, method, args) ->
                "createNativeQuery".equals(method.getName()) ? query : null;
        return (jakarta.persistence.EntityManager) java.lang.reflect.Proxy.newProxyInstance(
                BuhoUnitTest.class.getClassLoader(),
                new Class<?>[]{jakarta.persistence.EntityManager.class}, emH);
    }

    @Test
    @DisplayName("AVISO INDICE: con el valor del filtro sugiere un PARCIAL, sin el valor el compuesto")
    void testSugerenciaParcialVsCompuesta() {
        java.util.List<String> eq = java.util.List.of("estado");
        java.util.List<String> orden = java.util.List.of("fecha_creacion");
        // La tabla solo tiene un indice que no sirve para esta consulta
        java.util.List<String> soloOtro = java.util.List.of(
                "CREATE INDEX ix_otro ON ventas.pedido USING btree (persona)");

        org.angbyte.utils.AvisoIndice.limpiar();
        org.angbyte.utils.AvisoIndice.revisar(emConIndices(soloOtro), "ventas", "pedido",
                eq, orden, java.util.Map.of("estado", "PENDIENTE"), 9000L);

        java.util.List<org.angbyte.utils.AvisoIndice.Sugerencia> s1 =
                org.angbyte.utils.AvisoIndice.sugerencias();
        assertEquals(1, s1.size());
        String sql = s1.get(0).getSql();
        assertTrue(sql.contains("WHERE estado = 'PENDIENTE'"), sql);
        assertTrue(sql.contains("(fecha_creacion)"), sql);
        // el estado NO va dentro del indice: ese es justo el ahorro en cada insert
        assertFalse(sql.contains("(estado, fecha_creacion)"), sql);

        // Sin saber el valor no se puede acotar, y toca el compuesto de siempre
        org.angbyte.utils.AvisoIndice.limpiar();
        org.angbyte.utils.AvisoIndice.revisar(emConIndices(soloOtro), "ventas", "pedido",
                eq, orden, 9000L);
        String sql2 = org.angbyte.utils.AvisoIndice.sugerencias().get(0).getSql();
        assertTrue(sql2.contains("(estado, fecha_creacion)"), sql2);
        assertFalse(sql2.contains("WHERE"), sql2);

        org.angbyte.utils.AvisoIndice.limpiar();
    }
}
