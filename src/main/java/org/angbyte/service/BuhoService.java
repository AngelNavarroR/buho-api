package org.angbyte.service;


import org.angbyte.config.BuhoProperties;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.GuardarModel;
import org.angbyte.model.Respuesta;
import org.angbyte.repositories.BuhoPersistable;
import org.angbyte.repositories.FiltroInvalidoException;
import org.angbyte.repositories.OperacionNoPermitidaException;
import org.angbyte.utils.Utilities;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.MultiValueMap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

@Service
public class BuhoService {

    private final BuhoPersistable repository;
    private final BuhoProperties buhoProperties;
    private final Logger LOG = Logger.getLogger(BuhoService.class.getName());

    @Autowired
    public BuhoService(BuhoProperties buhoProperties, BuhoPersistable repository) {
        this.buhoProperties = buhoProperties;
        this.repository = repository;
    }

    private Object getResultGson(BusquedaModel data, List rs) {
        if (data.getGson()) {
            if (Utilities.isNotEmpty(data.getIgnoreClassGsonw())) {
                if (Utilities.isEmpty(data.getIgnoreClassGson())) {
                    data.setIgnoreClassGson(new ArrayList<>());
                }
                for (String nameCl : data.getIgnoreClassGsonw()) {
                    Class clazz = repository.getEntityClass(nameCl);
                    if (clazz != null) {
                        data.getIgnoreClassGson().add(clazz);
                    }
                }
            }
            return Utilities.toObjecttoHashMap(rs, data.getIgnoreFieldsGson(), data.getIgnoreClassGson());
        } else {
            return rs;
        }
    }

    /** Primer resultado (o mapa con gson); un error sube. */
    public Object find(BusquedaModel data) {
        Object rs = repository.find(data);
        if (buhoProperties.isDebug()) {
            LOG.log(Level.INFO, "Resultados de la busqueda: " + (rs == null ? 0 : 1) + " unico resultado: " + data.getUnicoResultado() + " gson: " + data.getGson());
        }
        if (data.getUnicoResultado()) {
            if (data.getGson()) {
                return Utilities.toObjecttoHashMap(rs, data.getIgnoreFieldsGson(), data.getIgnoreClassGson());
            } else {
                return rs;
            }
        } else {
            return Utilities.toObjecttoHashMap(rs, data.getIgnoreFieldsGson(), data.getIgnoreClassGson());
        }
    }

    /**
     * Búsqueda sin paginar. Un error sube (BuhoApi responde 409 con la cabecera {@code error}).
     * Sin resultados: [] para un listado y null con unicoResultado (null = no encontrado).
     */
    public Object findAllDinamic(BusquedaModel data) {
        List<Object> rs = repository.findAllDinamic(data);
        if (rs == null) {
            rs = new ArrayList<>();
        }
        if (buhoProperties.isDebug()) {
            LOG.log(Level.INFO, "Resultados de la busqueda: " + rs.size() + " unico resultado: " + data.getUnicoResultado() + " gson: " + data.getGson());
        }
        if (Boolean.TRUE.equals(data.getUnicoResultado())) {
            if (rs.isEmpty()) {
                return null;
            }
            return data.getGson()
                    ? Utilities.toObjecttoHashMap(rs.get(0), data.getIgnoreFieldsGson(), data.getIgnoreClassGson())
                    : rs.get(0);
        }
        return getResultGson(data, rs);
    }

    /**
     * Busqueda paginada. Un error sube y {@code BuhoApi.findByPage} responde 409 con el detalle
     * en la cabecera {@code error}; una busqueda sin filas sale como {@code []}.
     */
    public Object findAllDinamic(BusquedaModel data, MultiValueMap<String, String> headers) {
        List<Object> allDinamic = repository.findAllDinamic(data, headers);
        if (allDinamic == null) {
            throw new IllegalStateException("La busqueda paginada fallo.");
        }
        return getResultGson(data, allDinamic);
    }

    /** Con buho.escritura.habilitada=false, la escritura por REST responde 403. */
    private void exigirEscritura() {
        if (buhoProperties != null && !buhoProperties.getEscritura().isHabilitada()) {
            throw new OperacionNoPermitidaException("La escritura por REST esta deshabilitada (buho.escritura.habilitada=false)");
        }
    }

    /** /save/entiti; un error sube. */
    public Object saveEntiti(GuardarModel data) {
        exigirEscritura();
        return repository.save(data);
    }

    /** /save/entiti/map: con id existente cambia solo las claves de dataMap; un error sube. */
    public Object saveEntitiMap(GuardarModel data) {
        exigirEscritura();
        return repository.saveParcial(data);
    }

    public Boolean existe(BusquedaModel data) {
        return repository.exists(data);
    }

    /**
     * Si tiene id se envia a actualizar caso contrario solo se actualiza,
     *
     * @param entiti entidad que se va a enviar a actualizar o guardar.
     * @return Obejto persistido
     */
    public Object save(Object entiti) {
        return repository.saveEntity(entiti);
    }

    /**
     * Si tiene id se envia a actualizar caso contrario solo se actualiza,
     *
     * @param entities entidad que se va a enviar a actualizar o guardar.
     * @return Obejto persistido
     */
    public Collection saveAll(Collection entities) {
        return repository.saveAll(entities);
    }

    public Long max(BusquedaModel data, MultiValueMap<String, String> headers) {
        return repository.max(data);
    }

    /**
     * Puede recibir una lista o un solo objeto; un error sube.
     *
     * @param entity
     * @return
     */
    public Object delete(GuardarModel entity) {
        exigirEscritura();
        boolean delete = repository.deleteModelAll(entity);
        Respuesta respuestaWs = new Respuesta();
        respuestaWs.setEstado(delete);
        return respuestaWs;
    }

    /**
     * Puede recibir una lista o un solo objeto; un error sube.
     *
     * @param entities
     * @return
     */
    public boolean deleteAll(Collection entities) {
        return repository.deleteAll(entities);
    }


    public Long count(BusquedaModel data, MultiValueMap<String, String> headers) {
        return repository.count(data);
    }
}
