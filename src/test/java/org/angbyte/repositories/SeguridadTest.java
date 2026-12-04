package org.angbyte.repositories;

import org.angbyte.model.BusquedaModel;
import org.angbyte.repositories.BuhoPersistableImplTest.Predio;
import org.angbyte.repositories.BuhoPersistableImplTest.Propietario;
import org.angbyte.resources.BuhoApi;
import org.angbyte.utils.AvisoIndice;
import org.angbyte.utils.BuhoCache;
import org.angbyte.utils.Utilities;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.lang.reflect.Field;
import java.util.*;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Seguridad (S1-S9): funciones permitidas, clases desde JSON, topes de rutas y anidamiento,
 * proxies y ciclos con gson, logs sin datos, clave de la caché de conteo, AvisoIndice y limpieza
 * de joinMappings. Oráculo: la entrada maliciosa responde 409 sin ejecutar SQL y sin dejar
 * datos en logs; la válida da lo mismo que antes.
 */
class SeguridadTest extends BaseH2 {

    // ---------------------------------------------------------------- S1 functions

    @ParameterizedTest(name = "S1 funcion rechazada: {0}")
    @ValueSource(strings = {
            "{\"(select 1)||concat\":\"nombre\",\"id\":\"id\"}",
            "{\"pg_sleep\":\"id\",\"id\":\"id\"}",
            "{\"PG_SLEEP\":\"id\",\"id\":\"id\"}",
            "{\"count; drop table x\":\"id\",\"id\":\"id\"}",
            "{\"count\":\"noExiste\",\"id\":\"id\"}",
            "{\"upper\":\"(select 1)\",\"id\":\"id\"}",
            "{\"noExiste\":\"noExiste\",\"id\":\"id\"}"
    })
    void s1FuncionNoPermitidaDa409SinEjecutar(String functions) {
        activarEstadisticas();
        BuhoApi api = api();
        long antes = sentencias();
        ResponseEntity<?> r = buscar(api, "findBy", "{\"entity\":\"Propietario\",\"functions\":" + functions + "}");
        assertEquals(409, r.getStatusCode().value());
        assertTrue(error(r).startsWith("Filtro invalido"), error(r));
        assertEquals(antes, sentencias(), "no debe llegar SQL a la base");
    }

    @Test
    @DisplayName("S1 proyecciones (clave==valor) de 1 y 2 niveles y funciones permitidas dan lo mismo que antes")
    void s1ProyeccionesYFuncionesValidas() {
        BuhoApi api = api();
        ResponseEntity<?> r1 = buscar(api, "findBy", "{\"entity\":\"Propietario\",\"functions\":{\"id\":\"id\",\"nombre\":\"nombre\"},"
                                                     + "\"orders\":{\"nombre\":\"ASC\"}}");
        assertEquals(200, r1.getStatusCode().value());
        List<Map<String, Object>> f1 = (List<Map<String, Object>>) r1.getBody();
        assertEquals(List.of("Juan Pérez", "María García"), List.of(f1.get(0).get("col_1"), f1.get(1).get("col_1")));

        ResponseEntity<?> r2 = buscar(api, "findBy", "{\"entity\":\"EscrituraPropietario\",\"functions\":{\"propietario.predio.claveCat\":\"propietario.predio.claveCat\","
                                                     + "\"COUNT\":\"id\"},\"groupsBy\":[\"propietario.predio.claveCat\"],\"distinct\":false}");
        assertEquals(200, r2.getStatusCode().value(), error(r2));
        Map<Object, Object> porClave = new HashMap<>();
        for (Map<String, Object> m : (List<Map<String, Object>>) r2.getBody()) {
            porClave.put(m.get("col_0"), ((Number) m.get("col_1")).longValue());
        }
        assertEquals(Map.of(P1, 2L, P2, 1L), porClave);

        ResponseEntity<?> r3 = buscar(api, "findBy", "{\"entity\":\"Propietario\",\"functions\":{\"predio.id\":\"predio.id\",\"id\":\"id\"},"
                                                     + "\"orders\":{\"id\":\"ASC\"}}");
        assertEquals(200, r3.getStatusCode().value());
        assertEquals(2, ((List<?>) r3.getBody()).size());
    }

    // ---------------------------------------------------------------- S2 ignoreClassGson

    static volatile boolean bombaInicializada;

    static class Bomba {
        static {
            bombaInicializada = true;
        }
    }

