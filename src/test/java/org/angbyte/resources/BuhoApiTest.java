package org.angbyte.resources;

import org.angbyte.config.BuhoProperties;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.GuardarModel;
import org.angbyte.model.Respuesta;
import org.angbyte.repositories.BuhoPersistable;
import org.angbyte.repositories.FiltroInvalidoException;
import org.angbyte.repositories.OperacionNoPermitidaException;
import org.angbyte.service.BuhoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import java.util.ArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Pruebas MockMvc de {@link BuhoApi}: valida que todos los endpoints devuelvan 409 (y 403 en
 * operaciones deshabilitadas) con la cabecera {@code error} limpia, sin saltos de línea ni
 * stacktrace en cabecera o cuerpo.
 */
class BuhoApiTest {

    private BuhoProperties props;
    private BuhoPersistable repository;
    private MockMvc mockMvc;

    @BeforeEach
    void setup() {
        props = new BuhoProperties();
        repository = mock(BuhoPersistable.class);
        BuhoService service = new BuhoService(props, repository);
        mockMvc = MockMvcBuilders.standaloneSetup(new BuhoApi(service)).build();
    }

    private String jsonParaRuta(String ruta) {
        if ("/save/entiti/map".equals(ruta)) {
            return "{\"entity\":\"Producto\",\"dataMap\":{\"id\":1,\"nombre\":\"Test\"}}";
        }
        if (ruta.startsWith("/save") || ruta.startsWith("/eliminar")) {
            return "{\"entity\":\"Producto\",\"data\":\"{\\\"id\\\":1}\"}";
        }
        return "{\"entity\":\"Producto\"}";
    }

    private void stubError(String ruta, RuntimeException ex) {
        switch (ruta) {
            case "/findBy" -> when(repository.findAllDinamic(any(BusquedaModel.class))).thenThrow(ex);
            case "/findBy/page" -> when(repository.findAllDinamic(any(BusquedaModel.class), any())).thenThrow(ex);
            case "/findBy/count" -> when(repository.count(any(BusquedaModel.class))).thenThrow(ex);
            case "/findBy/max" -> when(repository.max(any(BusquedaModel.class))).thenThrow(ex);
            case "/findBy/exists" -> when(repository.exists(any(BusquedaModel.class))).thenThrow(ex);
            case "/save/entiti" -> when(repository.save(any(GuardarModel.class))).thenThrow(ex);
            case "/save/entiti/map" -> when(repository.saveParcial(any(GuardarModel.class))).thenThrow(ex);
            case "/eliminar/entiti" -> when(repository.deleteModelAll(any(GuardarModel.class))).thenThrow(ex);
            default -> throw new IllegalArgumentException(ruta);
        }
    }

    private static void assertSinStacktraceNiSaltos(String headerError, String body) {
        assertNotNull(headerError, "La cabecera error debe estar presente");
        assertFalse(headerError.isBlank(), "La cabecera error no debe estar vacía");
        assertFalse(headerError.contains("\n"), "La cabecera error no debe contener saltos de línea");
        assertFalse(headerError.contains("\r"), "La cabecera error no debe contener retornos de carro");
        assertFalse(headerError.contains("\t"), "La cabecera error no debe contener tabuladores");
        assertFalse(headerError.contains("\tat "), "La cabecera error no debe contener stacktrace");
        assertFalse(headerError.contains("Caused by:"), "La cabecera error no debe contener stacktrace");
        assertTrue(body == null || body.isEmpty(), "El cuerpo de la respuesta 409/403 debe estar vacío");
    }

