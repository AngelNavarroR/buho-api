package org.angbyte.repositories;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.servlet.http.HttpServletRequest;
import org.angbyte.config.BuhoProperties;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.GuardarModel;
import org.angbyte.repositories.BuhoPersistableImplTest.EscrituraPropietario;
import org.angbyte.repositories.BuhoPersistableImplTest.Predio;
import org.angbyte.repositories.BuhoPersistableImplTest.Propietario;
import org.angbyte.resources.BuhoApi;
import org.angbyte.service.BuhoService;
import org.angbyte.utils.BuhoCache;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

import java.lang.reflect.Field;
import java.util.List;
import java.util.function.Supplier;

/**
 * Base de las pruebas con H2: datos fijos, repositorio, API sin Spring y JSON leído con Jackson
 * como lo hace la capa REST. Datos: P1 (activo, 3 pisos) y P2 (inactivo, 5 pisos); Juan Pérez en
 * P1 y María García en P2; ESC-001 y ESC-003 de Juan, ESC-002 de María.
 */
abstract class BaseH2 {

    static final String P1 = "10010111009023000000000";
    static final String P2 = "10010111009024000000000";

    static EntityManagerFactory emf;
    EntityManager em;
    BuhoProperties props;
    final ObjectMapper om = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    final HttpServletRequest req = Mockito.mock(HttpServletRequest.class);
    Long idP1;
    Long idP2;
    Long idJuan;
    Long idMaria;

    @BeforeAll
    static void fabrica() {
        emf = Persistence.createEntityManagerFactory("buho-test");
    }

    @AfterAll
    static void cerrarFabrica() {
        if (emf != null) emf.close();
    }

    @BeforeEach
    void datos() {
        em = emf.createEntityManager();
        props = new BuhoProperties();
        em.getTransaction().begin();
        em.createQuery("UPDATE Predio p SET p.padre = null").executeUpdate();
        em.createQuery("DELETE FROM EscrituraPropietario").executeUpdate();
        em.createQuery("DELETE FROM Propietario").executeUpdate();
        em.createQuery("DELETE FROM Predio").executeUpdate();
        Predio p1 = new Predio(P1, "Av. Principal 123");
        p1.setActivo(true);
        p1.setPisos(3);
        p1.setSecreto("clave-p1");
        Predio p2 = new Predio(P2, "Calle Secundaria 456");
        p2.setActivo(false);
        p2.setPisos(5);
        em.persist(p1);
        em.persist(p2);
        Propietario juan = new Propietario("Juan Pérez", p1);
        Propietario maria = new Propietario("María García", p2);
        em.persist(juan);
        em.persist(maria);
        em.persist(new EscrituraPropietario("ESC-001", juan));
        em.persist(new EscrituraPropietario("ESC-002", maria));
        em.persist(new EscrituraPropietario("ESC-003", juan));
        em.getTransaction().commit();
        idP1 = p1.getId();
        idP2 = p2.getId();
        idJuan = juan.getId();
        idMaria = maria.getId();
        em.clear();
    }

    @AfterEach
    void cerrar() {
        if (em != null && em.isOpen()) {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    BuhoPersistableImpl<Object> repo() {
        return conEm(new BuhoPersistableImpl<>(new BuhoCache(props), props));
    }

    <R extends BuhoPersistableImpl<Object>> R conEm(R repo) {
        try {
            Field f = BuhoPersistableImpl.class.getDeclaredField("entityManager");
            f.setAccessible(true);
            f.set(repo, em);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        repo.init();
        return repo;
    }

    BuhoApi api() {
        return api(repo());
    }

    BuhoApi api(BuhoPersistableImpl<Object> repo) {
        return new BuhoApi(new BuhoService(props, repo));
    }

    BusquedaModel modelo(String json) {
        try {
            return om.readValue(json, BusquedaModel.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    GuardarModel guardarModelo(String json) {
        try {
            return om.readValue(json, GuardarModel.class);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Llama a un endpoint de búsqueda de BuhoApi con el JSON del cuerpo. */
    ResponseEntity<?> buscar(BuhoApi api, String ruta, String json) {
        BusquedaModel m = modelo(json);
        switch (ruta) {
            case "findBy":
                return api.findBy(m, req, null);
            case "findBy/page":
                return api.findByPage(m, req, null);
            case "findBy/count":
                return api.findByCount(m, req, null);
            case "findBy/exists":
                return api.findByExiste(m, req, null);
            case "findBy/max":
                return api.findByMax(m, req, null);
            default:
                throw new IllegalArgumentException(ruta);
        }
    }

    /** Llama a un endpoint de escritura dentro de una transacción (commit si responde 200). */
    ResponseEntity<?> escribir(BuhoApi api, String ruta, String json) {
        GuardarModel g = guardarModelo(json);
        return enTx(() -> {
            switch (ruta) {
                case "save/entiti":
                    return api.saveEntiti(g, req, null);
                case "save/entiti/map":
                    return api.saveEntitiMap(g, req, null);
                case "eliminar/entiti":
                    return api.eliminar(g, req, null);
                default:
                    throw new IllegalArgumentException(ruta);
            }
        });
    }

    /** Ejecuta en una transacción; commit si devuelve 2xx, rollback si no o si lanza. */
    ResponseEntity<?> enTx(Supplier<ResponseEntity<?>> accion) {
        em.getTransaction().begin();
        try {
            ResponseEntity<?> r = accion.get();
            if (r.getStatusCode().is2xxSuccessful() && !em.getTransaction().getRollbackOnly()) {
                em.getTransaction().commit();
            } else {
                em.getTransaction().rollback();
            }
            em.clear();
            return r;
        } catch (RuntimeException e) {
            em.getTransaction().rollback();
            em.clear();
            throw e;
        }
    }

    long contar(String entidad) {
        return em.createQuery("SELECT COUNT(e) FROM " + entidad + " e", Long.class).getSingleResult();
    }

    String error(ResponseEntity<?> r) {
        List<String> e = r.getHeaders().get("error");
        return e == null || e.isEmpty() ? null : e.get(0);
    }

    long sentencias() {
        return emf.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount();
    }

    void activarEstadisticas() {
        emf.unwrap(SessionFactory.class).getStatistics().setStatisticsEnabled(true);
    }
}
