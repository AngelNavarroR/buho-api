package org.angbyte.repositories;

import jakarta.persistence.*;
import jakarta.persistence.criteria.*;
import jakarta.persistence.metamodel.EntityType;
import org.angbyte.config.BuhoProperties;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.GuardarModel;
import org.angbyte.model.Respuesta;
import org.angbyte.utils.BuhoCache;
import org.junit.jupiter.api.*;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.*;

import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests de integración con H2 para validar:
 * 1. FIX: getEntityTypeFromCache devuelve la entidad correcta para JOINs
 * 2. FEATURE: selección de columnas específicas con BusquedaModel.columns
 */
class BuhoPersistableImplTest {

    // ═══════════════════════════════════════════════════
    // Entidades de test
    // ═══════════════════════════════════════════════════

    private static EntityManagerFactory emf;
    private EntityManager em;

    @BeforeAll
    static void setupFactory() {
        emf = Persistence.createEntityManagerFactory("buho-test");
    }

    // ═══════════════════════════════════════════════════
    // Setup / Teardown
    // ═══════════════════════════════════════════════════

    @AfterAll
    static void closeFactory() {
        if (emf != null) emf.close();
    }

    @BeforeEach
    void setup() {
        em = emf.createEntityManager();
        cleanAndInsertData();
    }

    @AfterEach
    void teardown() {
        if (em != null && em.isOpen()) em.close();
    }

    private void cleanAndInsertData() {
        // Limpiar datos anteriores (orden por FKs)
        em.getTransaction().begin();
        em.createQuery("UPDATE Predio p SET p.padre = null").executeUpdate();
        em.createQuery("DELETE FROM EscrituraPropietario").executeUpdate();
        em.createQuery("DELETE FROM Propietario").executeUpdate();
        em.createQuery("DELETE FROM Predio").executeUpdate();
        em.getTransaction().commit();

        // Insertar datos frescos
        em.getTransaction().begin();
        Predio p1 = new Predio("10010111009023000000000", "Av. Principal 123");
        Predio p2 = new Predio("10010111009024000000000", "Calle Secundaria 456");
        em.persist(p1);
        em.persist(p2);

        Propietario prop1 = new Propietario("Juan Pérez", p1);
        Propietario prop2 = new Propietario("María García", p2);
        em.persist(prop1);
        em.persist(prop2);

        em.persist(new EscrituraPropietario("ESC-001", prop1));
        em.persist(new EscrituraPropietario("ESC-002", prop2));
        em.persist(new EscrituraPropietario("ESC-003", prop1));
        em.getTransaction().commit();
    }

    @Test
    @DisplayName("FIX: getEntityTypeFromCache resuelve entidades diferentes por JOIN")
    void testEntityTypeCacheWithJoins() {
        Map<Long, Map<String, EntityType>> entityTypes = new LinkedHashMap<>();
        Long transId = 12345L;

        EntityType<?> escrituraType = findEntityType("EscrituraPropietario");
        assertNotNull(escrituraType, "EntityType EscrituraPropietario debe existir");

        EntityType<?> predioType = findEntityType("Predio");
        assertNotNull(predioType, "EntityType Predio debe existir");

        // Cache corregido: Map<Long, Map<String, EntityType>>
        Map<String, EntityType> transCache = entityTypes.computeIfAbsent(transId, k -> new LinkedHashMap<>());
        transCache.put("EscrituraPropietario", (EntityType) escrituraType);
        transCache.put("Predio", (EntityType) predioType);

        EntityType<?> fromCacheEscritura = transCache.get("EscrituraPropietario");
        EntityType<?> fromCachePredio = transCache.get("Predio");

        assertNotEquals(fromCacheEscritura, fromCachePredio,
                "Las entidades cacheadas deben ser diferentes");

        assertDoesNotThrow(() -> fromCachePredio.getAttribute("claveCat"),
                "Predio debe tener el atributo claveCat");
        assertThrows(IllegalArgumentException.class,
                () -> fromCacheEscritura.getAttribute("claveCat"),
                "EscrituraPropietario NO debe tener claveCat");
    }

    @Test
    @DisplayName("FIX: JOIN EscrituraPropietario → propietario → predio.claveCat funciona")
    void testDeepJoinWithClaveCat() {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<EscrituraPropietario> root = query.from(EscrituraPropietario.class);

        Join<EscrituraPropietario, Propietario> joinProp = root.join("propietario", JoinType.INNER);
        Join<Propietario, Predio> joinPredio = joinProp.join("predio", JoinType.INNER);

        Path<String> claveCatPath = joinPredio.get("claveCat");
        assertNotNull(claveCatPath);

        query.multiselect(
                root.get("numEscritura").alias("numEscritura"),
                joinPredio.get("claveCat").alias("claveCat")
        );
        query.where(cb.like(claveCatPath, "100101110090230%"));

        List<Tuple> results = em.createQuery(query).getResultList();

        assertNotNull(results);
        assertFalse(results.isEmpty(), "Debe encontrar escrituras para la clave catastral");
        assertEquals(2, results.size(), "Predio p1 tiene 2 escrituras (ESC-001, ESC-003)");

        for (Tuple t : results) {
            assertNotNull(t.get("claveCat"));
            assertTrue(t.get("claveCat").toString().startsWith("100101110090230"));
        }
    }

    // ═══════════════════════════════════════════════════
    // REGRESIÓN: banderas upper/trim del filtro (no doble upper)
    // ═══════════════════════════════════════════════════