    @ParameterizedTest(name = "409 con FiltroInvalidoException en {0}")
    @ValueSource(strings = {
            "/findBy",
            "/findBy/page",
            "/findBy/count",
            "/findBy/max",
            "/findBy/exists",
            "/save/entiti",
            "/save/entiti/map",
            "/eliminar/entiti"
    })
    void filtroInvalidoResponde409ConCabeceraErrorLimpia(String ruta) throws Exception {
        String mensaje = "Filtro invalido en Producto.codigo: campo inexistente";
        stubError(ruta, new FiltroInvalidoException(mensaje, null));

        Logger logger = Logger.getLogger(BuhoApi.class.getName());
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
            logger.setLevel(Level.ALL);
            logger.setUseParentHandlers(false);
            handler.setLevel(Level.ALL);
            logger.addHandler(handler);

            MvcResult res = mockMvc.perform(post("/filters" + ruta)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(jsonParaRuta(ruta)))
                    .andExpect(status().isConflict())
                    .andExpect(header().string("error", mensaje))
                    .andReturn();

            assertSinStacktraceNiSaltos(
                    res.getResponse().getHeader("error"),
                    res.getResponse().getContentAsString()
            );

            assertEquals(1, registros.size(),
                    "Debe registrarse exactamente un mensaje");

            LogRecord registro = registros.get(0);

            assertEquals(Level.WARNING, registro.getLevel());
            assertTrue(registro.getMessage().contains(ruta),
                    "El log debe incluir la ruta");
            assertTrue(registro.getMessage().contains(mensaje),
                    "El log debe incluir el motivo del filtro inválido");
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(nivelAnterior);
            logger.setUseParentHandlers(useParentHandlers);
        }
    }

    @ParameterizedTest(name = "409 sanitiza saltos de línea en {0}")
    @ValueSource(strings = {"/save/entiti", "/save/entiti/map", "/eliminar/entiti", "/findBy/exists"})
    void filtroInvalidoEliminaSaltosDeLineaEnCabeceraError(String ruta) throws Exception {
        stubError(ruta, new FiltroInvalidoException("Error en entidad\r\n\tcampo invalido\n", null));

        MvcResult res = mockMvc.perform(post("/filters" + ruta)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonParaRuta(ruta)))
                .andExpect(status().isConflict())
                .andReturn();

        String header = res.getResponse().getHeader("error");
        assertEquals("Error en entidad campo invalido", header);
        assertSinStacktraceNiSaltos(header, res.getResponse().getContentAsString());
    }

    @ParameterizedTest(name = "409 con excepción inesperada en {0}")
    @ValueSource(strings = {
            "/findBy",
            "/findBy/page",
            "/findBy/count",
            "/findBy/max",
            "/findBy/exists",
            "/save/entiti",
            "/save/entiti/map",
            "/eliminar/entiti"
    })
    void errorInesperadoResponde409SinStacktrace(String ruta) throws Exception {
        IllegalStateException causaRaiz = new IllegalStateException("detalle interno\n\tat org.ejemplo.Clase.metodo(Clase.java:10)");
        stubError(ruta, new RuntimeException("fallo envoltorio\ncon salto", causaRaiz));

        MvcResult res = mockMvc.perform(post("/filters" + ruta)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonParaRuta(ruta)))
                .andExpect(status().isConflict())
                .andReturn();

        String header = res.getResponse().getHeader("error");
        assertSinStacktraceNiSaltos(header, res.getResponse().getContentAsString());
        assertEquals("Error al procesar " + ruta + " (IllegalStateException)", header);
        assertFalse(header.contains("detalle interno"));
        assertFalse(header.contains("Clase.java"));
    }

    @ParameterizedTest(name = "409 con mensaje nulo en FiltroInvalidoException en {0}")
    @ValueSource(strings = {"/save/entiti", "/save/entiti/map", "/eliminar/entiti", "/findBy/exists"})
    void mensajeNuloNoDejaCabeceraErrorVacia(String ruta) throws Exception {
        stubError(ruta, new FiltroInvalidoException(null, new IllegalArgumentException("causa")));

        MvcResult res = mockMvc.perform(post("/filters" + ruta)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonParaRuta(ruta)))
                .andExpect(status().isConflict())
                .andReturn();

        String header = res.getResponse().getHeader("error");
        assertSinStacktraceNiSaltos(header, res.getResponse().getContentAsString());
        assertEquals("Error al procesar " + ruta + " (IllegalArgumentException)", header);
    }

    @ParameterizedTest(name = "403 con escritura deshabilitada en {0}")
    @ValueSource(strings = {"/save/entiti", "/save/entiti/map", "/eliminar/entiti"})
    void escrituraDeshabilitadaResponde403ConCabeceraError(String ruta) throws Exception {
        props.getEscritura().setHabilitada(false);

        MvcResult res = mockMvc.perform(post("/filters" + ruta)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonParaRuta(ruta)))
                .andExpect(status().isForbidden())
                .andReturn();

        String header = res.getResponse().getHeader("error");
        assertSinStacktraceNiSaltos(header, res.getResponse().getContentAsString());
        assertTrue(header.contains("deshabilitada"), header);
    }

    @ParameterizedTest(name = "403 con OperacionNoPermitidaException del repositorio en {0}")
    @ValueSource(strings = {"/save/entiti", "/save/entiti/map", "/eliminar/entiti"})
    void operacionNoPermitidaResponde403ConCabeceraError(String ruta) throws Exception {
        String msg = "Escritura no permitida sobre Producto";
        stubError(ruta, new OperacionNoPermitidaException(msg));

        MvcResult res = mockMvc.perform(post("/filters" + ruta)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(jsonParaRuta(ruta)))
                .andExpect(status().isForbidden())
                .andExpect(header().string("error", msg))
                .andReturn();

        assertSinStacktraceNiSaltos(res.getResponse().getHeader("error"), res.getResponse().getContentAsString());
    }

    @Test
    @DisplayName("200 OK en save, save/map, eliminar y findBy/exists no incluye cabecera error")
    void respuestasExitosasNoIncluyenCabeceraError() throws Exception {
        Respuesta ok = new Respuesta();
        ok.setEstado(true);
        ok.setId(1L);
        when(repository.save(any(GuardarModel.class))).thenReturn(ok);
        when(repository.saveParcial(any(GuardarModel.class))).thenReturn(ok);
        when(repository.deleteModelAll(any(GuardarModel.class))).thenReturn(true);
        when(repository.exists(any(BusquedaModel.class))).thenReturn(true);
        when(repository.findAllDinamic(any(BusquedaModel.class))).thenReturn(List.of());

        for (String ruta : List.of("/save/entiti", "/save/entiti/map", "/eliminar/entiti", "/findBy/exists", "/findBy")) {
            mockMvc.perform(post("/filters" + ruta)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(jsonParaRuta(ruta)))
                    .andExpect(status().isOk())
                    .andExpect(header().doesNotExist("error"));
        }
    }
}
