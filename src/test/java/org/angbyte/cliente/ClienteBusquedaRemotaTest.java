package org.angbyte.cliente;

import com.sun.net.httpserver.HttpServer;
import org.angbyte.model.BusquedaModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** Servicio falso en un puerto local: lotes, caché (también de ausentes), rootSize, count, exists, headers y errores. */
class ClienteBusquedaRemotaTest {

    private HttpServer servidor;
    private final List<String> cuerpos = new CopyOnWriteArrayList<>();
    private final List<String> rutas = new CopyOnWriteArrayList<>();
    private final List<String> autorizaciones = new CopyOnWriteArrayList<>();
    private volatile int estado = 200;
    /** Filas por clave que devuelve el servicio (claves repetidas), paginadas por first/pageSize. */
    private volatile int repeticiones = 1;

    @BeforeEach
    void iniciar() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/svc/busquedas/", ex -> {
            String cuerpo = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String ruta = ex.getRequestURI().getPath();
            cuerpos.add(cuerpo);
            rutas.add(ruta);
            autorizaciones.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
            String json;
            if (ruta.endsWith("/findBy/count")) {
                json = "7";
            } else if (ruta.endsWith("/findBy/exists")) {
                json = String.valueOf(cuerpo.contains("A-1"));
            } else {
                List<String> filas = new java.util.ArrayList<>();
                for (String cod : List.of("A-1", "B-2")) {
                    if (cuerpo.contains(cod)) {
                        for (int k = 0; k < repeticiones; k++) {
                            filas.add("{\"id\":" + (k + 1) + ",\"codigo\":\"" + cod + "\",\"nombre\":\"PRODUCTO " + cod + "\"}");
                        }
                    }
                }
                if (repeticiones > 1) {
                    java.util.regex.Matcher fm = java.util.regex.Pattern.compile("\"first\":(\\d+)").matcher(cuerpo);
                    java.util.regex.Matcher pm = java.util.regex.Pattern.compile("\"pageSize\":(\\d+)").matcher(cuerpo);
                    int first = fm.find() ? Integer.parseInt(fm.group(1)) : 0;
                    int size = pm.find() ? Integer.parseInt(pm.group(1)) : filas.size();
                    filas = filas.subList(Math.min(first, filas.size()), Math.min(first + size, filas.size()));
                }
                json = "[" + String.join(",", filas) + "]";
            }
            byte[] r = json.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.getResponseHeaders().add("rootSize", "42");
            if (estado == 409) {
                ex.getResponseHeaders().add("error", "campo inexistente");
            }
            ex.sendResponseHeaders(estado, r.length);
            ex.getResponseBody().write(r);
            ex.close();
        });
        servidor.start();
    }

    @AfterEach
    void parar() {
        servidor.stop(0);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private ClienteBusquedaRemota.Builder<Map> builder(int lote) {
        return ClienteBusquedaRemota.<Map>para(Map.class, "Producto", "codigo", m -> (String) m.get("codigo"))
                .url("http://127.0.0.1:" + servidor.getAddress().getPort() + "/svc")
                .rutaBusquedas("/busquedas/")
                .timeouts(Duration.ofSeconds(1), Duration.ofSeconds(2))
                .lote(lote, 100)
                .encabezados(h -> h.setBearerAuth("tok"));
    }

    @Test
    @SuppressWarnings("rawtypes")
    void porClavesUsaLotesYCache() {
        ClienteBusquedaRemota<Map> c = builder(2).build();
        assertTrue(c.base().endsWith("/svc/busquedas/"));
        Map<String, Map> r = c.porClaves(List.of("A-1", " B-2 ", "Z-9", "A-1"));
        assertEquals(2, r.size());
        assertEquals("PRODUCTO A-1", r.get("A-1").get("nombre"));
        assertFalse(r.containsKey("Z-9"));
        assertEquals(2, cuerpos.size(), "3 únicas en lotes de 2");
        assertTrue(cuerpos.get(0).contains("\"entity\":\"Producto\"") && cuerpos.get(0).contains("codigo"));
        assertEquals("Bearer tok", autorizaciones.get(0));
        assertNotNull(c.porClave("B-2"));
        assertNull(c.porClave("Z-9"), "ausente desde la caché");
        assertEquals(2, cuerpos.size(), "sin llamadas nuevas");
        c.olvidar("Z-9");
        assertNull(c.porClave("Z-9"));
        assertEquals(3, cuerpos.size());
        assertEquals(3, c.vaciarCache());
        assertTrue(c.porClaves(List.of()).isEmpty());
        assertTrue(c.porClaves(null).isEmpty());
        assertNull(c.porClave(" "));
        assertEquals(3, cuerpos.size(), "vacíos no consultan");
    }

    /**
     * Página llena: se pide la siguiente; si tras el tope sigue llena (truncado), las claves no
     * halladas no se guardan como ausentes. Oráculo: llamadas al servicio y caché de Z-9.
     */
    @org.junit.jupiter.params.ParameterizedTest(name = "repeticiones={0}")
    @org.junit.jupiter.params.provider.CsvSource({"1,1,false", "4,2,false", "9,3,false", "100,10,true"})
    @SuppressWarnings("rawtypes")
    void paginaLlenaPideLaSiguiente(int rep, int llamadas, boolean truncado) {
        repeticiones = rep;
        ClienteBusquedaRemota<Map> c = builder(2).build();
        Map<String, Map> r = c.porClaves(List.of("A-1", "Z-9"));
        assertEquals("PRODUCTO A-1", r.get("A-1").get("nombre"));
        assertFalse(r.containsKey("Z-9"));
        assertEquals(llamadas, cuerpos.size(), "páginas pedidas");
        assertNull(c.porClave("Z-9"));
        assertEquals(truncado ? llamadas + 1 : llamadas, cuerpos.size(),
                truncado ? "truncado: Z-9 no quedó como ausente" : "Z-9 ausente desde la caché");
    }

    @Test
    @SuppressWarnings("rawtypes")
    void sinCacheConsultaSiempre() {
        ClienteBusquedaRemota<Map> c = builder(200).sinCache().build();
        assertNotNull(c.porClave("A-1"));
        assertNotNull(c.porClave("A-1"));
        assertEquals(2, cuerpos.size());
        assertEquals(0, c.vaciarCache());
    }

    @Test
    void buscarContarYExistir() {
        BusquedaModel q = BusquedaModel.builder(null).whereCondition("codigo",
                BusquedaModel.WhereCondition.like("%A-1%")).first(0).pageSize(20).build();
        ClienteBusquedaRemota<?> c = builder(200).build();
        ClienteBusquedaRemota.Pagina<?> p = c.buscar(q);
        assertEquals(1, p.filas().size());
        assertEquals(42, p.total(), "total del header rootSize");
        assertEquals("Producto", q.getEntity(), "entidad vacía completada");
        assertEquals(7, c.contar(q));
        assertTrue(c.existe(q));
        assertFalse(c.existe(BusquedaModel.builder("Producto").where("codigo", "X").build()));
        assertTrue(rutas.get(0).endsWith("/findBy/page"));
        assertTrue(rutas.get(1).endsWith("/findBy/count"));
        assertTrue(rutas.get(2).endsWith("/findBy/exists"));
    }

    @Test
    void servicioCaidoDaElErrorConfigurado() {
        estado = 500;
        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> builder(200).build().porClave("A-1"));
        assertEquals(503, e.getStatusCode().value());
        assertEquals(ClienteBusquedaRemota.MSG_SIN_SERVICIO, e.getReason());
        ResponseStatusException m = assertThrows(ResponseStatusException.class,
                () -> builder(200).mensajeSinServicio("Sin catálogo").build().porClave("A-1"));
        assertEquals("Sin catálogo", m.getReason());
        estado = 409;
        IllegalStateException p = assertThrows(IllegalStateException.class,
                () -> builder(200).errorSinServicio(x -> new IllegalStateException("propia", x)).build().porClave("A-1"));
        assertEquals("propia", p.getMessage());
        servidor.stop(0);
        assertThrows(ResponseStatusException.class, () -> builder(200).build().porClave("B-2"), "sin conexión");
        assertThrows(IllegalArgumentException.class, () -> ClienteBusquedaRemota.para(Map.class, "Producto", "codigo", x -> "").build());
    }
}