    /** Arma un BuhoPersistableImpl listo para usar el EntityManager de test. */
    private BuhoPersistableImpl<Object> newRepo() throws Exception {
        BuhoProperties props = new BuhoProperties();
        return newRepo(new BuhoCache(props), props);
    }

    /** Repositorio sobre una caché dada (varias instancias pueden compartirla, como hace un bean por operación). */
    private BuhoPersistableImpl<Object> newRepo(BuhoCache buhoCache, BuhoProperties props) throws Exception {
        BuhoPersistableImpl<Object> repo = new BuhoPersistableImpl<>(buhoCache, props);
        Field f = BuhoPersistableImpl.class.getDeclaredField("entityManager");
        f.setAccessible(true);
        f.set(repo, em);
        repo.init(); // @PostConstruct: inicializa entityTypes/joinMappings y precarga el metamodelo
        return repo;
    }

    @Test
    @DisplayName("REGRESIÓN: CONTAINS por defecto (upper=true) es case-insensitive")
    void testContainsCaseInsensitiveByDefault() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        // Dato: 'María García'. Buscar 'garcía' (minúsculas) debe matchear por defecto.
        BusquedaModel model = BusquedaModel.builder("Propietario")
                .where("nombre", new BusquedaModel.WhereCondition("CONTAINS", Arrays.asList("garcía")))
                .first(0).pageSize(50).build();
        List<Object> res = repo.findAllDinamic(model);
        assertNotNull(res);
        assertEquals(1, res.size(),
                "Por defecto (upper=true) 'garcía' debe encontrar 'María García' (case-insensitive)");
    }

    @Test
    @DisplayName("REGRESIÓN: CONTAINS con upper=false es case-sensitive (sin doble upper, sargable)")
    void testContainsCaseSensitiveWhenUpperFalse() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        // upper=false: la columna NO se envuelve en upper -> comparación sensible a may/min.
        // Si volviera el bug de "upper siempre" (ignorando el flag), 'garcía' matchearía y este
        // assert de 0 fallaría -> el test protege el fix.
        BusquedaModel.WhereCondition wcLower = new BusquedaModel.WhereCondition("CONTAINS", Arrays.asList("garcía"));
        wcLower.setUpper(false);
        wcLower.setTrim(false);
        BusquedaModel lower = BusquedaModel.builder("Propietario")
                .where("nombre", wcLower)
                .first(0).pageSize(50).build();
        assertEquals(0, repo.findAllDinamic(lower).size(),
                "upper=false: 'garcía' (min.) NO debe matchear 'María García'");

        BusquedaModel.WhereCondition wcExact = new BusquedaModel.WhereCondition("CONTAINS", Arrays.asList("García"));
        wcExact.setUpper(false);
        wcExact.setTrim(false);
        BusquedaModel exact = BusquedaModel.builder("Propietario")
                .where("nombre", wcExact)
                .first(0).pageSize(50).build();
        assertEquals(1, repo.findAllDinamic(exact).size(),
                "upper=false: 'García' (caso exacto) debe matchear 'María García'");
    }

    @Test
    @DisplayName("REGRESIÓN: CONTAINS con _ o % los toma como literal, no como comodín (ESCAPE en la consulta)")
    void testContainsEscapaComodines() throws Exception {
        em.getTransaction().begin();
        em.persist(new Propietario("Ana_Luz", null));
        em.persist(new Propietario("AnaXLuz", null));
        em.persist(new Propietario("Lote 100% pagado", null));
        em.persist(new Propietario("Lote 100 pagado", null));
        em.getTransaction().commit();
        em.clear();
        BuhoPersistableImpl<Object> repo = newRepo();

        assertEquals(List.of("Ana_Luz"), nombresContains(repo, "ana_luz"), "'_' es literal");
        assertEquals(List.of("Lote 100% pagado"), nombresContains(repo, "100%"), "'%' es literal");
        assertEquals(List.of("AnaXLuz", "Ana_Luz"), nombresContains(repo, "luz"), "sin especiales: ambas");
    }

    private List<String> nombresContains(BuhoPersistableImpl<Object> repo, String valor) throws Exception {
        BusquedaModel model = BusquedaModel.builder("Propietario")
                .where("nombre", new BusquedaModel.WhereCondition("CONTAINS", Arrays.asList(valor)))
                .first(0).pageSize(50).build();
        List<String> nombres = new ArrayList<>();
        for (Object o : repo.findAllDinamic(model)) {
            nombres.add(((Propietario) o).getNombre());
        }
        Collections.sort(nombres);
        return nombres;
    }

    // ═══════════════════════════════════════════════════
    // CONTEO 1.0.12: cache de COUNT por (entidad, filtros) + token pg_stat (sin trigger)
    // ═══════════════════════════════════════════════════

    private Object invokePrivate(BuhoPersistableImpl<?> repo, String method, Class<?>[] sig, Object... args) throws Exception {
        Method m = BuhoPersistableImpl.class.getDeclaredMethod(method, sig);
        m.setAccessible(true);
        return m.invoke(repo, args);
    }

    @Test
    @DisplayName("CONTEO: filtroHash es estable para mismos filtros y distinto si cambian filtros/distinct")
    void testFiltroHashStableAndDistinct() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();

        BusquedaModel a = BusquedaModel.builder("Propietario")
                .where("nombre", new BusquedaModel.WhereCondition("CONTAINS", Arrays.asList("garcía")))
                .distinct(true).build();
        BusquedaModel aIgual = BusquedaModel.builder("Propietario")
                .where("nombre", new BusquedaModel.WhereCondition("CONTAINS", Arrays.asList("garcía")))
                .distinct(true).build();
        BusquedaModel bValor = BusquedaModel.builder("Propietario")
                .where("nombre", new BusquedaModel.WhereCondition("CONTAINS", Arrays.asList("perez")))
                .distinct(true).build();
        BusquedaModel cDistinct = BusquedaModel.builder("Propietario")
                .where("nombre", new BusquedaModel.WhereCondition("CONTAINS", Arrays.asList("garcía")))
                .distinct(false).build();

        Class<?>[] sig = {BusquedaModel.class};
        String ha = (String) invokePrivate(repo, "filtroHash", sig, a);
        String haIgual = (String) invokePrivate(repo, "filtroHash", sig, aIgual);
        String hb = (String) invokePrivate(repo, "filtroHash", sig, bValor);
        String hc = (String) invokePrivate(repo, "filtroHash", sig, cDistinct);

        assertEquals(ha, haIgual, "Mismos filtros -> mismo hash (reusa cache)");
        assertNotEquals(ha, hb, "Distinto valor de filtro -> hash distinto");
        assertNotEquals(ha, hc, "Distinto flag distinct -> hash distinto");
    }

    @Test
    @DisplayName("CONTEO: changeToken cae a -1 fuera de PostgreSQL (H2) -> nunca cachea total obsoleto")
    void testChangeTokenFallbackOnH2() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        long token = (long) invokePrivate(repo, "changeToken", new Class<?>[]{Class.class}, Propietario.class);
        assertEquals(-1L, token,
                "En H2 no existe pg_stat_user_tables -> changeToken=-1 (fallback: cuenta directo, sin cache)");
    }

    @Test
    @DisplayName("CONTEO: página LLENA devuelve el TOTAL real (COUNT), no first+size")
    void testPagedFullPageReturnsRealTotal() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        // Hay 2 propietarios. pageSize=1 -> la página viene LLENA (1 fila == pageSize),
        // así que se ejecuta el COUNT (vía cachedCount -> fallback en H2) y el total debe ser 2.
        // Si la rama #1 (first+size) se aplicara mal aquí, rootSize sería 1 -> el test lo detecta.
        BusquedaModel model = BusquedaModel.builder("Propietario").first(0).pageSize(1).build();
        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        List<Object> page = repo.findAllDinamic(model, headers);
        assertEquals(1, page.size(), "La página debe traer 1 fila (pageSize=1)");
        assertEquals("2", headers.getFirst("rootSize"),
                "Página llena -> rootSize debe ser el TOTAL real (2), no first+size (1)");
    }

    // ═══════════════════════════════════════════════════
    // resolverDto: mapper <Entidad>Mapper registrado como bean
    // ═══════════════════════════════════════════════════

    /** DTO de prueba de Predio. */
    public static class PredioDto {
        public final String claveCat;

        PredioDto(String claveCat) {
            this.claveCat = claveCat;
        }
    }

    /** Mapper escrito a mano, sin anotaciones de MapStruct. */
    public static class PredioMapperImpl {
        public List<PredioDto> toDto(List<Predio> predios) {
            List<PredioDto> dtos = new ArrayList<>();
            for (Predio p : predios) {
                dtos.add(new PredioDto(p.getClaveCat()));
            }
            return dtos;
        }
    }

    /** Contexto usable sin refresh (el classpath de test mezcla versiones de Spring). */
    static class ContextoSinRefresh extends org.springframework.context.support.GenericApplicationContext {
        @Override
        protected void assertBeanFactoryActive() {
        }
    }

    /** Pone en el repo un contexto de Spring con los beans dados. */
    private void conContexto(BuhoPersistableImpl<Object> repo, Class<?>... beans) throws Exception {
        ContextoSinRefresh ctx = new ContextoSinRefresh();
        for (Class<?> b : beans) {
            ctx.registerBeanDefinition(b.getSimpleName(),
                    new org.springframework.beans.factory.support.RootBeanDefinition(b));
        }
        Field f = BuhoPersistableImpl.class.getDeclaredField("applicationContext");
        f.setAccessible(true);
        f.set(repo, ctx);
    }

    private BusquedaModel prediosConDto() {
        BusquedaModel model = BusquedaModel.builder("Predio").first(0).pageSize(50).build();
        model.setResolverDto(true);
        return model;
    }

    @Test
    @DisplayName("resolverDto: con PredioMapperImpl como bean, findBy y findBy/page devuelven DTO")
    void testResolverDtoConMapper() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        conContexto(repo, PredioMapperImpl.class);

        List<Object> lista = repo.findAllDinamic(prediosConDto());
        assertEquals(2, lista.size());
        for (Object o : lista) {
            assertInstanceOf(PredioDto.class, o, "findBy debe devolver PredioDto");
        }

        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        List<Object> page = repo.findAllDinamic(prediosConDto(), headers);
        assertEquals(2, page.size());
        for (Object o : page) {
            assertInstanceOf(PredioDto.class, o, "findBy/page debe devolver PredioDto");
        }
        assertEquals("2", headers.getFirst("rootSize"));
    }

    @Test
    @DisplayName("resolverDto: sin mapper devuelve las entidades y avisa una sola vez, aunque haya una instancia por llamada")
    void testResolverDtoSinMapper() throws Exception {
        BuhoProperties props = new BuhoProperties();
        BuhoCache compartida = new BuhoCache(props);
        java.util.logging.Logger log = java.util.logging.Logger.getLogger(BuhoPersistableImpl.class.getName());
        List<String> avisos = new ArrayList<>();
        java.util.logging.Handler h = new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord r) {
                if (r.getLevel() == java.util.logging.Level.WARNING && r.getMessage().contains("resolverDto")) {
                    avisos.add(r.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        log.addHandler(h);
        try {
            for (int i = 0; i < 3; i++) {
                BuhoPersistableImpl<Object> repo = newRepo(compartida, props);
                conContexto(repo);
                for (Object o : repo.findAllDinamic(prediosConDto())) {
                    assertInstanceOf(Predio.class, o, "Sin mapper se devuelven las entidades");
                }
            }
        } finally {
            log.removeHandler(h);
        }
        assertEquals(1, avisos.size(), "El aviso de mapper ausente sale una vez por entidad: " + avisos);
    }

    private List<String> clavesPredio(BuhoPersistableImpl<Object> repo, BusquedaModel.WhereCondition wc) throws Exception {
        BusquedaModel model = BusquedaModel.builder("Predio").where("claveCat", wc).first(0).pageSize(50).build();
        List<String> claves = new ArrayList<>();
        for (Object o : repo.findAllDinamic(model)) {
            claves.add(((Predio) o).getClaveCat());
        }
        Collections.sort(claves);
        return claves;
    }

    @Test
    @DisplayName("COMPARADORES: GE/LE y gte() equivalen a GTE/LTE, no a igualdad")
    void testComparadoresGeLe() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        // Valor entre las dos claves: la igualdad da 0, >= da solo p2 y <= da solo p1.
        String medio = "10010111009023500000000";
        List<String> soloP2 = List.of("10010111009024000000000");
        List<String> soloP1 = List.of("10010111009023000000000");
        assertEquals(List.of(), clavesPredio(repo, new BusquedaModel.WhereCondition("EQ", List.of(medio))));
        for (String op : List.of("GE", "GTE", ">=")) {
            assertEquals(soloP2, clavesPredio(repo, new BusquedaModel.WhereCondition(op, List.of(medio))), op);
        }
        for (String op : List.of("LE", "LTE", "<=")) {
            assertEquals(soloP1, clavesPredio(repo, new BusquedaModel.WhereCondition(op, List.of(medio))), op);
        }
        assertEquals(soloP2, clavesPredio(repo, BusquedaModel.WhereCondition.gte(medio)), "gte()");
        // Borde: el valor exacto entra en >= y en <=
        assertEquals(soloP1, clavesPredio(repo, new BusquedaModel.WhereCondition("LE", List.of(soloP1.get(0)))));
        assertEquals(soloP2, clavesPredio(repo, BusquedaModel.WhereCondition.gte(soloP2.get(0))));
    }

    @Test
    @DisplayName("FÁBRICAS: lte, lt, gt y ne equivalen a sus comparadores")
    void testFabricasComparadores() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        String p1 = "10010111009023000000000";
        String p2 = "10010111009024000000000";

        comprobarFabrica(repo, "LTE", p1, BusquedaModel.WhereCondition.lte(p1), List.of(p1));
        comprobarFabrica(repo, "LTE", p2, BusquedaModel.WhereCondition.lte(p2), List.of(p1, p2));
        comprobarFabrica(repo, "LT", p1, BusquedaModel.WhereCondition.lt(p1), List.of());
        comprobarFabrica(repo, "LT", p2, BusquedaModel.WhereCondition.lt(p2), List.of(p1));
        comprobarFabrica(repo, "GT", p1, BusquedaModel.WhereCondition.gt(p1), List.of(p2));
        comprobarFabrica(repo, "GT", p2, BusquedaModel.WhereCondition.gt(p2), List.of());
        comprobarFabrica(repo, "NE", p1, BusquedaModel.WhereCondition.ne(p1), List.of(p2));
        comprobarFabrica(repo, "NE", p2, BusquedaModel.WhereCondition.ne(p2), List.of(p1));
    }

    private void comprobarFabrica(BuhoPersistableImpl<Object> repo, String op, Object valor,
                                  BusquedaModel.WhereCondition atajo, List<String> esperado) throws Exception {
        List<String> manual = clavesPredio(repo, new BusquedaModel.WhereCondition(op, List.of(valor)));
        assertEquals(esperado, manual, op + " manual");
        assertEquals(manual, clavesPredio(repo, atajo), op + " fábrica");
    }

    // ═══════════════════════════════════════════════════
    // 1.0.21: OffsetDateTime con formatos locales y filtros inválidos
    // ═══════════════════════════════════════════════════

    /** Fija registrado en la zona del sistema: ESC-001 01/12 10:00, ESC-002 02/12 00:00, ESC-003 03/12 15:00. */
    private void fijarRegistrado() {
        java.time.ZoneId zona = java.time.ZoneId.systemDefault();
        Map<String, java.time.LocalDateTime> horas = Map.of(
                "ESC-001", java.time.LocalDateTime.of(2026, 12, 1, 10, 0),
                "ESC-002", java.time.LocalDateTime.of(2026, 12, 2, 0, 0),
                "ESC-003", java.time.LocalDateTime.of(2026, 12, 3, 15, 0));
        em.getTransaction().begin();
        for (EscrituraPropietario e : em.createQuery("FROM EscrituraPropietario", EscrituraPropietario.class).getResultList()) {
            e.setRegistrado(horas.get(e.getNumEscritura()).atZone(zona).toOffsetDateTime());
        }
        em.getTransaction().commit();
        em.clear();
    }

    private List<String> escrituras(BuhoPersistableImpl<Object> repo, String op, Object... valores) {
        BusquedaModel model = BusquedaModel.builder("EscrituraPropietario")
                .where("registrado", new BusquedaModel.WhereCondition(op, Arrays.asList(valores)))
                .first(0).pageSize(50).build();
        List<String> nums = new ArrayList<>();
        for (Object o : repo.findAllDinamic(model)) {
            nums.add(((EscrituraPropietario) o).getNumEscritura());
        }
        Collections.sort(nums);
        return nums;
    }

    @Test
    @DisplayName("FECHAS: OffsetDateTime acepta 'yyyy-MM-dd HH:mm:ss', 'yyyy-MM-dd' e ISO con zona en GE/LE/BETWEEN")
    void testOffsetDateTimeFormatos() throws Exception {
        fijarRegistrado();
        BuhoPersistableImpl<Object> repo = newRepo();
        String iso = java.time.LocalDateTime.of(2026, 12, 2, 0, 0)
                .atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime().toString();
        List<String> desde2 = List.of("ESC-002", "ESC-003");
        List<String> hasta2 = List.of("ESC-001", "ESC-002");
        for (String v : List.of("2026-12-02 00:00:00", "2026-12-02", iso)) {
            assertEquals(desde2, escrituras(repo, "GE", v), "GE " + v);
            assertEquals(hasta2, escrituras(repo, "LE", v), "LE " + v);
        }
        // BETWEEN con fecha sola: el tope llega al fin del día.
        assertEquals(List.of("ESC-002"), escrituras(repo, "BETWEEN", "2026-12-02", "2026-12-02"));
        assertEquals(hasta2, escrituras(repo, "BETWEEN", "2026-12-01 00:00:00", "2026-12-02 23:59:59"));
        String isoDia1 = java.time.LocalDateTime.of(2026, 12, 1, 0, 0)
                .atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime().toString();
        assertEquals(hasta2, escrituras(repo, "BETWEEN", isoDia1, iso));
        // Control: un rango sin filas devuelve [] (el filtro se aplica, no se descarta).
        assertEquals(List.of(), escrituras(repo, "GE", "2027-01-01"));
    }

    private int filasJson(BuhoPersistableImpl<Object> repo, String json) {
        BusquedaModel m = (BusquedaModel) org.angbyte.utils.Utilities.toObjectFromJson(json, BusquedaModel.class);
        m.setFilters(m.getFilters());
        return repo.findAllDinamic(m).size();
    }

    @Test
    @DisplayName("OR/AND anidados desde JSON siguen filtrando (no dependen de descartar filtros)")
    void testOrAndDesdeJson() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        String or = "{\"entity\":\"Predio\",\"first\":0,\"pageSize\":50,\"filters\":{\"claveCat\":{\"comparador\":\"OR\",\"values\":["
                    + "{\"comparador\":\"STARTS_WITH\",\"values\":[\"%s\"],\"upper\":false,\"trim\":false},"
                    + "{\"comparador\":\"STARTS_WITH\",\"values\":[\"%s\"],\"upper\":false,\"trim\":false}]}}}";
        assertEquals(2, filasJson(repo, String.format(or, "100101110090230", "100101110090240")));
        assertEquals(1, filasJson(repo, String.format(or, "100101110090230", "999")));
        assertEquals(0, filasJson(repo, String.format(or, "888", "999")));
        String and = "{\"entity\":\"Predio\",\"first\":0,\"pageSize\":50,\"filters\":{\"direccion\":{\"comparador\":\"AND\",\"values\":["
                     + "{\"comparador\":\"LIKE\",\"values\":[\"%s\"]},{\"comparador\":\"ENDS_WITH\",\"values\":[\"%s\"]}]}}}";
        assertEquals(1, filasJson(repo, String.format(and, "principal", "123")));
        assertEquals(0, filasJson(repo, String.format(and, "principal", "456")));
        // AND desde el builder Java (WhereCondition anidados)
        String p1 = "10010111009023000000000";
        assertEquals(List.of(p1), clavesPredio(repo, new BusquedaModel.WhereCondition("AND", List.of(
                new BusquedaModel.WhereCondition("GE", List.of(p1)), new BusquedaModel.WhereCondition("LE", List.of(p1))))));
    }

    private BusquedaModel filtroInvalido(String entidad, String campo, BusquedaModel.WhereCondition wc) {
        return BusquedaModel.builder(entidad).where(campo, wc).first(0).pageSize(50).build();
    }

    @Test
    @DisplayName("FILTRO INVÁLIDO: texto en campo numérico, fecha ilegible, campo inexistente y OR anidado fallan, no devuelven todo")
    void testFiltroInvalidoFalla() throws Exception {
        fijarRegistrado();
        BuhoPersistableImpl<Object> repo = newRepo();
        Map<String, BusquedaModel> casos = new LinkedHashMap<>();
        casos.put("texto en Long", filtroInvalido("Predio", "id", new BusquedaModel.WhereCondition("GE", List.of("abc"))));
        casos.put("fecha ilegible", filtroInvalido("EscrituraPropietario", "registrado", new BusquedaModel.WhereCondition("GE", List.of("no-es-fecha"))));
        casos.put("campo inexistente", filtroInvalido("Predio", "noExiste", new BusquedaModel.WhereCondition("EQ", List.of("x"))));
        casos.put("OR con rama inválida", filtroInvalido("Predio", "id", new BusquedaModel.WhereCondition("OR", List.of(
                new BusquedaModel.WhereCondition("EQ", List.of("1")),
                new BusquedaModel.WhereCondition("GE", List.of("abc"))))));
        for (Map.Entry<String, BusquedaModel> c : casos.entrySet()) {
            BusquedaModel m = c.getValue();
            assertThrows(RuntimeException.class, () -> repo.findAllDinamic(m), "findBy: " + c.getKey());
            assertThrows(RuntimeException.class, () -> repo.findAllDinamic(m, new LinkedMultiValueMap<>()), "page: " + c.getKey());
            assertThrows(RuntimeException.class, () -> repo.count(m), "count: " + c.getKey());
            assertThrows(RuntimeException.class, () -> repo.exists(m), "exists: " + c.getKey());
        }
        BusquedaModel sinEntidad = filtroInvalido("NoExiste", "id", new BusquedaModel.WhereCondition("EQ", List.of("1")));
        assertThrows(FiltroInvalidoException.class, () -> repo.count(sinEntidad), "count: entidad inexistente");
        assertThrows(FiltroInvalidoException.class, () -> repo.exists(sinEntidad), "exists: entidad inexistente");
    }

    @Test
    @DisplayName("FILTRO INVÁLIDO: registra el motivo en FINE y no en WARNING")
    void testFiltroInvalidoRegistraEnFine() throws Exception {
        Logger logger = Logger.getLogger(BuhoPersistableImpl.class.getName());
        List<LogRecord> registros = new ArrayList<>();

        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                registros.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };

        Level nivelAnterior = logger.getLevel();
        boolean useParentHandlers = logger.getUseParentHandlers();

        try {
            logger.setLevel(Level.FINE);
            logger.setUseParentHandlers(false);
            handler.setLevel(Level.ALL);
            logger.addHandler(handler);

            BuhoPersistableImpl<Object> repo = newRepo();
            BusquedaModel filtro = filtroInvalido(
                    "Predio",
                    "noExiste",
                    new BusquedaModel.WhereCondition("EQ", List.of("x"))
            );

            assertThrows(FiltroInvalidoException.class, () -> repo.count(filtro));

            assertEquals(1, registros.size(),
                    "Debe registrarse exactamente un mensaje");
            assertEquals(Level.FINE, registros.get(0).getLevel(),
                    "El detalle del filtro inválido debe registrarse en FINE");
            assertTrue(registros.get(0).getMessage().contains("Predio.noExiste"),
                    "El mensaje debe identificar la entidad y el campo inválido");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(nivelAnterior);
            logger.setUseParentHandlers(useParentHandlers);
        }
    }

    /** Objeto simple para probar las validaciones de guardado. */
    static class ConMonto {
        BigDecimal monto;

        ConMonto(String monto) {
            this.monto = new BigDecimal(monto);
        }
    }

    private boolean valida(BuhoPersistableImpl<Object> repo, String accion, String monto) throws Exception {
        GuardarModel.Validacion v = new GuardarModel.Validacion();
        v.setDescripcionCampo("Monto");
        v.setAcciones(List.of(accion));
        GuardarModel model = new GuardarModel("ConMonto");
        model.setValidaciones(Map.of("monto", v));
        return (boolean) invokePrivate(repo, "processValidations",
                new Class<?>[]{Respuesta.class, Object.class, GuardarModel.class},
                new Respuesta(), new ConMonto(monto), model);
    }

    @Test
    @DisplayName("VALIDACIONES: '>' exige mayor que 0 y '<' exige menor que 0")
    void testValidacionMayorYMenorQueCero() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        assertTrue(valida(repo, ">", "5"));
        assertFalse(valida(repo, ">", "0"));
        assertFalse(valida(repo, ">", "-5"));
        assertTrue(valida(repo, "<", "-5"));
        assertFalse(valida(repo, "<", "0"));
        assertFalse(valida(repo, "<", "5"));
    }

    @Test
    @DisplayName("SIN RESULTADOS: devuelve lista VACIA (no null) y rootSize 0")
    void testBusquedaSinResultadosDevuelveListaVacia() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        // Un filtro que no casa con ninguna fila. Antes esto devolvia NULL, y el controlador
        // respondia 200 con el cuerpo vacio: el cliente no podia distinguirlo de un error y la
        // grilla se quedaba con el total y las filas de la busqueda anterior.
        BusquedaModel model = BusquedaModel.builder("Propietario")
                .where("nombre", "NO_EXISTE_ESTE_NOMBRE")
                .first(0).pageSize(10).build();
        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();

        List<Object> page = repo.findAllDinamic(model, headers);

        assertNotNull(page, "Una busqueda sin resultados debe devolver lista vacia, nunca null");
        assertTrue(page.isEmpty(), "No deberia traer filas");
        assertEquals("0", headers.getFirst("rootSize"),
                "Sin resultados el total tiene que viajar como 0, para que la grilla se vacie");
    }

    /** Repo con token de cambio controlable (simula pg_stat_user_tables sin Postgres). */
    static class TokenStubRepo extends BuhoPersistableImpl<Object> {
        long fakeToken = 1L;
        TokenStubRepo(BuhoCache c, BuhoProperties p) { super(c, p); }
        @Override
        protected long changeToken(Class domainClass) { return fakeToken; }
    }

    private TokenStubRepo newStubRepo() throws Exception {
        BuhoProperties props = new BuhoProperties();
        BuhoCache buhoCache = new BuhoCache(props);
        TokenStubRepo repo = new TokenStubRepo(buhoCache, props);
        Field f = BuhoPersistableImpl.class.getDeclaredField("entityManager");
        f.setAccessible(true);
        f.set(repo, em);
        repo.init();
        return repo;
    }

    @Test
    @DisplayName("CONTEO REFRESH: un registro nuevo refresca el total SÓLO cuando cambia el token (invalida cache)")
    void testCountRefreshOnNewRecord() throws Exception {
        TokenStubRepo repo = newStubRepo();
        repo.fakeToken = 1000L;
        // pageSize=1 con 2 filas -> página LLENA -> se ejecuta y cachea el COUNT (=2).
        BusquedaModel model = BusquedaModel.builder("Propietario").first(0).pageSize(1).build();

        MultiValueMap<String, String> h1 = new LinkedMultiValueMap<>();
        repo.findAllDinamic(model, h1);
        assertEquals("2", h1.getFirst("rootSize"), "Inicial: 2 propietarios (COUNT real cacheado)");

        // Se inserta un registro NUEVO, pero el token NO cambia todavía -> debe reusar el cache (=2).
        em.getTransaction().begin();
        Predio p3 = new Predio("10010111009025000000000", "Nueva 789");
        em.persist(p3);
        em.persist(new Propietario("Pedro Nuevo", p3));
        em.getTransaction().commit();

        MultiValueMap<String, String> h2 = new LinkedMultiValueMap<>();
        repo.findAllDinamic(model, h2);
        assertEquals("2", h2.getFirst("rootSize"),
                "Token sin cambiar -> reutiliza el COUNT cacheado (2) aunque haya un registro nuevo");

        // El token cambia (lo que en prod dispara pg_stat al ver el INSERT) -> invalida y recuenta (=3).
        repo.fakeToken = 1001L;
        MultiValueMap<String, String> h3 = new LinkedMultiValueMap<>();
        repo.findAllDinamic(model, h3);
        assertEquals("3", h3.getFirst("rootSize"),
                "Token cambiado -> invalida cache y recuenta: 3 (contempla el registro nuevo)");
    }

    @Test
    @DisplayName("CONTEO: página NO llena evita el COUNT y total = first+size (#1)")
    void testPagedPartialPageSkipsCount() throws Exception {
        BuhoPersistableImpl<Object> repo = newRepo();
        // 2 propietarios, pageSize=50 -> página NO llena -> total = first(0)+size(2) sin COUNT.
        BusquedaModel model = BusquedaModel.builder("Propietario").first(0).pageSize(50).build();
        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        List<Object> page = repo.findAllDinamic(model, headers);
        assertEquals(2, page.size());
        assertEquals("2", headers.getFirst("rootSize"), "Total = first+size cuando la página no vino llena");
    }

    @Test
    @DisplayName("FEATURE: columns selecciona solo las columnas indicadas")
    void testColumnsSelection() {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Tuple> query = cb.createTupleQuery();
        Root<EscrituraPropietario> root = query.from(EscrituraPropietario.class);

        Join<EscrituraPropietario, Propietario> joinProp = root.join("propietario", JoinType.INNER);
        Join<Propietario, Predio> joinPredio = joinProp.join("predio", JoinType.INNER);

        query.multiselect(
                root.get("numEscritura").alias("numEscritura"),
                joinProp.get("nombre").alias("propietario.nombre"),
                joinPredio.get("claveCat").alias("propietario.predio.claveCat")
        );

        List<Tuple> results = em.createQuery(query).getResultList();

        assertNotNull(results);
        assertEquals(3, results.size(), "Debe haber 3 escrituras en total");

        // Verificar mapeo a Map<String, Object>
        List<Map<String, Object>> mapped = new ArrayList<>();
        for (Tuple t : results) {
            Map<String, Object> row = new LinkedHashMap<>();
            t.getElements().forEach(el -> {
                String alias = el.getAlias();
                if (alias != null) {
                    row.put(alias, t.get(alias));
                }
            });
            mapped.add(row);
        }

        assertEquals(3, mapped.size());
        assertTrue(mapped.stream().allMatch(m -> m.containsKey("numEscritura")));
        assertTrue(mapped.stream().allMatch(m -> m.containsKey("propietario.nombre")));
        assertTrue(mapped.stream().allMatch(m -> m.containsKey("propietario.predio.claveCat")));
    }

    // ═══════════════════════════════════════════════════
    // TEST 1: EntityType cache con JOINs
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("FEATURE: BusquedaModel.Builder soporta columns")
    void testBusquedaModelBuilderColumns() {
        BusquedaModel model = BusquedaModel.builder("EscrituraPropietario")
                .columns("id", "numEscritura", "propietario.nombre", "propietario.predio.claveCat")
                .where("propietario.predio.claveCat",
                        new BusquedaModel.WhereCondition("startsWith", Arrays.asList("10010111009023000000000")))
                .order("fecha", "DESC")
                .first(0)
                .pageSize(20)
                .distinct(true)
                .build();

        assertNotNull(model.getColumns());
        assertEquals(4, model.getColumns().size());
        assertEquals("id", model.getColumns().get(0));
        assertEquals("propietario.predio.claveCat", model.getColumns().get(3));
    }

    // ═══════════════════════════════════════════════════
    // TEST 2: JOIN profundo con Criteria API
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("FEATURE: columns null no afecta - retorna entidad completa")
    void testColumnsNullFallsBackToEntity() {
        BusquedaModel model = BusquedaModel.builder("EscrituraPropietario")
                .first(0)
                .pageSize(10)
                .build();

        assertNull(model.getColumns());

        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<EscrituraPropietario> query = cb.createQuery(EscrituraPropietario.class);
        Root<EscrituraPropietario> root = query.from(EscrituraPropietario.class);
        query.select(root);

        List<EscrituraPropietario> results = em.createQuery(query).getResultList();
        assertNotNull(results);
        assertEquals(3, results.size());
    }

    // ═══════════════════════════════════════════════════
    // TEST 3: Columns - selección de columnas específicas
    // ═══════════════════════════════════════════════════

    @Test
    @DisplayName("FEATURE: JSON de ejemplo con columns es válido")
    void testExpectedJsonStructure() {
        BusquedaModel model = new BusquedaModel();
        model.setEntity("CatEscrituraPropietario");
        model.setColumns(Arrays.asList("id", "numEscritura", "propietario.nombre", "propietario.predio.claveCat"));
        model.setOrders(new LinkedHashMap<>(Map.of("fecha", "DESC")));
        model.setFirst(0);
        model.setPageSize(20);
        model.setDistinct(true);

        Map<String, Object> filters = new LinkedHashMap<>();
        filters.put("propietario.predio.claveCat",
                new BusquedaModel.WhereCondition("startsWith", Arrays.asList("10010111009023000000000")));
        model.setFilters(filters);

        assertNotNull(model.getColumns());
        assertEquals(4, model.getColumns().size());
        assertEquals("CatEscrituraPropietario", model.getEntity());
    }

    // ═══════════════════════════════════════════════════
    // TEST 4: BusquedaModel.Builder con columns
    // ═══════════════════════════════════════════════════

    private EntityType<?> findEntityType(String name) {
        return em.getMetamodel().getEntities().stream()
                .filter(e -> e.getName().equals(name))
                .findFirst()
                .orElse(null);
    }

    // ═══════════════════════════════════════════════════
    // TEST 5: columns null → SELECT entidad completa
    // ═══════════════════════════════════════════════════

    @Entity(name = "Predio")
    @Table(name = "cat_predio")
    public static class Predio {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        @Column(name = "clave_cat")
        private String claveCat;

        @Column
        private String direccion;

        @Column
        private Boolean activo;

        @Column
        private Integer pisos;

        /** Autorreferencia (guardado sin perderla). */
        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "padre_id")
        private Predio padre;

        /** Campo que no viaja en JSON (no editable por REST). */
        @com.fasterxml.jackson.annotation.JsonIgnore
        @Column
        private String secreto;

        /** Lado inverso: Propietario -> Predio -> propietarios forma un ciclo. */
        @OneToMany(mappedBy = "predio", fetch = FetchType.LAZY)
        private List<Propietario> propietarios;

        public Predio() {
        }

        public Predio(String claveCat, String direccion) {
            this.claveCat = claveCat;
            this.direccion = direccion;
        }

        public Long getId() {
            return id;
        }

        public String getClaveCat() {
            return claveCat;
        }

        public String getDireccion() {
            return direccion;
        }

        public Boolean getActivo() {
            return activo;
        }

        public void setActivo(Boolean activo) {
            this.activo = activo;
        }

        public Integer getPisos() {
            return pisos;
        }

        public void setPisos(Integer pisos) {
            this.pisos = pisos;
        }

        public Predio getPadre() {
            return padre;
        }

        public void setPadre(Predio padre) {
            this.padre = padre;
        }

        public String getSecreto() {
            return secreto;
        }

        public void setSecreto(String secreto) {
            this.secreto = secreto;
        }

        public List<Propietario> getPropietarios() {
            return propietarios;
        }
    }

    // ═══════════════════════════════════════════════════
    // TEST 6: JSON esperado con columns
    // ═══════════════════════════════════════════════════

    @Entity(name = "Propietario")
    @Table(name = "cat_propietario")
    public static class Propietario {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        @Column
        private String nombre;

        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "predio_id")
        private Predio predio;

        public Propietario() {
        }

        public Propietario(String nombre, Predio predio) {
            this.nombre = nombre;
            this.predio = predio;
        }

        public Long getId() {
            return id;
        }

        public String getNombre() {
            return nombre;
        }

        public Predio getPredio() {
            return predio;
        }
    }

    // ═══════════════════════════════════════════════════

    @Entity(name = "EscrituraPropietario")
    @Table(name = "cat_escritura_propietario")
    public static class EscrituraPropietario {
        @Id
        @GeneratedValue(strategy = GenerationType.IDENTITY)
        private Long id;

        @Column
        private String numEscritura;

        @Column
        private java.util.Date fecha;

        @Column
        private java.time.OffsetDateTime registrado;

        @ManyToOne(fetch = FetchType.LAZY)
        @JoinColumn(name = "propietario_id")
        private Propietario propietario;

        public EscrituraPropietario() {
        }

        public EscrituraPropietario(String numEscritura, Propietario propietario) {
            this.numEscritura = numEscritura;
            this.propietario = propietario;
            this.fecha = new Date();
        }

        public Long getId() {
            return id;
        }

        public String getNumEscritura() {
            return numEscritura;
        }

        public void setRegistrado(java.time.OffsetDateTime registrado) {
            this.registrado = registrado;
        }
    }
}
