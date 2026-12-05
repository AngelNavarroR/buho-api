package org.angbyte.resources;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.GuardarModel;
import org.angbyte.repositories.FiltroInvalidoException;
import org.angbyte.repositories.OperacionNoPermitidaException;
import org.angbyte.service.BuhoService;
import org.angbyte.utils.Utilities;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.logging.Level;
import java.util.logging.Logger;

@RestController()
@RequestMapping("${buho.path:/filters}")
public class BuhoApi {

    private static final Logger LOG = Logger.getLogger(BuhoApi.class.getName());
    private final BuhoService service;

    /**
     * @param service Servicio donde se encuentra toda la logica de negocia.
     */
    public BuhoApi(BuhoService service) {
        this.service = service;
    }

    /**
     * Find by response entity.
     *
     * @param data the data
     * @return the response entity
     */
    @PostMapping(value = "/findBy", produces = "application/json")
    public ResponseEntity<?> findBy(@RequestBody(required = false) BusquedaModel data, HttpServletRequest request, HttpServletResponse response) {
        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        Object result = null;
        try {
            result = this.service.findAllDinamic(data);
            Utilities.logs(this, data, request, result);
        } catch (Exception e) {
            return error(request != null && request.getRequestURI() != null ? request.getRequestURI() : "/findBy", data, e);
        }
        return new ResponseEntity<>(result, headers, HttpStatus.OK);
    }

    @PostMapping(value = "/findBy/page", produces = "application/json")
    public ResponseEntity<?> findByPage(@RequestBody BusquedaModel data, HttpServletRequest request, HttpServletResponse response) {
        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        Object result = null;
        try {
            result = this.service.findAllDinamic(data, headers);
            Utilities.logs(this, data, request, result);
        } catch (Exception e) {
            return error("/findBy/page", data, e);
        }
        return new ResponseEntity<>(result, headers, HttpStatus.OK);
    }

    @PostMapping(value = "/findBy/count", produces = "application/json")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Long> findByCount(@RequestBody BusquedaModel data, HttpServletRequest request, HttpServletResponse response) {
        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        Long result = 0L;
        try {
            result = this.service.count(data, headers);
            Utilities.logs(this, data, request, result);
        } catch (Exception e) {
            return (ResponseEntity<Long>) error("/findBy/count", data, e);
        }
        return new ResponseEntity<>(result, headers, HttpStatus.OK);
    }

    /** Máximo de la primera columna de {@code columns} (entera) con los filtros; 0 si no hay filas. */
    @PostMapping(value = "/findBy/max", produces = "application/json")
    public ResponseEntity<?> findByMax(@RequestBody BusquedaModel data, HttpServletRequest request, HttpServletResponse response) {
        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        Long result = null;
        try {
            result = this.service.max(data, headers);
            Utilities.logs(this, data, request, result);
        } catch (Exception e) {
            return error("/findBy/max", data, e);
        }
        return new ResponseEntity<>(result, headers, HttpStatus.OK);
    }

    @PostMapping(value = "/findBy/exists", produces = "application/json")
    public ResponseEntity<?> findByExiste(@RequestBody BusquedaModel data, HttpServletRequest request, HttpServletResponse response) {
        Boolean result = false;
        try {
            result = this.service.existe(data);
            Utilities.logs(this, data, request, result);
        } catch (Exception e) {
            return error("/findBy/exists", data, e);
        }
        return new ResponseEntity<>(result, HttpStatus.OK);
    }

    @PostMapping(value = "/save/entiti", produces = "application/json")
    public ResponseEntity<?> saveEntiti(@RequestBody GuardarModel data, HttpServletRequest request, HttpServletResponse response) {
        Object result = null;
        try {
            result = this.service.saveEntiti(data);
            Utilities.logs(this, data, request, result);
        } catch (Exception e) {
            return error("/save/entiti", data, e);
        }
        return new ResponseEntity<>(result, HttpStatus.OK);
    }

    @PostMapping(value = "/save/entiti/map", produces = "application/json")
    public ResponseEntity<?> saveEntitiMap(@RequestBody GuardarModel data, HttpServletRequest request, HttpServletResponse response) {
        Object result = null;
        try {
            if (data.getDataMap() != null) {
                data.setData(Utilities.toJson(data.getDataMap()));
            }
            result = this.service.saveEntitiMap(data);
            Utilities.logs(this, data, request, result);
        } catch (Exception e) {
            return error("/save/entiti/map", data, e);
        }
        return new ResponseEntity<>(result, HttpStatus.OK);
    }

    @PostMapping(value = "/eliminar/entiti", produces = "application/json")
    public ResponseEntity<?> eliminar(@RequestBody GuardarModel data, HttpServletRequest request, HttpServletResponse response) {
        Object result = null;
        try {
            result = this.service.delete(data);
            Utilities.logs(this, data, request, result);
        } catch (Exception e) {
            return error("/eliminar/entiti", data, e);
        }
        return new ResponseEntity<>(result, HttpStatus.OK);
    }

    /**
     * Respuesta de error con la cabecera {@code error}: 403 si la operación está deshabilitada,
     * 409 en otro caso. La cabecera lleva el motivo de un filtro inválido (entidad, campo y
     * comparador, sin valores) o solo el tipo de error, nunca datos de la petición.
     */
    private ResponseEntity<?> error(String ruta, Object data, Exception e) {
        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        HttpStatus estado = HttpStatus.CONFLICT;
        String mensaje;
        if (e instanceof OperacionNoPermitidaException) {
            estado = HttpStatus.FORBIDDEN;
            mensaje = e.getMessage();
            LOG.log(Level.WARNING, ruta + ": " + mensaje);
        } else if (e instanceof FiltroInvalidoException) {
            mensaje = e.getMessage();
            LOG.log(Level.WARNING, ruta + ": " + mensaje);
        } else {
            mensaje = "Error al procesar " + ruta + " (" + causaRaiz(e).getClass().getSimpleName() + ")";
            LOG.log(Level.SEVERE, ruta + ": " + Utilities.describir(data), e);
        }
        if (mensaje == null || mensaje.isBlank()) {
            mensaje = "Error al procesar " + ruta + " (" + causaRaiz(e).getClass().getSimpleName() + ")";
        }
        headers.add("error", mensaje.replaceAll("[\\r\\n\\t]+", " ").trim());
        return new ResponseEntity<>(headers, estado);
    }

    private static Throwable causaRaiz(Throwable e) {
        Throwable c = e;
        int n = 0;
        while (c.getCause() != null && c.getCause() != c && n++ < 20) {
            c = c.getCause();
        }
        return c;
    }
}