    @ParameterizedTest(name = "S2 ignoreClassGson desde JSON se ignora: {0}")
    @ValueSource(strings = {"org.angbyte.repositories.SeguridadTest$Bomba", "java.lang.Runtime", "no.existe.Clase"})
    void s2IgnoreClassGsonNoSeLeeDeJson(String clase) throws Exception {
        bombaInicializada = false;
        BusquedaModel m = om.readValue("{\"entity\":\"Predio\",\"ignoreClassGson\":[\"" + clase + "\"]}", BusquedaModel.class);
        assertNull(m.getIgnoreClassGson(), "no se deserializa desde JSON");
        assertFalse(bombaInicializada, "no se inicializa ninguna clase");
        assertFalse(om.writeValueAsString(m).contains("ignoreClassGson\""), "tampoco se serializa");
        m.setIgnoreClassGson(new ArrayList<>(List.of(Predio.class)));
        assertEquals(List.of(Predio.class), m.getIgnoreClassGson(), "desde Java sigue funcionando");
    }

    // ---------------------------------------------------------------- S3 topes

    @ParameterizedTest(name = "S3 ruta de mas de 6 segmentos: {0}")
    @ValueSource(strings = {"filters", "orders", "columns"})
    void s3RutaLargaDa409(String donde) {
        String ruta = "predio.padre.padre.padre.padre.padre.id";
        String json = switch (donde) {
            case "filters" -> "{\"entity\":\"Propietario\",\"filters\":{\"" + ruta + "\":1}}";
            case "orders" -> "{\"entity\":\"Propietario\",\"orders\":{\"" + ruta + "\":\"ASC\"}}";
            default -> "{\"entity\":\"Propietario\",\"columns\":[\"" + ruta + "\"]}";
        };
        ResponseEntity<?> r = buscar(api(), "findBy", json);
        assertEquals(409, r.getStatusCode().value());
        assertTrue(error(r).contains("segmentos"), error(r));
        // 6 segmentos sí se aceptan
        assertEquals(200, buscar(api(), "findBy", "{\"entity\":\"Propietario\",\"filters\":{\"predio.padre.padre.padre.padre.id\":1}}")
                .getStatusCode().value());
    }

    /** Repo que guarda las consultas creadas para revisar su timeout. */
    static class RepoEspia extends BuhoPersistableImpl<Object> {
        final List<jakarta.persistence.TypedQuery<?>> consultas = new ArrayList<>();
        jakarta.persistence.EntityManager real;

        RepoEspia(BuhoCache c, org.angbyte.config.BuhoProperties p) {
            super(c, p);
        }

        @Override
        protected jakarta.persistence.EntityManager getEntityManager() {
            jakarta.persistence.EntityManager em = real;
            return (jakarta.persistence.EntityManager) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{jakarta.persistence.EntityManager.class}, (proxy, metodo, args) -> {
                        Object r;
                        try {
                            r = metodo.invoke(em, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getCause();
                        }
                        if ("createQuery".equals(metodo.getName()) && r instanceof jakarta.persistence.TypedQuery) {
                            consultas.add((jakarta.persistence.TypedQuery<?>) r);
                        }
                        return r;
                    });
        }
    }

    @ParameterizedTest(name = "S3 timeout en {0}")
    @ValueSource(strings = {"count", "page-llena", "exists"})
    void s3ConteoConTimeout(String caso) {
        RepoEspia repo = conEm(new RepoEspia(new BuhoCache(props), props));
        repo.real = em;
        BusquedaModel m = BusquedaModel.builder("Propietario").first(0).pageSize(1).build();
        switch (caso) {
            case "count" -> assertEquals(2L, repo.count(m));
            case "exists" -> assertTrue(repo.exists(m));
            default -> repo.findAllDinamic(m, new LinkedMultiValueMap<>());
        }
        jakarta.persistence.TypedQuery<?> conteo = repo.consultas.get(repo.consultas.size() - 1);
        Integer timeout = conteo.unwrap(org.hibernate.query.Query.class).getTimeout();
        assertEquals(10, timeout, "el conteo lleva el mismo timeout que la búsqueda");
    }

    // ---------------------------------------------------------------- S4 anidamiento

    private BusquedaModel.WhereCondition orAnidado(int niveles) {
        BusquedaModel.WhereCondition c = new BusquedaModel.WhereCondition("EQ", List.of("Juan Pérez"));
        for (int i = 0; i < niveles; i++) {
            c = new BusquedaModel.WhereCondition(i % 2 == 0 ? "OR" : "AND", new ArrayList<>(List.of(c)));
        }
        return c;
    }

