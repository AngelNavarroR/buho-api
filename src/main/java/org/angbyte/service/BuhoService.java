package org.angbyte.service;


import org.angbyte.config.BuhoProperties;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.GuardarModel;
import org.angbyte.model.Respuesta;
import org.angbyte.repositories.BuhoPersistable;
import org.angbyte.repositories.FiltroInvalidoException;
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

    public Object find(BusquedaModel data) {
        try {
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
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
        }
        return null;
    }

    public Object findAllDinamic(BusquedaModel data) {
        try {
            List<Object> rs = repository.findAllDinamic(data);
            if (Utilities.isNotEmpty(rs)) {
                if (buhoProperties.isDebug()) {
                    LOG.log(Level.INFO, "Resultados de la busqueda: " + rs.size() + " unico resultado: " + data.getUnicoResultado() + " gson: " + data.getGson());
                }
                if (data.getUnicoResultado()) {
                    if (data.getGson()) {
                        return Utilities.toObjecttoHashMap(rs.get(0), data.getIgnoreFieldsGson(), data.getIgnoreClassGson());
                    } else {
                        return rs.get(0);
                    }
                } else {
                    return getResultGson(data, rs);
                }
            } else {
                if (buhoProperties.isDebug()) {
                    LOG.log(Level.INFO, "Resultados de la busqueda: " + rs.size() + " unico resultado: " + data.getUnicoResultado() + " gson: " + data.getGson());
                }
                // Sin resultados: un LISTADO vacio se devuelve como [], no como null. Devolviendo
                // null, el controlador responde 200 con el CUERPO VACIO y el cliente no puede
                // distinguir "no hay datos" de "algo fallo" -- es lo que dejaba a las grillas con
                // las filas de la busqueda anterior en pantalla.
                // Con unicoResultado si se devuelve null: ahi el null SIGNIFICA "no encontrado" y
                // cambiarlo rompeatria a quien lo consulta.
                if (!Boolean.TRUE.equals(data.getUnicoResultado())) {
                    return getResultGson(data, rs);
                }
            }
        } catch (Exception e) {
            // El error NO se traga: subiendolo, el catch de BuhoApi responde 409 con el detalle en
            // la cabecera `error`, que es justo para lo que existe. Antes se registraba aqui y se
            // devolvia null, o sea un 200 vacio indistinguible de una busqueda sin resultados.
            if (!(e instanceof FiltroInvalidoException)) {
                LOG.log(Level.SEVERE, "", e);
            }
            throw e instanceof RuntimeException ? (RuntimeException) e : new IllegalStateException(e.getMessage(), e);
        }
        return null;
    }

    /**
     * Busqueda paginada.
     *
     * <p><b>Un fallo aqui NO se traga.</b> Antes, cualquier excepcion se imprimia y el metodo
     * devolvia null, con lo que el cliente recibia un <b>200 con el cuerpo vacio</b>: exactamente
     * lo mismo que una busqueda sin resultados. Una consulta rota se veia como "no hay datos", y
     * quien pinta una grilla no tenia forma de saber que habia fallado. Dejando subir la
     * excepcion, {@code BuhoApi.findByPage} responde 409 con el detalle en la cabecera
     * {@code error}, que es justo para lo que ese catch existe.
     *
     * <p>El repositorio devuelve null solo cuando el mismo atrapo un error (deja el detalle en la
     * cabecera {@code Error}); una busqueda sin filas devuelve lista vacia y sale como {@code []}.
     */
    public Object findAllDinamic(BusquedaModel data, MultiValueMap<String, String> headers) {
        List<Object> allDinamic = repository.findAllDinamic(data, headers);
        if (allDinamic == null) {
            List<String> detalle = headers != null ? headers.get("Error") : null;
            throw new IllegalStateException("La busqueda paginada fallo"
                    + (detalle != null && !detalle.isEmpty() ? ": " + detalle.get(0) : "."));
        }
        return getResultGson(data, allDinamic);
    }

    public Object saveEntiti(GuardarModel data) {
        try {
            return repository.save(data);
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
        }
        return null;
    }

    public Boolean existe(BusquedaModel data) {
        try {
            boolean exists = repository.exists(data);
            return exists;
        } catch (FiltroInvalidoException e) {
            throw e;
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
        }
        return false;
    }

    /**
     * Si tiene id se envia a actualizar caso contrario solo se actualiza,
     *
     * @param entiti entidad que se va a enviar a actualizar o guardar.
     * @return Obejto persistido
     */
    public Object save(Object entiti) {
        try {
            Object rsd = repository.saveEntity(entiti);
            return rsd;
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
        }
        return null;
    }

    /**
     * Si tiene id se envia a actualizar caso contrario solo se actualiza,
     *
     * @param entities entidad que se va a enviar a actualizar o guardar.
     * @return Obejto persistido
     */
    public Collection saveAll(Collection entities) {
        try {
            Collection rsd = repository.saveAll(entities);
            return rsd;
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
        }
        return null;
    }

    public Long max(BusquedaModel data, MultiValueMap<String, String> headers) {
        try {
            Long rsd = repository.max(data);
            return rsd;
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
        }
        return 0l;
    }

    /**
     * Puede recibir una lista o un solo objeto
     *
     * @param entity
     * @return
     */
    public Object delete(GuardarModel entity) {
        try {
            boolean delete = repository.deleteModelAll(entity);
            Respuesta respuestaWs = new Respuesta();
            respuestaWs.setEstado(delete);
            return respuestaWs;
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
            return null;
        }
    }

    /**
     * Puede recibir una lista o un solo objeto
     *
     * @param entities
     * @return
     */
    public boolean deleteAll(Collection entities) {
        try {
            boolean delete = repository.deleteAll(entities);
            return delete;
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
            return false;
        }
    }


    public Long count(BusquedaModel data, MultiValueMap<String, String> headers) {
        try {
            Long rsd = repository.count(data);
            return rsd;
        } catch (FiltroInvalidoException e) {
            throw e;
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "", e);
        }
        return 0l;
    }
}