    @ParameterizedTest(name = "S4 OR/AND con {0} niveles")
    @ValueSource(ints = {10, 40, 3000})
    void s4AnidamientoConTope(int niveles) {
        BuhoPersistableImpl<Object> repo = repo();
        BusquedaModel m = BusquedaModel.builder("Propietario").whereCondition("nombre", orAnidado(niveles)).build();
        if (niveles < 32) {
            assertEquals(1, repo.findAllDinamic(m).size());
        } else {
            FiltroInvalidoException e = assertThrows(FiltroInvalidoException.class, () -> repo.findAllDinamic(m));
            assertTrue(e.getMessage().contains("anidad"), e.getMessage());
            assertThrows(FiltroInvalidoException.class, () -> repo.count(m));
        }
    }

    @ParameterizedTest(name = "S4 JSON en texto con {0} niveles")
    @ValueSource(ints = {40, 500, 5000})
    void s4JsonProfundoEnTexto(int niveles) {
        String valor = "{\"comparador\":\"EQ\",\"values\":[" + "[".repeat(niveles) + "1" + "]".repeat(niveles) + "]}";
        Map<String, Object> filtros = new LinkedHashMap<>();
        filtros.put("nombre", valor);
        BusquedaModel m = BusquedaModel.builder("Propietario").build();
        m.setFilters(filtros);
        assertThrows(FiltroInvalidoException.class, () -> repo().findAllDinamic(m));
        // El mismo JSON sin anidar sigue funcionando.
        Map<String, Object> plano = new LinkedHashMap<>();
        plano.put("nombre", "{\"comparador\":\"EQ\",\"values\":[\"Juan Pérez\"]}");
        BusquedaModel ok = BusquedaModel.builder("Propietario").build();
        ok.setFilters(plano);
        assertEquals(1, repo().findAllDinamic(ok).size());
    }

    // ---------------------------------------------------------------- S5 gson: proxies y ciclos

    @ParameterizedTest(name = "S5 gson con proxy sin cargar e ignoreFields: {0}")
    @ValueSource(strings = {"sin-ignore", "ignora-nombre", "ignora-predio"})
    void s5ProxySinCargarSaleSoloConId(String caso) {
        List<Propietario> lista = em.createQuery("FROM Propietario p ORDER BY p.id", Propietario.class).getResultList();
        assertFalse(Hibernate.isInitialized(lista.get(0).getPredio()), "el predio es un proxy sin cargar");
        List<String> ignorar = switch (caso) {
            case "ignora-nombre" -> List.of("nombre");
            case "ignora-predio" -> List.of("predio");
            default -> null;
        };
        List<Map<String, Object>> filas = (List<Map<String, Object>>) Utilities.toObjecttoHashMap(lista, ignorar, null);
        assertFalse(Hibernate.isInitialized(lista.get(0).getPredio()), "serializar no inicializa el proxy");
        Map<String, Object> f0 = filas.get(0);
        assertEquals(!"ignora-nombre".equals(caso), f0.containsKey("nombre"), "ignoreFields sigue igual");
        if ("ignora-predio".equals(caso)) {
            assertFalse(f0.containsKey("predio"));
        } else {
            Map<String, Object> predio = (Map<String, Object>) f0.get("predio");
            assertEquals(Set.of("id"), predio.keySet(), "solo el id");
            assertEquals(idP1.longValue(), ((Number) predio.get("id")).longValue());
        }
    }

    @ParameterizedTest(name = "S5 ciclo A->B->A cargado: {0}")
    @ValueSource(strings = {"lista", "uno", "toJson"})
    void s5CicloNoDesbordaLaPila(String caso) {
        List<Propietario> lista = em.createQuery("FROM Propietario p ORDER BY p.id", Propietario.class).getResultList();
        for (Propietario p : lista) {
            Hibernate.initialize(p.getPredio());
            Hibernate.initialize(p.getPredio().getPropietarios());
        }
        Object salida = switch (caso) {
            case "lista" -> Utilities.toObjecttoHashMap(lista, null, null);
            case "uno" -> Utilities.toObjecttoHashMap(lista.get(0), null, null);
            default -> Utilities.toJson(lista);
        };
        assertNotNull(salida);
        if (!"toJson".equals(caso)) {
            Map<String, Object> f0 = "lista".equals(caso) ? ((List<Map<String, Object>>) salida).get(0) : (Map<String, Object>) salida;
            Map<String, Object> predio = (Map<String, Object>) f0.get("predio");
            assertEquals(P1, predio.get("claveCat"), "el proxy cargado sale completo");
            List<Map<String, Object>> props = (List<Map<String, Object>>) predio.get("propietarios");
            assertEquals(Set.of("id"), props.get(0).keySet(), "el ciclo se corta en el id");
        }
    }

    // ---------------------------------------------------------------- S6 logs sin datos

    private static final String MARCADOR = "MARCADOR-7731";

    @ParameterizedTest(name = "S6 sin valores en log ni cabecera: {0}")
    @ValueSource(strings = {
            "{\"entity\":\"Predio\",\"filters\":{\"id\":{\"comparador\":\"GE\",\"values\":[\"" + MARCADOR + "\"]}}}",
            "{\"entity\":\"Predio\",\"filters\":{\"claveCat\":{\"comparador\":\"XX\",\"values\":[\"" + MARCADOR + "\"]}}}",
            "{\"entity\":\"EscrituraPropietario\",\"filters\":{\"fecha\":{\"comparador\":\"EQ\",\"values\":[\"" + MARCADOR + "\"]}}}",
            "{\"entity\":\"Predio\",\"filters\":{\"activo\":\"" + MARCADOR + "\"}}"
    })
    void s6LogsYCabeceraSinValores(String json) {
        List<String> registros = new ArrayList<>();
        Handler h = new Handler() {
            @Override
            public void publish(LogRecord r) {
                if (r.getLevel().intValue() >= Level.INFO.intValue()) {
                    registros.add(String.valueOf(r.getMessage()) + " " + Arrays.toString(r.getParameters()));
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger raiz = Logger.getLogger("org.angbyte");
        raiz.addHandler(h);
        try {
            ResponseEntity<?> r = buscar(api(), "findBy/page", json.replace("}}}", "}},\"first\":0,\"pageSize\":5}"));
            assertEquals(409, r.getStatusCode().value());
            assertFalse(error(r).contains(MARCADOR), error(r));
            assertFalse(registros.isEmpty(), "hay aviso del filtro inválido");
            for (String s : registros) {
                assertFalse(s.contains(MARCADOR), s);
            }
        } finally {
            raiz.removeHandler(h);
        }
    }

    // ---------------------------------------------------------------- S7 caché de conteo

    @ParameterizedTest(name = "S7 clave de conteo distinta: {0}")
    @ValueSource(strings = {"upper", "trim", "comparador"})
    void s7ClaveDeConteoIncluyeBanderas(String cambio) throws Exception {
        BusquedaModel.WhereCondition a = new BusquedaModel.WhereCondition("CONTAINS", List.of("ab"));
        BusquedaModel.WhereCondition b = new BusquedaModel.WhereCondition("CONTAINS", List.of("ab"));
        switch (cambio) {
            case "upper" -> b.setUpper(false);
            case "trim" -> b.setTrim(false);
            default -> b.setComparador("STARTS_WITH");
        }
        java.lang.reflect.Method m = BuhoPersistableImpl.class.getDeclaredMethod("filtroHash", BusquedaModel.class);
        m.setAccessible(true);
        BuhoPersistableImpl<Object> repo = repo();
        String ha = (String) m.invoke(repo, BusquedaModel.builder("Predio").whereCondition("claveCat", a).build());
        String hb = (String) m.invoke(repo, BusquedaModel.builder("Predio").whereCondition("claveCat", b).build());
        assertNotEquals(ha, hb);
        assertEquals(64, ha.length(), "SHA-256 en hexadecimal");
    }

    @ParameterizedTest(name = "S7 ruta con punto no usa la caché: {0}")
    @ValueSource(strings = {"predio.claveCat", "predio.activo", "OR"})
    void s7RutaConPuntoNoSeCachea(String caso) {
        BuhoPersistableImplTest.TokenStubRepo repo = conEm(new BuhoPersistableImplTest.TokenStubRepo(new BuhoCache(props), props));
        repo.fakeToken = 77L;
        BusquedaModel m = switch (caso) {
            case "predio.claveCat" -> BusquedaModel.builder("Propietario").where("predio.claveCat", P1).first(0).pageSize(1).build();
            case "predio.activo" -> BusquedaModel.builder("Propietario").where("predio.activo", true).first(0).pageSize(1).build();
            default -> BusquedaModel.builder("Propietario").whereCondition("id", new BusquedaModel.WhereCondition("OR",
                    new ArrayList<>(List.of(Map.of("predio.claveCat", P1))))).first(0).pageSize(1).build();
        };
        MultiValueMap<String, String> h1 = new LinkedMultiValueMap<>();
        repo.findAllDinamic(m, h1);
        assertEquals("1", h1.getFirst("rootSize"));
        // Otro propietario en P1: la tabla raíz cambia pero el token simulado no.
        em.getTransaction().begin();
        em.persist(new Propietario("Pedro Nuevo", em.find(Predio.class, idP1)));
        em.getTransaction().commit();
        MultiValueMap<String, String> h2 = new LinkedMultiValueMap<>();
        repo.findAllDinamic(m, h2);
        assertEquals("2", h2.getFirst("rootSize"), "sin caché: el total es el real");
    }

    // ---------------------------------------------------------------- S8 AvisoIndice

    private static jakarta.persistence.EntityManager emSinIndices() {
        java.lang.reflect.InvocationHandler queryH = (proxy, method, args) -> switch (method.getName()) {
            case "getResultList" -> List.of("CREATE INDEX ix_otro ON t USING btree (otra)");
            case "setParameter" -> proxy;
            default -> null;
        };
        Object query = java.lang.reflect.Proxy.newProxyInstance(SeguridadTest.class.getClassLoader(),
                new Class<?>[]{jakarta.persistence.Query.class}, queryH);
        return (jakarta.persistence.EntityManager) java.lang.reflect.Proxy.newProxyInstance(SeguridadTest.class.getClassLoader(),
                new Class<?>[]{jakarta.persistence.EntityManager.class},
                (proxy, method, args) -> "createNativeQuery".equals(method.getName()) ? query : null);
    }

    @ParameterizedTest(name = "S8 AvisoIndice sin valores del cliente: {0}")
    @ValueSource(strings = {"PENDIENTE", "ENTREGADO", "O'Brien"})
    void s8AvisoSinValoresEnClaveNiLog(String valor) {
        List<String> registros = new ArrayList<>();
        Handler h = new Handler() {
            @Override
            public void publish(LogRecord r) {
                registros.add(java.text.MessageFormat.format(r.getMessage(), r.getParameters()));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger log = Logger.getLogger(AvisoIndice.class.getName());
        log.addHandler(h);
        try {
            AvisoIndice.limpiar();
            AvisoIndice.revisar(emSinIndices(), "ventas", "pedido", List.of("estado"), List.of("fecha"), Map.of("estado", valor), 9000L);
            AvisoIndice.revisar(emSinIndices(), "ventas", "pedido", List.of("estado"), List.of("fecha"), Map.of("estado", valor + "X"), 9500L);
            assertEquals(1, AvisoIndice.sugerencias().size(), "la clave no depende del valor");
            assertEquals(2, AvisoIndice.sugerencias().get(0).getVeces());
            assertFalse(registros.isEmpty());
            for (String s : registros) {
                assertFalse(s.contains(valor), s);
            }
        } finally {
            log.removeHandler(h);
            AvisoIndice.limpiar();
        }
    }

    @Test
    @DisplayName("S8 AvisoIndice: los mapas no pasan de 10 000 entradas")
    void s8MapasConTope() throws Exception {
        AvisoIndice.limpiar();
        Logger log = Logger.getLogger(AvisoIndice.class.getName());
        Level nivel = log.getLevel();
        log.setLevel(Level.OFF);
        try {
            jakarta.persistence.EntityManager em2 = emSinIndices();
            for (int i = 0; i < 10_050; i++) {
                AvisoIndice.revisar(em2, null, "t" + i, List.of("a"), List.of("b"), 9000L);
            }
            assertTrue(AvisoIndice.sugerencias().size() <= 10_000);
            Field f = AvisoIndice.class.getDeclaredField("YA_AVISADO");
            f.setAccessible(true);
            assertTrue(((Map<?, ?>) f.get(null)).size() <= 10_000);
        } finally {
            log.setLevel(nivel);
            AvisoIndice.limpiar();
        }
    }

    // ---------------------------------------------------------------- S9 joinMappings

    @ParameterizedTest(name = "S9 joinMappings vacío tras error en {0}")
    @ValueSource(strings = {"findBy", "page", "count", "exists", "getEntityClass"})
    void s9SinRestosTrasError(String caso) throws Exception {
        BuhoPersistableImpl<Object> repo = repo();
        BusquedaModel malo = BusquedaModel.builder("Propietario").where("predio.noExiste", 1).first(0).pageSize(5).build();
        switch (caso) {
            case "findBy" -> assertThrows(RuntimeException.class, () -> repo.findAllDinamic(malo));
            case "page" -> assertThrows(RuntimeException.class, () -> repo.findAllDinamic(malo, new LinkedMultiValueMap<>()));
            case "count" -> assertThrows(RuntimeException.class, () -> repo.count(malo));
            case "exists" -> assertThrows(RuntimeException.class, () -> repo.exists(malo));
            default -> assertNotNull(repo.getEntityClass("Predio"));
        }
        for (String campo : List.of("joinMappings", "entityTypes")) {
            Field f = BuhoPersistableImpl.class.getDeclaredField(campo);
            f.setAccessible(true);
            assertEquals(0, ((Map<?, ?>) f.get(repo)).size(), campo);
        }
    }
}
