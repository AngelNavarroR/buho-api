package org.angbyte.repositories;


import jakarta.annotation.PostConstruct;
import jakarta.persistence.*;
import jakarta.persistence.criteria.*;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.SingularAttribute;
import org.angbyte.config.BuhoProperties;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.EjecucionFuncion;
import org.angbyte.model.GuardarModel;
import org.angbyte.model.Respuesta;
import org.angbyte.utils.AvisoIndice;
import org.angbyte.utils.BuhoCache;
import org.angbyte.utils.Messages;
import org.angbyte.utils.Utilities;
import org.hibernate.Hibernate;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.ClassUtils;
import org.springframework.util.MultiValueMap;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.angbyte.model.ValorNoConvertibleException;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

@Repository
public class BuhoPersistableImpl<T> implements BuhoPersistable {

    private static final int DEFAULT_FETCH_SIZE = 500;
    private static final int DEFAULT_QUERY_TIMEOUT_MS = 10000;
    private static final int JDBC_BATCH_SIZE = 50;
    /** Tope de segmentos de una ruta con punto (a.b.c...). */
    private static final int MAX_SEGMENTOS_RUTA = 6;
    /** Tope de anidamiento de condiciones (OR/AND/CASE) y de JSON de filtros. */
    private static final int MAX_PROFUNDIDAD = Utilities.PROFUNDIDAD_MAXIMA;
    private static final Pattern IDENTIFICADOR = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    /** Primer argumento literal que admiten date_trunc y extract. */
    private static final Set<String> UNIDADES_FECHA = Set.of("year", "quarter", "month", "week", "day",
            "hour", "minute", "second", "dow", "doy", "epoch");
    /** Comparadores que no llevan valores. */
    private static final Set<String> SIN_VALORES = Set.of("ISNULL", "IS_NULL", "ISNOTNULL", "IS_NOT_NULL",
            "ISEMPTY", "IS_EMPTY", "ISNOTEMPTY", "IS_NOT_EMPTY");
    private static final Set<Class<?>> ENTEROS = Set.of(Long.class, long.class, Integer.class, int.class,
            Short.class, short.class, Byte.class, byte.class, BigInteger.class);
    /** Nivel de anidamiento de getPredicateField en el hilo actual. */
    private static final ThreadLocal<int[]> PROFUNDIDAD = ThreadLocal.withInitial(() -> new int[1]);


    private static final String ENTITY_PREFIX = "entitys_";
    private static final String CLASS_TRANSLATION_PREFIX = "clazz_trans_";
    private final static Logger LOGGER = Logger.getLogger(BuhoPersistableImpl.class.getName());
    private final BuhoProperties buhoProperties;
    private final BuhoCache cache;
    @PersistenceContext
    private EntityManager entityManager;
    private Map<Long, Map<String, EntityType>> entityTypes;
    /**
     * Cache de conteo (mejora #count, sin triggers): evita re-ejecutar el COUNT cuando ni los
     * filtros ni los datos de la tabla cambiaron. Clave = entidad|hashFiltros, valor =
     * [tokenCambio, total]. El token de cambio sale de pg_stat_user_tables: cualquier
     * INSERT/UPDATE/DELETE sobre la tabla (incluso externo a la app) lo modifica e invalida
     * la entrada de forma natural, así que el lazy aprovecha el cache sin polling ni socket.
     */
    private final Map<String, long[]> countCache = new java.util.concurrent.ConcurrentHashMap<>();
    /** true si la base es PostgreSQL; null hasta el primer conteo. */
    private volatile Boolean esPostgres;
    private Map<Long, Map<String, Object>> joinMappings;
    @Autowired
    private ApplicationContext applicationContext;


    public BuhoPersistableImpl(BuhoCache cache, BuhoProperties buhoProperties) {
        this.cache = cache;
        this.buhoProperties = buhoProperties;
    }

    /**
     * Initializes the repository and sets up entity model caching.
     */
    @PostConstruct
    public void init() {
        refreshEntityModelCache(null);
        // Bean singleton: lo tocan todas las peticiones a la vez. Con LinkedHashMap saltaba
        // ConcurrentModificationException en computeIfAbsent (PROD 29-sep-2026).
        joinMappings = new java.util.concurrent.ConcurrentHashMap<>();
        entityTypes = new java.util.concurrent.ConcurrentHashMap<>();
    }

    protected EntityManager getEntityManager() {
        return entityManager;
    }

    protected Long getIdTrans() {
        // Unico por peticion: con Math.random() dos peticiones simultaneas podian compartir id y pisarse los joins.
        long id = SECUENCIA_TRANS.incrementAndGet();
        if ((id & 1023) == 0) {
            // Purga lo que no se limpio (excepciones, getEntityClass/saveUpdate): peticiones de hace >5000 ids ya terminaron.
            long limite = id - 5000;
            joinMappings.keySet().removeIf(k -> k < limite);
            entityTypes.keySet().removeIf(k -> k < limite);
        }
        return id;
    }

    private static final java.util.concurrent.atomic.AtomicLong SECUENCIA_TRANS = new java.util.concurrent.atomic.AtomicLong();

    /**
     * Refreshes the cache with entity models from the EntityManager.
     * Creates a mapping of entity names to their corresponding EntityType.
     *
     * @return
     */
    private EntityType refreshEntityModelCache(String entityName) {
        try {
            if (entityManager == null) {
                LOGGER.log(Level.WARNING, "EntityManager is not initialized");
                return null;
            }
            AtomicReference<EntityType> entityTypeC = new AtomicReference<>();
            StringBuffer sb = new StringBuffer();
            AtomicReference<Integer> count = new AtomicReference<>(0);
            entityManager.getMetamodel().getEntities().forEach(entityType -> {
                String cacheKey = ENTITY_PREFIX + entityType.getName();
                if (entityType.getName().equalsIgnoreCase(entityName)) {
                    entityTypeC.set(entityType);
                }
                if (!cache.containsKey(cacheKey)) {
                    cache.add(cacheKey, entityType);
                    if (buhoProperties.isDebug()) sb.append(entityType.getName()).append(", ");
                }
                count.getAndSet(count.get() + 1);
            });

            if (buhoProperties.isDebug()) LOGGER.log(Level.INFO, "Entity Models Cache: {0} entidades agregadas a la cache {1}", new Object[]{sb.toString(), count});

            return entityTypeC.get();
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error refreshing entity model cache", e);
        }
        return null;
    }

    private void removeTranssaction(Long transactionId) {
        joinMappings.remove(transactionId);
        entityTypes.remove(transactionId);
    }

    private boolean isMultiColumnQuery(BusquedaModel searchCriteria) {
        return (searchCriteria.getFunctions() != null && !searchCriteria.getFunctions().isEmpty())
               || (searchCriteria.getColumns() != null && !searchCriteria.getColumns().isEmpty());
    }

    private EntityType<?> getEntityTypeFromCache(String entityName, Long idTrans) {
        Map<String, EntityType> transCache = entityTypes.computeIfAbsent(idTrans, k -> new LinkedHashMap<>());
        if (transCache.containsKey(entityName)) {
            return transCache.get(entityName);
        }

        String nameEntiti = ENTITY_PREFIX + entityName;
        EntityType<?> entityType = null;
        if (!cache.containsKey(nameEntiti)) {
            entityType = this.refreshEntityModelCache(entityName);
            Utilities.logs(this, "Iniciando cache de Entities: ");
        }
        Utilities.logs(this, "Buscando cache " + nameEntiti + " Entities en cache: " + cache.size());
        if (entityType == null) {
            entityType = (EntityType<?>) cache.get(nameEntiti);
        }
        if (entityType != null) {
            transCache.put(entityName, entityType);
        }
        return entityType;
    }

    /** true si la entidad está en buho.entidades-permitidas (o la lista está vacía). */
    private boolean entidadPermitida(String nombre) {
        List<String> permitidas = buhoProperties == null ? null : buhoProperties.getEntidadesPermitidas();
        if (permitidas == null || permitidas.isEmpty()) {
            return true;
        }
        for (String p : permitidas) {
            if (p != null && p.trim().equalsIgnoreCase(nombre)) {
                return true;
            }
        }
        return false;
    }

    /** Entidad raíz de una lectura: debe existir en el modelo y estar permitida; si no, 409. */
    private EntityType<?> entidadRaiz(String nombre, Long idTrans) {
        if (nombre == null || nombre.isBlank()) {
            throw new FiltroInvalidoException("Falta la entidad de la busqueda", null);
        }
        EntityType<?> o = getEntityTypeFromCache(nombre, idTrans);
        if (o == null || o.getJavaType() == null) {
            throw entidadNoEncontrada(nombre);
        }
        if (!entidadPermitida(o.getName())) {
            throw new FiltroInvalidoException(limpiar("Entidad no permitida: " + nombre), null);
        }
        return o;
    }

    /** Entidad de una escritura: si no existe, 409; si no está permitida, 403. */
    private EntityType<?> entidadEscritura(String nombre, Long idTrans) {
        if (nombre == null || nombre.isBlank()) {
            throw new FiltroInvalidoException("Falta la entidad a guardar o eliminar", null);
        }
        EntityType<?> o = getEntityTypeFromCache(nombre, idTrans);
        if (o == null || o.getJavaType() == null) {
            throw entidadNoEncontrada(nombre);
        }
        if (!entidadPermitida(o.getName())) {
            throw new OperacionNoPermitidaException(limpiar("Escritura no permitida sobre " + nombre));
        }
        return o;
    }

    /** Texto apto para log y cabecera: sin saltos de línea y recortado a 300 caracteres. */
    private static String limpiar(String s) {
        String r = s == null ? "" : s.replaceAll("[\\r\\n\\t]+", " ");
        return r.length() > 300 ? r.substring(0, 300) : r;
    }

    /**
     * Valida una ruta (a.b.c): no vacía, hasta {@value #MAX_SEGMENTOS_RUTA} segmentos y cada uno
     * un identificador simple.
     */
    private void validarRuta(String entidad, String ruta) {
        if (ruta == null || ruta.isBlank()) {
            throw filtroInvalido(entidad, "", null, "ruta vacia", null);
        }
        String[] partes = ruta.split("\\.", -1);
        if (partes.length > MAX_SEGMENTOS_RUTA) {
            throw filtroInvalido(entidad, ruta, null, "la ruta pasa de " + MAX_SEGMENTOS_RUTA + " segmentos", null);
        }
        for (String p : partes) {
            if (!esIdentificadorJava(p)) {
                throw filtroInvalido(entidad, ruta, null, "ruta no valida", null);
            }
        }
    }

    /** Nombre de atributo Java (admite letras con tilde, como el compilador). */
    private static boolean esIdentificadorJava(String s) {
        if (s == null || s.isEmpty() || !Character.isJavaIdentifierStart(s.charAt(0))) {
            return false;
        }
        for (int i = 1; i < s.length(); i++) {
            if (!Character.isJavaIdentifierPart(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Path de una ruta (a.b.c) desde la raíz; si la ruta o el campo no existen, 409. */
    private Path<?> resolverRuta(Long idTrans, String ruta, Root from) {
        String entidad = from.getJavaType().getSimpleName();
        From join = createJoin(idTrans, ruta, from);
        String campo = Utilities.getUltimaPosicion(ruta, "\\.");
        try {
            return join.get(campo);
        } catch (RuntimeException e) {
            throw filtroInvalido(entidad, ruta, null, "campo inexistente", e);
        }
    }

    /** Timeout de {@value #DEFAULT_QUERY_TIMEOUT_MS} ms y solo lectura. */
    private void aplicarTimeout(TypedQuery<?> tq) {
        tq.setHint("org.hibernate.readOnly", Boolean.TRUE);
        try {
            org.hibernate.query.Query<?> hq = tq.unwrap(org.hibernate.query.Query.class);
            hq.setReadOnly(true);
            hq.setTimeout(Math.max(1, DEFAULT_QUERY_TIMEOUT_MS / 1000));
        } catch (RuntimeException e) {
            LOGGER.log(Level.FINE, "No se pudo poner timeout a la consulta: " + e.getClass().getSimpleName(), e);
        }
    }

    /** first y pageSize no negativos; con buho.page-size-maximo, pageSize obligatorio y dentro del tope. */
    private void validarPaginacion(BusquedaModel b) {
        String entidad = b.getEntity();
        if (b.getFirst() != null && b.getFirst() < 0) {
            throw filtroInvalido(entidad, "first", null, "first no puede ser negativo", null);
        }
        if (b.getPageSize() != null && b.getPageSize() < 0) {
            throw filtroInvalido(entidad, "pageSize", null, "pageSize no puede ser negativo", null);
        }
        int tope = buhoProperties == null ? 0 : buhoProperties.getPageSizeMaximo();
        if (tope > 0 && (b.getPageSize() == null || b.getPageSize() > tope)) {
            throw filtroInvalido(entidad, "pageSize", null, "pageSize obligatorio y como maximo " + tope, null);
        }
    }

    /** Consulta tan anidada que agotó la pila: se responde como filtro inválido. */
    private FiltroInvalidoException demasiadoAnidada(String entidad) {
        return new FiltroInvalidoException(limpiar("Consulta demasiado anidada sobre " + entidad), null);
    }

    /** Motivo para la cabecera sin datos del cliente: el de una conversión o el tipo de error. */
    private static String motivoSeguro(Exception e) {
        if (e instanceof ValorNoConvertibleException) {
            return e.getMessage();
        }
        if (e instanceof IllegalArgumentException && e.getMessage() != null
            && e.getMessage().contains("Unable to locate Attribute")) {
            return "campo inexistente (Unable to locate Attribute)";
        }
        return "no se pudo construir el filtro (" + e.getClass().getSimpleName() + ")";
    }

    /** Campo de la clase o de sus padres, accesible; null si no existe o es estático. */
    private static Field campo(Class<?> clase, String nombre) {
        for (Class<?> c = clase; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(nombre);
                if (Modifier.isStatic(f.getModifiers())) {
                    return null;
                }
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException e) {
                // sigue con la clase padre
            }
        }
        return null;
    }

    private void updateJoinMappings(Long transactionId, Class<?> domainClass) {
        Map<String, Object> domainMapping = joinMappings.computeIfAbsent(transactionId, k -> new LinkedHashMap<>());
        domainMapping.put(CLASS_TRANSLATION_PREFIX + transactionId, domainClass);
        Utilities.logs(this, "JoinMappings peticion: " + transactionId);
    }

    private CriteriaQuery<?> createAppropriateQuery(CriteriaBuilder builder, Class<?> domainClass, boolean isMultiColumnQuery) {
        return isMultiColumnQuery ? builder.createTupleQuery() : builder.createQuery(domainClass);
    }

    private TypedQuery<?> criteriaDistinct(BusquedaModel filtros, CriteriaQuery<?> query) {
        try {
            if (Boolean.TRUE.equals(filtros.getDistinct())) {
                query.distinct(true);
            }

            TypedQuery<?> typedQuery = getEntityManager().createQuery(query);

            Optional.ofNullable(filtros.getFirst()).ifPresent(typedQuery::setFirstResult);

            Optional.ofNullable(filtros.getPageSize()).ifPresent(typedQuery::setMaxResults);

            // Hints de alto volumen
            typedQuery.setFlushMode(FlushModeType.COMMIT);
            typedQuery.setHint("org.hibernate.readOnly", Boolean.TRUE);
            typedQuery.setHint("org.hibernate.cacheable", Boolean.FALSE);

            try {
                org.hibernate.query.Query<?> hq = typedQuery.unwrap(org.hibernate.query.Query.class);
                hq.setReadOnly(true);
                hq.setFetchSize(DEFAULT_FETCH_SIZE);
                hq.setTimeout(Math.max(1, DEFAULT_QUERY_TIMEOUT_MS / 1000));
            } catch (RuntimeException e) {
                LOGGER.log(Level.FINE, "No se pudieron poner los hints de la consulta: " + e.getClass().getSimpleName(), e);
            }

            return typedQuery;
        } catch (FiltroInvalidoException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to create TypedQuery", e);
        }
    }

    private void ensureStableOrder(Long idTrans, BusquedaModel busq, Root<?> root) {
        try {
            Map<String, String> orders = busq.getOrders();
            if (orders == null || orders.isEmpty()) return;
            // Con DISTINCT sobre columnas el id no está en la selección y la base rechaza ordenar por él.
            if (!Boolean.FALSE.equals(busq.getDistinct()) && isMultiColumnQuery(busq)) return;

            EntityType<?> entityType = getEntityTypeFromCache(root.getJavaType().getSimpleName(), idTrans);
            if (entityType == null) return;

            String idName = entityType.getId(entityType.getIdType().getJavaType()).getName();

            boolean containsId = orders.keySet().stream().map(k -> Utilities.getUltimaPosicion(k, "\\.")).anyMatch(k -> k.equals(idName));

            if (!containsId) {
                String dir = orders.values().stream().findFirst().orElse("ASC");
                orders.put(idName, dir);
            }
        } catch (Exception e) {
            LOGGER.log(Level.FINE, "ensureStableOrder error", e);
        }
    }

    /**
     * Paginación por cursor: con seek=true exige cursorField y cursorDirection (ASC o DESC). Sin
     * cursorValue es la primera página y no filtra. Cualquier dato del cursor inválido da 409.
     */
    private void applySeekPagination(Long idTrans, BusquedaModel busq, CriteriaBuilder builder, CriteriaQuery<?> query, Root<?> root) {
        if (!Boolean.TRUE.equals(busq.getSeek())) return;
        String entidad = root.getJavaType().getSimpleName();
        if (busq.getCursorField() == null || busq.getCursorField().isBlank() || busq.getCursorDirection() == null) {
            throw filtroInvalido(entidad, "cursorField", null, "seek necesita cursorField y cursorDirection", null);
        }
        String dir = busq.getCursorDirection().trim().toUpperCase(Locale.ROOT);
        if (!"ASC".equals(dir) && !"DESC".equals(dir)) {
            throw filtroInvalido(entidad, "cursorDirection", null, "direccion no valida (ASC o DESC)", null);
        }
        if (busq.getCursorValue() == null) {
            if (busq.getCursorIdValue() != null) {
                throw filtroInvalido(entidad, "cursorIdValue", null, "cursorIdValue sin cursorValue", null);
            }
            return; // primera página
        }
        String key = busq.getCursorField();
        Path campo = resolverRuta(idTrans, key, root);
        Object cursorVal = castToType(entidad, key, campo.getJavaType(), busq.getCursorValue());

        EntityType<?> rootEt = getEntityTypeFromCache(root.getJavaType().getSimpleName(), idTrans);
        SingularAttribute<?, ?> idAttr = rootEt.getId(rootEt.getIdType().getJavaType());
        Path idPath = root.get(idAttr.getName());
        boolean asc = "ASC".equals(dir);

        Predicate seekPredicate;
        Predicate main = asc ? builder.greaterThan(campo, (Comparable) cursorVal) : builder.lessThan(campo, (Comparable) cursorVal);
        Object cursorIdVal = busq.getCursorIdValue();
        if (cursorIdVal != null) {
            Object castIdVal = castToType(entidad, "cursorIdValue", idAttr.getJavaType(), cursorIdVal);
            Predicate tie = asc ? builder.greaterThan(idPath, (Comparable) castIdVal) : builder.lessThan(idPath, (Comparable) castIdVal);
            seekPredicate = builder.or(main, builder.and(builder.equal(campo, cursorVal), tie));
        } else {
            seekPredicate = main;
        }

        Predicate existing = query.getRestriction();
        if (existing != null) {
            query.where(builder.and(existing, seekPredicate));
        } else {
            query.where(seekPredicate);
        }
    }

    /** Valor del cursor convertido al tipo del campo, con las mismas reglas que los filtros; si no, 409. */
    private Object castToType(String entidad, String campo, Class<?> type, Object val) {
        BusquedaModel.WhereCondition wc = new BusquedaModel.WhereCondition("EQ", Collections.singletonList(val));
        wc.setUpper(false);
        wc.setTrim(false);
        try {
            List<Object> l = wc.getValuesCast(type);
            if (l.isEmpty() || !(l.get(0) instanceof Comparable)) {
                throw new ValorNoConvertibleException("valor no convertible a " + type.getSimpleName());
            }
            return l.get(0);
        } catch (ValorNoConvertibleException e) {
            throw filtroInvalido(entidad, campo, null, e.getMessage(), null);
        }
    }


    private <T> List getList(BusquedaModel busq, boolean isTuple, CriteriaQuery query) {
        TypedQuery tq = criteriaDistinct(busq, query);
        if (tq == null) {
            return null;
        }
        List tuples = tq.getResultList();
        if (isTuple) {
            List<Map<String, Object>> resultp = new ArrayList<>();
            for (Tuple single : (List<Tuple>) tuples) {
                Map<String, Object> tempMap = new LinkedHashMap<>();
                single.getElements().forEach((element) -> {
                    String alias = element.getAlias();
                    if (alias != null && !alias.isEmpty()) {
                        tempMap.put(alias, single.get(alias));
                    } else {
                        // Fallback: usar índice si no hay alias
                        int idx = tempMap.size();
                        try {
                            tempMap.put("col_" + idx, single.get(idx));
                        } catch (RuntimeException e) {
                            LOGGER.log(Level.FINE, "Elemento de la tupla sin acceso por indice " + idx + ": " + e.getClass().getSimpleName());
                        }
                    }
                });
                resultp.add(tempMap);
            }
            if (busq.getUnproxy()) {
                Hibernate.unproxy(resultp);
            }
            return (List<T>) resultp;
        } else {
            if (Boolean.TRUE.equals(busq.getResolverDto())) {
                try {
                    Object[] mapper = buscarMapper(busq.getEntity());
                    if (mapper != null) {
                        return (List) ((Method) mapper[1]).invoke(mapper[0], tuples);
                    }
                } catch (Exception e) {
                    LOGGER.log(Level.WARNING, "No se pudo aplicar el mapper toDto de " + busq.getEntity() + ", se devuelven las entidades", e);
                }
                return tuples;
            } else {
                return tuples;
            }
        }
    }

    /**
     * Bean y método toDto(List) del mapper de la entidad (clase que empieza por entidad + "Mapper", sin distinguir mayúsculas),
     * o null si no hay. Recorre las definiciones de beans sin crearlos y guarda el resultado por entidad;
     * avisa una vez cuando no hay mapper.
     */
    private Object[] buscarMapper(String entidad) {
        Object[] encontrado = cache.getMappers().computeIfAbsent(entidad, e -> {
            if (applicationContext != null) {
                String prefijo = e + "Mapper";
                for (String nombre : applicationContext.getBeanDefinitionNames()) {
                    Class<?> tipo = applicationContext.getType(nombre, false);
                    if (tipo == null || !ClassUtils.getUserClass(tipo).getSimpleName().regionMatches(true, 0, prefijo, 0, prefijo.length())) {
                        continue;
                    }
                    for (Method m : ClassUtils.getUserClass(tipo).getMethods()) {
                        Class<?>[] types = m.getParameterTypes();
                        if ("toDto".equals(m.getName()) && types.length > 0 && types[0].equals(List.class)) {
                            LOGGER.log(Level.FINE, "resolverDto: " + e + " usa " + nombre + "." + m.getName());
                            return new Object[]{applicationContext.getBean(nombre), m};
                        }
                    }
                }
            }
            LOGGER.log(Level.WARNING, "resolverDto: no hay un bean " + e + "Mapper con toDto(List); se devuelven las entidades de " + e);
            return new Object[0];
        });
        return encontrado.length == 0 ? null : encontrado;
    }

    /**
     * From sobre el que se lee el último segmento de la ruta (a.b.c -> join a.b). Los joins son
     * LEFT, para que ordenar o seleccionar por una relación nula no quite filas, y se reusan por
     * petición. Una ruta inválida, que no pase por entidades o que llegue a una entidad no
     * permitida responde 409; nunca devuelve null.
     */
    private From createJoin(Long idTrans, String key, Root from) {
        String entidad = from.getJavaType().getSimpleName();
        validarRuta(entidad, key);
        String[] pathParts = key.split("\\.");
        if (pathParts.length <= 1) {
            return from;
        }
        Map<String, Object> j = joinMappings.computeIfAbsent(idTrans, k -> new LinkedHashMap<>());
        From join = from;
        StringBuilder currentPath = new StringBuilder();
        for (int i = 0; i < pathParts.length - 1; i++) {
            String part = pathParts[i];
            if (currentPath.length() > 0) currentPath.append(".");
            currentPath.append(part);
            String currentPathStr = currentPath.toString();

            Object previo = j.get(currentPathStr);
            if (previo instanceof From) {
                join = (From) previo;
                continue;
            }
            Class<?> attributeType;
            try {
                attributeType = join.get(part).getJavaType();
            } catch (RuntimeException e) {
                throw filtroInvalido(entidad, key, null, "ruta inexistente", e);
            }
            boolean isEntity = attributeType.isAnnotationPresent(Entity.class) &&
                               !isBasicType(attributeType) &&
                               !attributeType.isAnnotationPresent(Embeddable.class) &&
                               !attributeType.getSimpleName().endsWith("PK");
            if (!isEntity) {
                throw filtroInvalido(entidad, key, null, "la ruta no pasa por una entidad", null);
            }
            if (!entidadPermitida(nombreEntidad(attributeType))) {
                throw filtroInvalido(entidad, key, null, "la ruta llega a una entidad no permitida", null);
            }
            join = join.join(part, JoinType.LEFT);
            LOGGER.fine("Created JOIN: " + currentPathStr + " -> " + join.getJavaType().getSimpleName());
            j.put(currentPathStr, join);
        }
        return join;
    }

    /** Nombre JPA de la entidad (el de @Entity(name) o el simple de la clase). */
    private String nombreEntidad(Class<?> clase) {
        try {
            return getEntityManager().getMetamodel().entity(clase).getName();
        } catch (RuntimeException e) {
            return clase.getSimpleName();
        }
    }

    private boolean isBasicType(Class<?> clazz) {
        if (clazz.isAnnotationPresent(Embeddable.class) ||
            clazz.isAnnotationPresent(Entity.class)) {
            return false;
        }

        if (clazz.isPrimitive() || isWrapperType(clazz)) {
            return true;
        }

        if (clazz.equals(String.class) || clazz.equals(Character.class)) {
            return true;
        }

        if (clazz.isEnum()) {
            return true;
        }

        if (Number.class.isAssignableFrom(clazz) ||
            clazz.equals(java.math.BigDecimal.class) ||
            clazz.equals(java.math.BigInteger.class)) {
            return true;
        }

        if (isTemporalType(clazz)) {
            return true;
        }

        if (clazz.equals(java.util.UUID.class) ||
            clazz.equals(java.util.Locale.class)) {
            return true;
        }

        return false;
    }

    private boolean isWrapperType(Class<?> clazz) {
        return clazz.equals(Boolean.class) ||
               clazz.equals(Byte.class) ||
               clazz.equals(Short.class) ||
               clazz.equals(Integer.class) ||
               clazz.equals(Long.class) ||
               clazz.equals(Float.class) ||
               clazz.equals(Double.class) ||
               clazz.equals(Character.class);
    }

    private boolean isTemporalType(Class<?> clazz) {
        return java.util.Date.class.isAssignableFrom(clazz) ||
               java.time.temporal.Temporal.class.isAssignableFrom(clazz) ||
               clazz.equals(java.time.LocalDate.class) ||
               clazz.equals(java.time.LocalDateTime.class) ||
               clazz.equals(java.time.LocalTime.class) ||
               clazz.equals(java.time.OffsetDateTime.class) ||
               clazz.equals(java.time.ZonedDateTime.class) ||
               clazz.equals(java.time.Instant.class) ||
               clazz.equals(java.time.Year.class) ||
               clazz.equals(java.time.Month.class) ||
               clazz.equals(java.time.YearMonth.class);
    }


    /** GROUP BY de groupsBy; una clave vacía o inexistente responde 409. */
    private void processGroupBy(Long idTrans, BusquedaModel busq, CriteriaQuery query, Root from) {
        if (busq.getGroupsBy() == null || busq.getGroupsBy().isEmpty()) {
            return;
        }
        List<Expression<?>> groups = new ArrayList<>(busq.getGroupsBy().size());
        for (String key : busq.getGroupsBy()) {
            groups.add(resolverRuta(idTrans, key, from));
        }
        query.groupBy(groups);
        Utilities.logs(this, "Procesando grupos de agrupacion");
    }

    /**
     * Procesa el mapa de parametro con los ordenamientos para realizar la consulta.
     *
     * @param idTrans
     * @param builder Permite crear las predicados para la conculta.
     * @param from    Root donde se va realizar la selección de la tabla.
     * @param orders  Mapa de parametros con los filtro para los predicados.
     * @param query   Objeto con selección de la tabla
     */
    private void processOrderBY(Long idTrans, CriteriaBuilder builder, Root from, Map<String, String> orders, CriteriaQuery query) {
        if (orders == null || orders.isEmpty()) {
            return;
        }
        String entidad = from.getJavaType().getSimpleName();
        List<Order> ordersby = new ArrayList<>(orders.size());
        for (Map.Entry<String, String> entry : orders.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey();
            String ruta = key;
            String func = null;
            int dosPuntos = key.indexOf(':');
            if (dosPuntos >= 0) {
                ruta = key.substring(0, dosPuntos);
                func = key.substring(dosPuntos + 1);
            }
            String dir = entry.getValue() == null ? "" : entry.getValue().trim().toUpperCase(Locale.ROOT);
            if (!"ASC".equals(dir) && !"DESC".equals(dir)) {
                throw filtroInvalido(entidad, ruta, null, "direccion de orden no valida (ASC o DESC)", null);
            }
            Expression e = resolverRuta(idTrans, ruta, from);
            if (func != null) {
                e = funcionDeOrden(entidad, ruta, func, builder, e);
            }
            ordersby.add("ASC".equals(dir) ? builder.asc(e) : builder.desc(e));
        }
        query.orderBy(ordersby);
        Utilities.logs(this, "Procesando ordenaciones " + ordersby.size());
    }

    /** Función de un orden "campo:func": length, trim o las dos juntas; otra responde 409. */
    private Expression funcionDeOrden(String entidad, String ruta, String func, CriteriaBuilder builder, Expression e) {
        String f = func.trim().toLowerCase(Locale.ROOT);
        boolean length = f.contains("length");
        boolean trim = f.contains("trim");
        String resto = f.replace("length", "").replace("trim", "").replaceAll("[^a-z]", "");
        if (!resto.isEmpty() || (!length && !trim)) {
            throw filtroInvalido(entidad, ruta, null, "funcion de orden no permitida (length o trim)", null);
        }
        if (length && trim) {
            return builder.length(builder.trim(e));
        }
        return length ? builder.length(e) : builder.trim(e);
    }

    /**
     * SELECT de la consulta. En functions, clave igual al valor es una proyección (la ruta debe
     * existir); clave distinta es una función de buho.funciones-permitidas cuyos argumentos son
     * rutas (date_trunc y extract admiten además la unidad como primer argumento). En columns,
     * cada ruta sale con su nombre como alias. Una ruta o función inválida responde 409; nunca
     * se cambia por un literal ni por la entidad entera.
     */
    private void processFunction(Long idTrans, BusquedaModel busq, CriteriaBuilder builder, CriteriaQuery query, Root from) {
        String entidad = from.getJavaType().getSimpleName();
        if (busq.getFunctions() != null && busq.getFunctions().size() > 0) {
            List<Selection<?>> multSele = new ArrayList<>(busq.getFunctions().size());
            for (Map.Entry<String, Object> f : busq.getFunctions().entrySet()) {
                String key = f.getKey();
                Object value = f.getValue();
                if (key == null || value == null) {
                    throw filtroInvalido(entidad, "functions", null, "funcion o columna vacia", null);
                }
                List<Object> vals = new ArrayList<>();
                if (value instanceof Collection) {
                    vals.addAll((Collection<?>) value);
                } else {
                    vals.add(value.toString());
                }
                if (vals.isEmpty()) {
                    throw filtroInvalido(entidad, "functions", null, "funcion sin columnas", null);
                }
                if (key.equalsIgnoreCase(value.toString())) {
                    for (Object ob : vals) {
                        multSele.add(resolverRuta(idTrans, String.valueOf(ob), from));
                    }
                    continue;
                }
                String nombre = funcionPermitida(entidad, key);
                Expression[] c = new Expression[vals.size()];
                for (int i = 0; i < vals.size(); i++) {
                    String arg = String.valueOf(vals.get(i)).trim();
                    if (i == 0 && ("date_trunc".equals(nombre) || "extract".equals(nombre))
                        && UNIDADES_FECHA.contains(arg.toLowerCase(Locale.ROOT))) {
                        c[i] = builder.literal(arg.toLowerCase(Locale.ROOT));
                    } else {
                        c[i] = resolverRuta(idTrans, arg, from);
                    }
                }
                multSele.add(builder.function(nombre, Object.class, c));
            }
            query.multiselect(multSele);
            Utilities.logs(this, "Procesando columnas");
        } else if (busq.getColumns() != null && !busq.getColumns().isEmpty()) {
            // columns: SELECT de las rutas indicadas (admite joins "propietario.predio.claveCat"),
            // con el nombre completo como alias; el resultado es List<Map<String, Object>>.
            List<Selection<?>> selections = new ArrayList<>(busq.getColumns().size());
            for (String col : busq.getColumns()) {
                selections.add(resolverRuta(idTrans, col, from).alias(col));
            }
            query.multiselect(selections);
            Utilities.logs(this, "Procesando columns: " + busq.getColumns().size() + " columnas seleccionadas");
        } else {
            Utilities.logs(this, "Procesando toda la entidad");
            query.select(from);
        }
    }

    /**
     * Nombre canónico (minúsculas) de una función de buho.funciones-permitidas. Debe ser un
     * identificador simple y estar en la lista, sin distinguir mayúsculas; si no, 409.
     */
    private String funcionPermitida(String entidad, String nombre) {
        String n = nombre == null ? "" : nombre.trim();
        if (!IDENTIFICADOR.matcher(n).matches()) {
            throw filtroInvalido(entidad, "functions", null, "nombre de funcion no valido", null);
        }
        List<String> permitidas = buhoProperties == null ? null : buhoProperties.getFuncionesPermitidas();
        if (permitidas != null) {
            for (String p : permitidas) {
                if (p != null && p.trim().equalsIgnoreCase(n)) {
                    return p.trim().toLowerCase(Locale.ROOT);
                }
            }
        }
        throw filtroInvalido(entidad, "functions", null, "funcion no permitida: " + n, null);
    }

    /**
     * Procesa el mapa de parametro con los filtras para realizar los predicados de la consulta.
     *
     * @param idTrans
     * @param builder Permite crear las predicados para la conculta.
     * @param from    Root donde se va realizar la selección de la tabla.
     * @param filtros Mapa de parametros con los filtro para los predicados.
     * @param query   Objeto con selección de la tabla
     * @return
     */
    private Predicate[] processWhere(Long idTrans, CriteriaBuilder builder, Root from, Map<String, Object> filtros, CriteriaQuery query) {
        if (filtros == null || filtros.isEmpty()) {
            Utilities.logs(this, "Predicates agregados al query 0");
            return new Predicate[0];
        }
        String entidad = from.getJavaType().getSimpleName();
        List<Predicate> predicates = new ArrayList<>(filtros.size());
        for (Map.Entry<String, Object> entry : filtros.entrySet()) {
            String key = entry.getKey();
            BusquedaModel.WhereCondition condicion = condicionAnidada(entidad, key, entry.getValue());
            if (condicion == null) {
                throw filtroInvalido(entidad, key, null, "condicion no reconocida", null);
            }
            From join = createJoin(idTrans, key, from);
            String nameField = Utilities.getUltimaPosicion(key, "\\.");
            Predicate findProperty;
            try {
                findProperty = getPredicateField(idTrans, builder, nameField, join, condicion, from, null);
            } catch (FiltroInvalidoException e) {
                throw e;
            } catch (Exception e) {
                throw filtroInvalido(entidad, key, condicion, motivoSeguro(e), e);
            }
            if (findProperty == null) {
                throw filtroInvalido(entidad, key, condicion, "no se pudo construir el filtro", null);
            }
            predicates.add(findProperty);
        }
        Predicate[] result = predicates.toArray(new Predicate[0]);
        query.where(result);
        Utilities.logs(this, "Predicates agregados al query : " + predicates.size());
        return result;
    }

    /**
     * Predicado de una condición sobre {@code join.nameField}. Lleva la cuenta del anidamiento
     * (OR/AND/CASE): pasar de {@value #MAX_PROFUNDIDAD} niveles responde 409.
     */
    private Predicate getPredicateField(Long idTrans, CriteriaBuilder builder, String nameField, From join, BusquedaModel.WhereCondition condicion, Root from, BusquedaModel.WhereCondition condicionPrin) {
        int[] nivel = PROFUNDIDAD.get();
        nivel[0]++;
        try {
            if (nivel[0] > MAX_PROFUNDIDAD) {
                throw filtroInvalido(join.getJavaType().getSimpleName(), nameField, condicion,
                        "condiciones anidadas en mas de " + MAX_PROFUNDIDAD + " niveles", null);
            }
            return predicado(idTrans, builder, nameField, join, condicion, from, condicionPrin);
        } finally {
            nivel[0]--;
        }
    }

    /**
     * Arma el predicado. Un campo que es una relación (@ManyToOne) se compara por su id. Un
     * comparador desconocido, una condición sin valores (salvo IS_NULL y similares) o un valor
     * que no se puede convertir responden 409.
     */
    private Predicate predicado(Long idTrans, CriteriaBuilder builder, String nameField, From join, BusquedaModel.WhereCondition condicion, Root from, BusquedaModel.WhereCondition condicionPrin) {
        String clazzNameJoin = join.getJavaType().getSimpleName();
        try {
            if (condicion == null || condicion.getComparador() == null || condicion.getComparador().isBlank()) {
                throw filtroInvalido(clazzNameJoin, nameField, condicion, "sin comparador", null);
            }
            String comp = condicion.getComparador().trim().toUpperCase(Locale.ROOT);
            EntityType o = getEntityTypeFromCache(clazzNameJoin, idTrans);
            Attribute metaField = null;
            Expression path = null;
            Path campoBase = null;
            Class<?> tipo = null;
            if (!nameField.equalsIgnoreCase("SELECTCASE")) {
                if (o == null) {
                    throw filtroInvalido(clazzNameJoin, nameField, condicion, "entidad no encontrada en el metamodelo", null);
                }
                metaField = o.getAttribute(nameField);
                campoBase = join.get(nameField);
                tipo = metaField.getJavaType();
                if (tipo.isAnnotationPresent(Entity.class)) {
                    // Relación: se compara por el id de la entidad referida.
                    EntityType<?> ref = getEntityManager().getMetamodel().entity(tipo);
                    SingularAttribute<?, ?> idRef = ref.getId(ref.getIdType().getJavaType());
                    campoBase = campoBase.get(idRef.getName());
                    tipo = idRef.getJavaType();
                }
                path = campoBase;
                if (tipo.equals(String.class) || tipo.equals(Character.class)) {
                    // upper solo si upper=true y trim solo si trim=true; el valor se normaliza igual.
                    Expression col = campoBase;
                    if (Boolean.TRUE.equals(condicion.getUpper())) {
                        col = builder.upper(col);
                    }
                    if (Boolean.TRUE.equals(condicion.getTrim())) {
                        col = builder.trim(col);
                    }
                    path = col;
                }
            }
            if (!SIN_VALORES.contains(comp) && sinValores(condicion)) {
                throw filtroInvalido(clazzNameJoin, nameField, condicion, "el comparador necesita valores", null);
            }
            switch (comp) {
                case "EQ":
                case "=":
                case "EQUAL":
                case "ELSE":
                    return igual(builder, path, condicion, tipo, clazzNameJoin, nameField);
                case "NOTEQUAL":
                case "NOT_EQUAL":
                case "NE": {
                    List<Object> l = valores(condicion, tipo, clazzNameJoin, nameField);
                    return l.size() > 1 ? builder.not(path.in(l)) : builder.notEqual(path, l.get(0));
                }
                case "IN":
                    return campoBase.in(valores(condicion, tipo, clazzNameJoin, nameField));
                case "NOTIN":
                case "NOT_IN":
                    return campoBase.in(valores(condicion, tipo, clazzNameJoin, nameField)).not();
                case "NOTLIKE":
                case "NOT_LIKE":
                case "NOTCONTAINS":
                case "NOT_CONTAINS":
                    return getPredicatelLike(idTrans, builder, nameField, join, condicion, from, path, 3, true, condicionPrin);
                case "LIKE":
                case "CONTAINS": {
                    List<String> patrones = condicion.getValuesLikes();
                    // escape explícito: sin él Hibernate manda ESCAPE '' a PostgreSQL y el % o _ escapado no casa
                    char escape = BusquedaModel.WhereCondition.getDateTimeSettings().getLikeEscape();
                    if (patrones.isEmpty()) {
                        throw filtroInvalido(clazzNameJoin, nameField, condicion, "el comparador necesita valores", null);
                    }
                    if (patrones.size() == 1) {
                        return builder.like(path, patrones.get(0), escape);
                    }
                    List<Predicate> likes = new ArrayList<>(patrones.size());
                    for (String p : patrones) {
                        likes.add(builder.like(path, p, escape));
                    }
                    return builder.or(likes.toArray(new Predicate[0]));
                }
                case "STARTSWITH":
                case "STARTS_WITH":
                    if (tipo == String.class) {
                        return getPredicatelLike(idTrans, builder, nameField, join, condicion, from, path, 1, esNegado(condicionPrin), condicionPrin);
                    } else {
                        Object v = valores(condicion, tipo, clazzNameJoin, nameField).get(0);
                        if (Date.class.equals(tipo)) {
                            return diaCompleto(builder, path, (Date) v);
                        }
                        return builder.equal(path, v);
                    }
                case "ENDSWITH":
                case "ENDS_WITH":
                    return getPredicatelLike(idTrans, builder, nameField, join, condicion, from, path, 2, esNegado(condicionPrin), condicionPrin);
                case "LT":
                case "<":
                    return builder.lessThan(path, comparable(condicion, tipo, clazzNameJoin, nameField, 0));
                case "LTE":
                case "LE":
                case "<=":
                    return builder.lessThanOrEqualTo(path, comparable(condicion, tipo, clazzNameJoin, nameField, 0));
                case "GT":
                case ">":
                    return builder.greaterThan(path, comparable(condicion, tipo, clazzNameJoin, nameField, 0));
                case "GTE":
                case "GE":
                case ">=":
                    return builder.greaterThanOrEqualTo(path, comparable(condicion, tipo, clazzNameJoin, nameField, 0));
                case "BETWEEN":
                    return builder.between(path, comparable(condicion, tipo, clazzNameJoin, nameField, 0),
                            comparable(condicion, tipo, clazzNameJoin, nameField, 1));
                case "ISNULL":
                case "IS_NULL":
                    return builder.isNull(path);
                case "ISNOTNULL":
                case "IS_NOT_NULL":
                    return builder.isNotNull(path);
                case "ISEMPTY":
                case "IS_EMPTY":
                    return builder.isEmpty(path);
                case "ISNOTEMPTY":
                case "IS_NOT_EMPTY":
                    return builder.isNotEmpty(path);
                case "CASE":
                    return predicadoCase(idTrans, builder, nameField, join, condicion, from);
                case "OR": {
                    List<Predicate> ors = new ArrayList<>(condicion.getValues().size());
                    for (Object cd : condicion.getValues()) {
                        BusquedaModel.WhereCondition v = condicionAnidada(clazzNameJoin, nameField, cd);
                        if (v == null) {
                            analizarOrPred(idTrans, builder, from, ors, cd, condicion, nameField);
                        } else {
                            ors.add(this.getPredicateField(idTrans, builder, nameField, join, v, from, condicion));
                        }
                    }
                    return builder.or(ors.toArray(new Predicate[]{}));
                }
                case "AND": {
                    List<Predicate> ands = new ArrayList<>(condicion.getValues().size());
                    for (Object cd : condicion.getValues()) {
                        BusquedaModel.WhereCondition v = condicionAnidada(clazzNameJoin, nameField, cd);
                        if (v == null) {
                            analizarOrPred(idTrans, builder, from, ands, cd, condicion, null);
                        } else {
                            ands.add(this.getPredicateField(idTrans, builder, nameField, join, v, from, condicion));
                        }
                    }
                    return builder.and(ands.toArray(new Predicate[]{}));
                }
                default:
                    throw filtroInvalido(clazzNameJoin, nameField, condicion, "comparador desconocido", null);
            }
        } catch (FiltroInvalidoException e) {
            throw e;
        } catch (Exception e) {
            throw filtroInvalido(clazzNameJoin, nameField, condicion, motivoSeguro(e), e);
        }
    }

    /** Igualdad; en un Date compara el día completo. */
    private Predicate igual(CriteriaBuilder builder, Expression path, BusquedaModel.WhereCondition condicion, Class<?> tipo,
                            String entidad, String campo) {
        Object v = valores(condicion, tipo, entidad, campo).get(0);
        if (Date.class.equals(tipo)) {
            return diaCompleto(builder, path, (Date) v);
        }
        return builder.equal(path, v);
    }

    /** Entre el inicio y el último segundo del día de la fecha. */
    private Predicate diaCompleto(CriteriaBuilder builder, Expression path, Date fecha) {
        try {
            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd");
            Date date = df.parse(df.format(fecha));
            Calendar cal = Calendar.getInstance();
            cal.setTime(date);
            cal.add(Calendar.DAY_OF_MONTH, 1);
            cal.add(Calendar.SECOND, -1);
            return builder.between(path, date, cal.getTime());
        } catch (java.text.ParseException e) {
            throw new ValorNoConvertibleException("valor no convertible a Date");
        }
    }

    /** true si no hay valores o todos son null. */
    private static boolean sinValores(BusquedaModel.WhereCondition c) {
        if (c.getValues() == null || c.getValues().isEmpty()) {
            return true;
        }
        for (Object v : c.getValues()) {
            if (v != null) {
                return false;
            }
        }
        return true;
    }

    /** Valores convertidos al tipo del campo; vacíos (todos null) responden 409. */
    private List<Object> valores(BusquedaModel.WhereCondition c, Class<?> tipo, String entidad, String campo) {
        if (tipo == null) {
            throw filtroInvalido(entidad, campo, c, "comparador no valido sin campo", null);
        }
        List<Object> l = c.getValuesCast(tipo);
        if (l.isEmpty()) {
            throw filtroInvalido(entidad, campo, c, "el comparador necesita valores", null);
        }
        return l;
    }

    /** Valor i convertido y comparable; si falta o no se puede comparar, 409. */
    private Comparable comparable(BusquedaModel.WhereCondition c, Class<?> tipo, String entidad, String campo, int i) {
        List<Object> l = valores(c, tipo, entidad, campo);
        if (l.size() <= i) {
            throw filtroInvalido(entidad, campo, c, "faltan valores para el comparador", null);
        }
        if (!(l.get(i) instanceof Comparable)) {
            throw filtroInvalido(entidad, campo, c, "valor no comparable", null);
        }
        return (Comparable) l.get(i);
    }

    private static boolean esNegado(BusquedaModel.WhereCondition condicionPrin) {
        if (condicionPrin == null || condicionPrin.getComparador() == null) {
            return false;
        }
        String c = condicionPrin.getComparador().trim().toUpperCase(Locale.ROOT);
        return c.equals("NOTLIKE") || c.equals("NOT_LIKE") || c.equals("NOTCONTAINS") || c.equals("NOT_CONTAINS");
    }

    /** CASE: el primer valor es el resultado del WHEN y el resto las condiciones (ELSE aparte). */
    private Predicate predicadoCase(Long idTrans, CriteriaBuilder builder, String nameField, From join,
                                    BusquedaModel.WhereCondition condicion, Root from) {
        String entidad = join.getJavaType().getSimpleName();
        List<Predicate> conds = new ArrayList<>(condicion.getValues().size());
        List<Predicate> condElse = new ArrayList<>(condicion.getValues().size());
        List<Object> values = condicion.getValues();
        Object v2 = values.get(0);
        for (Object cd : values.subList(1, values.size())) {
            String campo = nameField;
            BusquedaModel.WhereCondition v;
            if (cd instanceof Map) {
                Map<?, ?> cdv = (Map<?, ?>) cd;
                if (cdv.isEmpty()) {
                    throw filtroInvalido(entidad, nameField, condicion, "CASE con condicion vacia", null);
                }
                Map.Entry<?, ?> primero = cdv.entrySet().iterator().next();
                campo = String.valueOf(primero.getKey());
                v = condicionAnidada(entidad, campo, primero.getValue());
            } else {
                v = condicionAnidada(entidad, campo, cd);
            }
            if (v == null) {
                throw filtroInvalido(entidad, campo, condicion, "CASE con condicion no reconocida", null);
            }
            Predicate field = this.getPredicateField(idTrans, builder, campo, join, v, from, condicion);
            if ("ELSE".equalsIgnoreCase(v.getComparador())) {
                condElse.add(field);
            } else {
                conds.add(field);
            }
        }
        Expression vv = null;
        if (v2 != null) {
            String campo = nameField;
            Object resultado = v2;
            if (v2 instanceof Map && !((Map<?, ?>) v2).isEmpty()) {
                Map.Entry<?, ?> primero = ((Map<?, ?>) v2).entrySet().iterator().next();
                campo = String.valueOf(primero.getKey());
                resultado = condicionAnidada(entidad, campo, primero.getValue());
            }
            if (resultado instanceof BusquedaModel.WhereCondition) {
                vv = this.getPredicateField(idTrans, builder, campo, join, (BusquedaModel.WhereCondition) resultado, from, condicion);
            } else {
                vv = builder.literal(resultado);
            }
        }
        LOGGER.log(Level.FINE, "Generando case con " + conds.size() + " condiciones y " + condElse.size() + " else");
        CriteriaBuilder.Case<Object> when = builder.selectCase().when(builder.and(conds.toArray(new Predicate[0])), vv);
        if (!condElse.isEmpty()) {
            when.otherwise(condElse);
        }
        return builder.isTrue(when.as(Boolean.class));
    }

    /** Entidad que no está en el modelo JPA: se registra en WARNING y se responde como filtro inválido. */
    private FiltroInvalidoException entidadNoEncontrada(String entidad) {
        String mensaje = limpiar("Entidad no encontrada: " + entidad);
        LOGGER.log(Level.WARNING, mensaje);
        return new FiltroInvalidoException(mensaje, null);
    }

    /**
     * Arma la excepción de un filtro que no se pudo construir y la registra en WARNING con
     * entidad, campo y comparador, sin los valores. El stacktrace lo registra quien responda.
     */
    private FiltroInvalidoException filtroInvalido(String entidad, String campo, BusquedaModel.WhereCondition condicion,
                                                   String motivo, Throwable causa) {
        String comparador = condicion == null || condicion.getComparador() == null ? null : condicion.getComparador();
        if (comparador != null && comparador.length() > 30) {
            comparador = comparador.substring(0, 30);
        }
        String c = campo == null ? "" : (campo.length() > 100 ? campo.substring(0, 100) : campo);
        String mensaje = limpiar("Filtro invalido en " + entidad + "." + c
                                 + (comparador == null ? "" : " (" + comparador + ")") + ": " + motivo);
        LOGGER.log(Level.WARNING, mensaje);
        return new FiltroInvalidoException(mensaje, causa);
    }

    /**
     * LIKE por modo (1 empieza, 2 termina, 3 contiene), negado o no. Con varios valores, el
     * positivo vale si casa cualquiera (OR) y el negado si no casa ninguno (AND).
     */
    private Predicate getPredicatelLike(Long idTrans, CriteriaBuilder builder, String nameField, From join, BusquedaModel.WhereCondition condicion, Root from, Expression path, int i, boolean negado, BusquedaModel.WhereCondition condicionPrin) {
        String entidad = join.getJavaType().getSimpleName();
        List<Object> valores = new ArrayList<>();
        for (Object v : condicion.getValues()) {
            if (v != null) {
                valores.add(v);
            }
        }
        if (valores.isEmpty()) {
            throw filtroInvalido(entidad, nameField, condicion, "el comparador necesita valores", null);
        }
        List<Predicate> pred = new ArrayList<>(valores.size());
        for (Object ob : valores) {
            Object m = comoMapa(entidad, nameField, ob);
            if (m != null) {
                BusquedaModel.WhereCondition anidada = condicionDeMapa(entidad, nameField, (Map<?, ?>) m);
                if (anidada == null) {
                    throw filtroInvalido(entidad, nameField, condicion, "condicion no reconocida", null);
                }
                pred.add(valores.size() == 1
                        ? getPredicatelLike(idTrans, builder, nameField, join, anidada, from, path, i, negado, condicion)
                        : this.getPredicateField(idTrans, builder, nameField, join, anidada, from, condicionPrin));
                continue;
            }
            // upper del valor sólo si la condición lo pide (consistente con el path).
            String s = Boolean.TRUE.equals(condicion.getUpper()) ? ob.toString().toUpperCase() : ob.toString();
            String patron;
            if (i == 1) {
                patron = s.endsWith("%") ? s : s.concat("%");
            } else if (i == 2) {
                patron = s.startsWith("%") ? s : "%".concat(s);
            } else {
                patron = s.contains("%") ? s : "%".concat(s).concat("%");
            }
            pred.add(negado ? builder.notLike(path, patron) : builder.like(path, patron));
        }
        if (pred.size() == 1) {
            return pred.get(0);
        }
        return negado ? builder.and(pred.toArray(new Predicate[0])) : builder.or(pred.toArray(new Predicate[0]));
    }

    /** Mapa de un valor: el propio Map, o el texto "{...}" leído como JSON (409 si no se puede). Null si no es ninguno. */
    private Object comoMapa(String entidad, String campo, Object v) {
        if (v instanceof Map) {
            return v;
        }
        if (v instanceof String) {
            String s = ((String) v).trim();
            if (s.startsWith("{") && s.endsWith("}")) {
                try {
                    return Utilities.leerJson(s, HashMap.class, true);
                } catch (IllegalArgumentException e) {
                    throw filtroInvalido(entidad, campo, null, e.getMessage(), null);
                }
            }
        }
        return null;
    }

    /**
     * Condición escrita como mapa. Null si no tiene comparador ni values (es un mapa de campos);
     * 409 si mezcla claves desconocidas o no se puede leer.
     */
    private BusquedaModel.WhereCondition condicionDeMapa(String entidad, String campo, Map<?, ?> m) {
        if (!(m.containsKey("comparador") || m.containsKey("values"))) {
            return null;
        }
        List<String> extra = new ArrayList<>();
        for (Object k : m.keySet()) {
            if (!BusquedaModel.WhereCondition.CLAVES.contains(String.valueOf(k))) {
                String nombre = String.valueOf(k).replaceAll("[^A-Za-z0-9_]", "");
                extra.add(nombre.length() > 30 ? nombre.substring(0, 30) : nombre);
            }
        }
        if (!extra.isEmpty()) {
            throw filtroInvalido(entidad, campo, null, "claves desconocidas en la condicion: "
                                                        + extra.subList(0, Math.min(3, extra.size())), null);
        }
        String json = Utilities.toJson(m);
        try {
            BusquedaModel.WhereCondition wc = json == null ? null
                    : (BusquedaModel.WhereCondition) Utilities.leerJson(json, BusquedaModel.WhereCondition.class, true);
            if (wc == null) {
                throw filtroInvalido(entidad, campo, null, "condicion no legible", null);
            }
            return wc;
        } catch (IllegalArgumentException e) {
            throw filtroInvalido(entidad, campo, null, e.getMessage(), null);
        }
    }

    /**
     * Convierte un filtro o un elemento de OR/AND en condición sobre el mismo campo:
     * WhereCondition, mapa o JSON con comparador/values, lista (IN exacto, sin upper ni trim) o
     * un valor suelto (EQ). Devuelve null si es un mapa de campos.
     */
    private BusquedaModel.WhereCondition condicionAnidada(String entidad, String campo, Object cd) {
        if (cd instanceof BusquedaModel.WhereCondition) {
            return (BusquedaModel.WhereCondition) cd;
        }
        if (cd == null) {
            throw filtroInvalido(entidad, campo, null, "filtro sin valor", null);
        }
        if (cd instanceof Collection) {
            BusquedaModel.WhereCondition in = new BusquedaModel.WhereCondition("IN", new ArrayList<>((Collection<?>) cd));
            in.setUpper(false);
            in.setTrim(false);
            return in;
        }
        Object m = comoMapa(entidad, campo, cd);
        if (m != null) {
            return condicionDeMapa(entidad, campo, (Map<?, ?>) m);
        }
        return new BusquedaModel.WhereCondition(new ArrayList<>(Collections.singletonList(cd)));
    }

    /** Mapa de campos dentro de OR/AND ({"campo": condición o valor}): une sus predicados con OR. */
    private void analizarOrPred(Long idTrans, CriteriaBuilder builder, Root from, List<Predicate> ors, Object cd, org.angbyte.model.BusquedaModel.WhereCondition condicion, String nameField) {
        String entidad = from.getJavaType().getSimpleName();
        Object m = comoMapa(entidad, nameField, cd);
        if (!(m instanceof Map) || ((Map<?, ?>) m).isEmpty()) {
            throw filtroInvalido(entidad, nameField, condicion, "valor no reconocido en OR/AND", null);
        }
        Map<?, ?> campos = (Map<?, ?>) m;
        List<Predicate> orss = new ArrayList<>(campos.size());
        for (Map.Entry<?, ?> entry : campos.entrySet()) {
            String campo = String.valueOf(entry.getKey());
            BusquedaModel.WhereCondition wc = condicionAnidada(entidad, campo, entry.getValue());
            if (wc == null) {
                throw filtroInvalido(entidad, campo, null, "valor no reconocido", null);
            }
            From join = this.createJoin(idTrans, campo, from);
            orss.add(this.getPredicateField(idTrans, builder, Utilities.getUltimaPosicion(campo, "\\."), join, wc, from, condicion));
        }
        ors.add(builder.or(orss.toArray(new Predicate[]{})));
    }


    private void buildQuery(Long transactionId, BusquedaModel searchCriteria, CriteriaBuilder builder, CriteriaQuery<?> query, Root<?> root) {
        processFunction(transactionId, searchCriteria, builder, query, root);
        processWhere(transactionId, builder, root, searchCriteria.getFilters(), query);
        // Aplica seek (agrega predicado al WHERE)
        applySeekPagination(transactionId, searchCriteria, builder, query, root);
        // Asegura orden estable (agrega PK a los Orders si falta)
        ensureStableOrder(transactionId, searchCriteria, root);

        processGroupBy(transactionId, searchCriteria, query, root);
        processOrderBY(transactionId, builder, root, searchCriteria.getOrders(), query);
    }

    /**
     * Retrieves the Class object for a given entity name from the cache.
     *
     * @param entityName The name of the entity class to retrieve
     * @return The Class object for the entity, or null if not found
     */
    public Class<?> getEntityClass(String entityName) {
        Long transsaction = getIdTrans();
        try {
            EntityType entityType = getEntityTypeFromCache(entityName, transsaction);

            if (entityType == null) {
                LOGGER.log(Level.INFO, "No cached entity model found for {0}", entityName);
                return null;
            }
            if (buhoProperties.isDebug()) LOGGER.log(Level.INFO, "Obtener cache para {0}", entityType.getName());
            return entityType.getJavaType();
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "Error retrieving entity class for " + entityName, e);
            return null;
        } finally {
            removeTranssaction(transsaction);
        }
    }

    @Override
    public Object saveEntity(Object entity) {
        if (entity == null) {
            return null;
        }

        return saveUpdate(entity);

    }

    /**
     * Máximo de la primera columna de {@code columns} con los mismos filtros; 0 si no hay filas.
     * Solo columnas enteras (el resultado es Long); sin columns u otra columna responde 409.
     */
    @Override
    public Long max(BusquedaModel data) {
        Long idTrans = getIdTrans();
        String entidad = data == null ? null : data.getEntity();
        try {
            EntityType<?> o = entidadRaiz(entidad, idTrans);
            if (data.getColumns() == null || data.getColumns().isEmpty()) {
                throw filtroInvalido(entidad, "columns", null, "max necesita la columna en columns", null);
            }
            Class<?> domainClass = o.getJavaType();
            updateJoinMappings(idTrans, domainClass);
            CriteriaBuilder builder = getEntityManager().getCriteriaBuilder();
            CriteriaQuery<Number> query = builder.createQuery(Number.class);
            Root from = query.from(domainClass);
            String col = data.getColumns().get(0);
            Path campo = resolverRuta(idTrans, col, from);
            if (!ENTEROS.contains(campo.getJavaType())) {
                throw filtroInvalido(entidad, col, null, "max solo admite columnas enteras", null);
            }
            query.select(builder.max(campo));
            processWhere(idTrans, builder, from, data.getFilters(), query);
            TypedQuery<Number> tq = getEntityManager().createQuery(query);
            aplicarTimeout(tq);
            Number n = tq.getSingleResult();
            return n == null ? 0L : n.longValue();
        } catch (StackOverflowError e) {
            throw demasiadoAnidada(entidad);
        } finally {
            removeTranssaction(idTrans);
        }
    }

    /**
     * Implementación para la busqueda dinamica. Un error sube (la capa REST responde 409);
     * sin resultados devuelve una lista vacía.
     *
     * @param searchCriteria Modelo con los datos para la busqueda
     * @param <T>            Cualquier tipo de dato
     */
    public <T> Optional<List<T>> findAllDynamic(BusquedaModel searchCriteria) {
        Long transactionId = getIdTrans();
        String entityName = searchCriteria == null ? null : searchCriteria.getEntity();
        try {
            EntityType<?> entityType = entidadRaiz(entityName, transactionId);
            validarPaginacion(searchCriteria);
            boolean isMultiColumnQuery = isMultiColumnQuery(searchCriteria);
            Class<?> domainClass = entityType.getJavaType();

            updateJoinMappings(transactionId, domainClass);

            CriteriaBuilder builder = this.getEntityManager().getCriteriaBuilder();
            CriteriaQuery<?> query = createAppropriateQuery(builder, domainClass, isMultiColumnQuery);
            Root<?> root = query.from(domainClass);

            buildQuery(transactionId, searchCriteria, builder, query, root);

            // getList ya aplica el mapper de resolverDto
            List resultList = getList(searchCriteria, isMultiColumnQuery, query);
            return Optional.ofNullable(resultList);
        } catch (StackOverflowError e) {
            throw demasiadoAnidada(entityName);
        } finally {
            removeTranssaction(transactionId);
        }
    }

    @Override
    public <T> List<T> findAllDinamic(BusquedaModel filtros) {
        Optional<List<Object>> optionalObjects = findAllDynamic(filtros);
        if (optionalObjects.isPresent()) {
            return (List<T>) optionalObjects.get();
        }
        return new ArrayList<>();
    }

    /**
     * Implementación para la busqueda dinamica
     *
     * @param searchCriteria Modelo con los datos para la busqueda
     * @param headers        Parametro para agregar en el Header de la respuesta el rootSize con el conteo de los datos encontrados en la consulta.
     * @param <T>            Cualquier tipo de dato
     * @return Listado con los registro encontrado, si el un multiselect devuelve un listado Map, caso contrario el listado de la misma entidad.
     */
    public <T> List<T> findAllDinamic(BusquedaModel searchCriteria, MultiValueMap<String, String> headers) {
        String nameClazz = searchCriteria == null ? null : searchCriteria.getEntity();
        long inicioMillis = System.currentTimeMillis();
        Long idTrans = getIdTrans();
        try {
            EntityType o = entidadRaiz(nameClazz, idTrans);
            Class domainClass = o.getJavaType();
            updateJoinMappings(idTrans, domainClass);
            CriteriaBuilder builder = this.getEntityManager().getCriteriaBuilder();
            // Sin resultados es [] con rootSize 0, nunca null (un 200 vacío no se distingue de un error).
            List resultList = findAllDynamic(searchCriteria).orElseGet(ArrayList::new);
            Utilities.logs(this, "Datos procesados ", resultList);
            // Conteo: si la página llegó incompleta (y no es seek ni un first pasado del final),
            // el total es first + filas y no hace falta COUNT; si no, COUNT real (con caché).
            int firstOff = searchCriteria.getFirst() != null ? searchCriteria.getFirst() : 0;
            Integer pageSize = searchCriteria.getPageSize();
            int pageRows = resultList.size();
            boolean seek = Boolean.TRUE.equals(searchCriteria.getSeek());
            boolean paginaIncompleta = pageSize == null || (pageSize > 0 && pageRows < pageSize);
            Long count;
            if (!seek && paginaIncompleta && (pageRows > 0 || firstOff == 0)) {
                count = (long) (firstOff + pageRows);
            } else {
                count = cachedCount(searchCriteria, builder, domainClass, idTrans);
            }
            if (headers != null) {
                headers.add("rootSize", (count == null ? "0" : count.toString()));
            }
            Utilities.logs(this, "Registros encontrados", count);
            revisarIndiceSiVaLenta(searchCriteria, domainClass, System.currentTimeMillis() - inicioMillis);
            return resultList;
        } catch (StackOverflowError e) {
            throw demasiadoAnidada(nameClazz);
        } finally {
            removeTranssaction(idTrans);
        }
    }

    /**
     * Si la busqueda tardo mas de lo tolerable, revisa si le falta un indice y lo dice en el log.
     *
     * <p>Se apoya en {@link AvisoIndice}, que mira {@code pg_indexes} y solo escribe cuando NINGUN
     * indice case con (columnas filtradas por igualdad + columnas de orden). El umbral es
     * {@code buho.aviso-indice-millis} (1500 ms por defecto, 0 lo desactiva).
     *
     * <p>Solo se miran filtros y ordenes sobre columnas PROPIAS de la entidad: una ruta con punto
     * apunta a otra tabla por un join y no entra en un indice de esta.
     */
    private void revisarIndiceSiVaLenta(BusquedaModel searchCriteria, Class domainClass, long millis) {
        try {
            long umbral = buhoProperties == null ? 0L : buhoProperties.getAvisoIndiceMillis();
            if (umbral <= 0 || millis < umbral) {
                return;
            }
            List<String> columnasEq = new ArrayList<>();
            List<String> noSargables = new ArrayList<>();
            // Columna fisica -> valor unico por el que se filtra. Solo se rellena cuando el filtro
            // trae UN valor y va sin upper/trim, que es cuando un indice parcial podria usarse.
            Map<String, String> valorFijo = new LinkedHashMap<>();
            if (searchCriteria.getFilters() != null) {
                for (Map.Entry<String, Object> e : searchCriteria.getFilters().entrySet()) {
                    Object v = e.getValue();
                    boolean igualdad = true;
                    boolean sargable = true;
                    List<Object> valores = null;
                    if (v instanceof BusquedaModel.WhereCondition) {
                        BusquedaModel.WhereCondition wc = (BusquedaModel.WhereCondition) v;
                        String comp = wc.getComparador();
                        igualdad = comp == null || "EQ".equalsIgnoreCase(comp) || "IN".equalsIgnoreCase(comp);
                        sargable = !Boolean.TRUE.equals(wc.getUpper()) && !Boolean.TRUE.equals(wc.getTrim());
                        valores = wc.getValues();
                    }
                    if (!igualdad) {
                        continue; // un LIKE o un rango no sirven de prefijo del indice
                    }
                    String col = AvisoIndice.columnaDe(domainClass, e.getKey());
                    if (col == null) {
                        continue;
                    }
                    columnasEq.add(col);
                    if (!sargable) {
                        noSargables.add(col);
                    } else if (valores != null && valores.size() == 1 && valores.get(0) != null) {
                        valorFijo.put(col, String.valueOf(valores.get(0)));
                    }
                }
            }
            List<String> columnasOrden = new ArrayList<>();
            if (searchCriteria.getOrders() != null) {
                for (String campo : searchCriteria.getOrders().keySet()) {
                    String col = AvisoIndice.columnaDe(domainClass, campo);
                    if (col != null) {
                        columnasOrden.add(col);
                    }
                }
            }
            Table t = (Table) domainClass.getAnnotation(Table.class);
            String tabla = (t != null && t.name() != null && !t.name().isEmpty())
                    ? t.name() : domainClass.getSimpleName().toLowerCase();
            String esquema = (t != null && t.schema() != null && !t.schema().isEmpty()) ? t.schema() : null;
            if (!noSargables.isEmpty()) {
                // Con upper()/trim() encima de la columna NINGUN indice sobre ella puede usarse, ni
                // el compuesto ni el parcial: proponer uno seria mandar a crear algo que no se va a
                // usar. Medido en ventas.pedido (11,9 M): trim(upper(estado))=? tarda
                // 15.614 ms y estado=? tarda 0,159 ms, con el mismo indice disponible. Asi que aqui
                // lo que sobra no es el indice, es el upper/trim.
                LOGGER.log(Level.WARNING,
                        "Busqueda lenta ({0} ms) sobre {1}: el filtro por {2} viaja con upper/trim,"
                                + " asi que la columna va envuelta en funciones y ningun indice sobre"
                                + " ella sirve. En columnas de codigo o estado el filtro debe ir con"
                                + " upper=false y trim=false; el upper/trim solo tiene sentido en"
                                + " texto que escribe una persona.",
                        new Object[]{millis, (esquema == null ? tabla : esquema + "." + tabla), noSargables});
                return;
            }
            AvisoIndice.revisar(getEntityManager(), esquema, tabla, columnasEq, columnasOrden,
                    valorFijo, millis);
        } catch (Exception e) {
            LOGGER.log(Level.FINE, "No se pudo revisar el indice", e);
        }
    }

    private Long countData(BusquedaModel searchCriteria, CriteriaBuilder builder, Class domainClass, Long idTrans) {
        CriteriaQuery<Long> countQuery = builder.createQuery(Long.class);
        Root from = countQuery.from(domainClass);
        removeTranssaction(idTrans);
        Predicate[] preds = processWhere(idTrans, builder, from, searchCriteria.getFilters(), countQuery);
        if (searchCriteria.getDistinct() != null && searchCriteria.getDistinct().equals(true)) {
            countQuery.select(builder.countDistinct(from));
        } else {
            countQuery.select(builder.count(from));
        }
        if (Utilities.isNotEmpty(preds)) {
            countQuery.where(preds);
        }
        TypedQuery<Long> tq = this.getEntityManager().createQuery(countQuery);
        aplicarTimeout(tq);
        Long count = tq.getSingleResult();
        return count == null ? 0L : count;
    }

    /**
     * Conteo con cache invalidada por cambios de la tabla, SIN triggers (mejora #count).
     * Reutiliza el último COUNT mientras el token de cambio (pg_stat_user_tables) no varíe.
     * Si no se puede obtener el token (no-Postgres, sin permisos, sin stats, nombre de tabla
     * ambiguo) cuenta directo sin cachear: nunca devuelve un total potencialmente obsoleto.
     * Tampoco cachea si algún filtro usa una ruta con punto: el token no ve cambios en otras tablas.
     */
    private Long cachedCount(BusquedaModel searchCriteria, CriteriaBuilder builder, Class domainClass, Long idTrans) {
        if (tieneRutaConPunto(searchCriteria.getFilters(), 0)) {
            return countData(searchCriteria, builder, domainClass, idTrans);
        }
        long token = changeToken(domainClass);
        if (token < 0) {
            return countData(searchCriteria, builder, domainClass, idTrans);
        }
        String key = searchCriteria.getEntity() + "|" + filtroHash(searchCriteria);
        long[] cached = countCache.get(key);
        if (cached != null && cached[0] == token) {
            return cached[1];
        }
        Long total = countData(searchCriteria, builder, domainClass, idTrans);
        if (total != null) {
            if (countCache.size() > 5000) {
                countCache.clear(); // tope de seguridad ante muchos filtros ad-hoc distintos
            }
            countCache.put(key, new long[]{token, total});
        }
        return total;
    }

    /**
     * Token de cambio de una tabla sin usar triggers: contador acumulado de DML de
     * pg_stat_user_tables (n_tup_ins + n_tup_upd + n_tup_del). Cambia ante cualquier
     * insert/update/delete sobre la tabla, incluso externo a la app. Devuelve -1 si no se
     * puede determinar de forma fiable (no-Postgres, permisos, sin stats o nombre ambiguo).
     */
    protected long changeToken(Class domainClass) {
        if (!esPostgres()) {
            return -1L;
        }
        try {
            Table t = (Table) domainClass.getAnnotation(Table.class);
            String table = (t != null && t.name() != null && !t.name().isEmpty())
                    ? t.name() : domainClass.getSimpleName();
            String schema = (t != null && t.schema() != null && !t.schema().isEmpty())
                    ? t.schema() : null;
            String sql = "SELECT (n_tup_ins + n_tup_upd + n_tup_del) FROM pg_stat_user_tables WHERE relname = :t"
                    + (schema != null ? " AND schemaname = :s" : "");
            Query q = getEntityManager().createNativeQuery(sql);
            q.setParameter("t", table);
            if (schema != null) {
                q.setParameter("s", schema);
            }
            List<?> rows = q.getResultList();
            // size != 1 cubre: sin stats todavía (vacío) y nombre ambiguo en 2 esquemas
            if (rows == null || rows.size() != 1 || rows.get(0) == null) {
                return -1L;
            }
            return ((Number) rows.get(0)).longValue();
        } catch (Exception e) {
            LOGGER.log(Level.FINE, "Sin token de cambio para " + domainClass.getSimpleName() + ", se cuenta directo", e);
            return -1L;
        }
    }

    /**
     * Indica si la base es PostgreSQL, según el dialecto de Hibernate. Se calcula una vez.
     */
    private boolean esPostgres() {
        Boolean pg = esPostgres;
        if (pg == null) {
            try {
                pg = getEntityManager().getEntityManagerFactory().unwrap(SessionFactoryImplementor.class)
                        .getJdbcServices().getDialect() instanceof PostgreSQLDialect;
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "No se pudo detectar el dialecto; el conteo no usa token de cambio", e);
                pg = Boolean.FALSE;
            }
            esPostgres = pg;
        }
        return pg;
    }

    /**
     * SHA-256 del texto canónico de los filtros (con comparador, upper y trim) y de distinct, lo
     * único que afecta al COUNT. Dos filtros distintos no comparten entrada de la caché.
     */
    private String filtroHash(BusquedaModel searchCriteria) {
        StringBuilder sb = new StringBuilder(Boolean.TRUE.equals(searchCriteria.getDistinct()) ? "D:" : "N:");
        canonico(searchCriteria.getFilters(), sb, 0);
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(h.length * 2);
            for (byte b : h) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }

    /** Texto canónico de un filtro: cada valor con su tipo y largo, para que no haya ambigüedad. */
    private static void canonico(Object o, StringBuilder sb, int nivel) {
        if (nivel > MAX_PROFUNDIDAD) {
            sb.append("...");
            return;
        }
        if (o == null) {
            sb.append("null;");
        } else if (o instanceof BusquedaModel.WhereCondition) {
            BusquedaModel.WhereCondition wc = (BusquedaModel.WhereCondition) o;
            sb.append("WC(").append(wc.getComparador()).append('|').append(wc.getTrim()).append('|').append(wc.getUpper()).append('|');
            canonico(wc.getValues(), sb, nivel + 1);
            sb.append(')');
        } else if (o instanceof Map) {
            sb.append('{');
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                canonico(String.valueOf(e.getKey()), sb, nivel + 1);
                sb.append('=');
                canonico(e.getValue(), sb, nivel + 1);
            }
            sb.append('}');
        } else if (o instanceof Collection) {
            sb.append('[');
            for (Object v : (Collection<?>) o) {
                canonico(v, sb, nivel + 1);
            }
            sb.append(']');
        } else {
            String s = String.valueOf(o);
            sb.append(o.getClass().getSimpleName()).append(':').append(s.length()).append(':').append(s).append(';');
        }
    }

    /** true si algún campo de los filtros (también dentro de OR/AND) es una ruta con punto. */
    private static boolean tieneRutaConPunto(Object o, int nivel) {
        if (o == null) {
            return false;
        }
        if (nivel > MAX_PROFUNDIDAD) {
            return true;
        }
        if (o instanceof BusquedaModel.WhereCondition) {
            return tieneRutaConPunto(((BusquedaModel.WhereCondition) o).getValues(), nivel + 1);
        }
        if (o instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
                if (String.valueOf(e.getKey()).contains(".") || tieneRutaConPunto(e.getValue(), nivel + 1)) {
                    return true;
                }
            }
            return false;
        }
        if (o instanceof Collection) {
            for (Object v : (Collection<?>) o) {
                if (tieneRutaConPunto(v, nivel + 1)) {
                    return true;
                }
            }
            return false;
        }
        // Texto JSON dentro de un valor: no se analiza, se cuenta sin caché.
        return o instanceof String && ((String) o).trim().startsWith("{");
    }

    /**
     * Resaliza la ejecución de una funcion de base de datos.
     *
     * @param busq
     * @param headers
     * @return
     */
    @Override
    public Object findAllFunction(BusquedaModel busq, MultiValueMap<String, String> headers) {
        return null;
    }

    /**
     * Guarda una entidad o un arreglo (/save/entiti): sin id hace persist, con id merge. Valida
     * todo el arreglo antes de escribir nada; una validación incumplida devuelve estado=false con
     * el mensaje. Un dato inválido o un error de base lanza la excepción (la capa REST responde
     * 409) y la transacción se revierte.
     */
    @Override
    @Transactional
    public Respuesta save(GuardarModel model) {
        return guardar(model, false);
    }

    /**
     * /save/entiti/map: sin id crea la entidad; con id carga la existente y cambia solo las claves
     * que vinieron en dataMap, sin poner en null lo demás.
     */
    @Override
    @Transactional
    public Respuesta saveParcial(GuardarModel model) {
        return guardar(model, true);
    }

    private Respuesta guardar(GuardarModel model, boolean parcial) {
        Long transsaction = getIdTrans();
        try {
            if (model == null) {
                throw new FiltroInvalidoException("Guardar: " + Messages.NO_DATO_ERROR_MENSAJE, null);
            }
            EntityType o = entidadEscritura(model.getEntity(), transsaction);
            Class entityClass = o.getJavaType();
            String entidad = entityClass.getSimpleName();
            SingularAttribute idAttr = o.getId(o.getIdType().getJavaType());
            Field campoId = campo(entityClass, idAttr.getName());
            if (campoId == null) {
                throw new FiltroInvalidoException("Guardar: " + entidad + " sin campo id accesible", null);
            }
            Map<String, Object> mapa = parcial ? model.getDataMap() : null;
            List<Object> entidades;
            if (mapa != null) {
                entidades = new ArrayList<>(Collections.singletonList(leerEntidad(Utilities.toJson(mapa), entityClass, entidad)));
            } else {
                entidades = leerEntidades(model.getData(), entityClass, entidad);
            }
            Respuesta rws = new Respuesta();
            rws.setEstado(false);
            rws.setMensaje("");
            boolean valido = true;
            for (Object entity : entidades) {
                valido &= this.processValidations(rws, entity, model);
            }
            if (!valido) {
                rws.setEstado(false);
                return rws;
            }
            List<Object> rs = new ArrayList<>(entidades.size());
            for (Object entity : entidades) {
                Object idVal = campoId.get(entity);
                if (idVal == null) {
                    this.getEntityManager().persist(entity);
                } else if (mapa != null) {
                    entity = aplicarParcial(entityClass, entidad, idAttr.getName(), idVal, entity, mapa);
                } else {
                    this.getEntityManager().merge(entity);
                }
                rs.add(entity);
            }
            rws.setEstado(true);
            rws.setData(Utilities.toJson(rs));
            Object idVal = campoId.get(rs.get(rs.size() - 1));
            if (idVal != null) {
                try {
                    rws.setId(Long.valueOf(idVal.toString()));
                } catch (NumberFormatException e) {
                    rws.setInfo(idVal.toString());
                }
            }
            rws.setMensaje(Messages.DATOS_GUARDADOS);
            LOGGER.log(Level.FINE, "Guardado de " + entidad + ": " + rs.size() + " registros");
            return rws;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Guardar: no se pudo leer el id", e);
        } catch (StackOverflowError e) {
            throw demasiadoAnidada(model == null ? null : model.getEntity());
        } finally {
            removeTranssaction(transsaction);
        }
    }

    /** Entidades del JSON (objeto o arreglo), con sus autorreferencias; vacío o ilegible responde 409. */
    private List<Object> leerEntidades(String data, Class entityClass, String entidad) {
        if (data == null || data.isBlank()) {
            throw new FiltroInvalidoException("Guardar o eliminar " + entidad + ": no hay datos", null);
        }
        List<Object> lista = new ArrayList<>();
        if (data.trim().startsWith("[")) {
            Class arreglo = Array.newInstance(entityClass, 0).getClass();
            Object[] ao;
            try {
                ao = (Object[]) Utilities.leerJson(data, arreglo, false);
            } catch (IllegalArgumentException e) {
                throw new FiltroInvalidoException("Datos no validos para " + entidad + ": " + e.getMessage(), null);
            }
            if (ao == null || ao.length == 0) {
                throw new FiltroInvalidoException("Guardar o eliminar " + entidad + ": la lista esta vacia", null);
            }
            for (Object x : ao) {
                if (x == null) {
                    throw new FiltroInvalidoException("Guardar o eliminar " + entidad + ": elemento vacio en la lista", null);
                }
                lista.add(x);
            }
        } else {
            lista.add(leerEntidad(data, entityClass, entidad));
        }
        return lista;
    }

    private Object leerEntidad(String json, Class entityClass, String entidad) {
        Object e;
        try {
            e = Utilities.leerJson(json, entityClass, false);
        } catch (IllegalArgumentException ex) {
            throw new FiltroInvalidoException("Datos no validos para " + entidad + ": " + ex.getMessage(), null);
        }
        if (e == null) {
            throw new FiltroInvalidoException("Guardar " + entidad + ": no hay datos", null);
        }
        return e;
    }

    /**
     * Carga la entidad por id y le copia solo las claves de {@code mapa} (leídas en {@code nuevo}).
     * Una relación se fija por referencia a su id. Clave inexistente o con @JsonIgnore: 409.
     */
    private Object aplicarParcial(Class entityClass, String entidad, String idName, Object idVal, Object nuevo,
                                  Map<String, Object> mapa) throws IllegalAccessException {
        Object actual = getEntityManager().find(entityClass, idVal);
        if (actual == null) {
            throw new FiltroInvalidoException("Guardar: no existe " + entidad + " con ese id", null);
        }
        for (String clave : mapa.keySet()) {
            if (idName.equals(clave)) {
                continue;
            }
            Field f = campo(entityClass, clave);
            if (f == null || f.isAnnotationPresent(JsonIgnore.class)) {
                throw new FiltroInvalidoException(limpiar("Guardar: campo inexistente o no editable "
                                                          + entidad + "." + clave.replaceAll("[^A-Za-z0-9_]", "")), null);
            }
            Object valor = f.get(nuevo);
            if (valor != null && valor.getClass().isAnnotationPresent(Entity.class)) {
                Field idRef = campoIdEntidad(valor.getClass());
                Object id = idRef == null ? null : idRef.get(valor);
                if (id != null) {
                    valor = getEntityManager().getReference(valor.getClass(), id);
                }
            }
            f.set(actual, valor);
        }
        return actual;
    }

    /** Campo id (@Id o @EmbeddedId) de una entidad, accesible; null si no hay. */
    private static Field campoIdEntidad(Class<?> clase) {
        for (Class<?> c = clase; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.isAnnotationPresent(Id.class) || f.isAnnotationPresent(EmbeddedId.class)) {
                    f.setAccessible(true);
                    return f;
                }
            }
        }
        return null;
    }

    /** Persiste (sin id) o actualiza (con id) la entidad; un error sube. */
    @Override
    @Transactional
    public Object saveUpdate(Object entity) {
        if (entity == null) {
            return null;
        }
        Long transsaction = getIdTrans();
        try {
            EntityType o = getEntityTypeFromCache(entity.getClass().getSimpleName(), transsaction);
            if (o == null) {
                throw entidadNoEncontrada(entity.getClass().getSimpleName());
            }
            SingularAttribute id = o.getId(o.getIdType().getJavaType());
            Field field = campo(entity.getClass(), id.getName());
            if (field == null) {
                throw new IllegalStateException("Sin campo id accesible en " + entity.getClass().getSimpleName());
            }
            Object idVal = field.get(entity);
            if (idVal == null) {
                this.getEntityManager().persist(entity);
                this.getEntityManager().refresh(entity);
            } else {
                update(entity);
            }
            return entity;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("No se pudo leer el id de " + entity.getClass().getSimpleName(), e);
        } finally {
            removeTranssaction(transsaction);
        }
    }

    /**
     * Guarda lista de objetos sin validación; un error sube y revierte la transacción.
     *
     * @param list Lista de objetos guardados.
     */
    @Override
    @Transactional
    public Collection saveAll(Collection list) {
        Collection saved = new ArrayList(list.size());
        int i = 0;
        for (Object entity : list) {
            saved.add(saveUpdate(entity));
            if (++i % JDBC_BATCH_SIZE == 0) {
                this.getEntityManager().flush();
                this.getEntityManager().clear();
            }
        }
        this.getEntityManager().flush();
        this.getEntityManager().clear();
        return saved;
    }

    @Transactional
    public Object update(Object entity) {
        this.getEntityManager().merge(entity);
        return entity;
    }

    /**
     * Aplica las validaciones del modelo a la entidad. Una regla incumplida suma su mensaje a
     * {@code rws} y devuelve false. Una regla que no se puede aplicar (campo inexistente, acción
     * desconocida, {@code >} o {@code <} sobre algo que no es número) responde 409.
     */
    private boolean processValidations(Respuesta rws, Object entity, GuardarModel model) {
        String msg = rws.getMensaje() == null ? "" : rws.getMensaje();
        boolean ok = true;
        if (model.getValidaciones() != null) {
            for (Map.Entry<String, GuardarModel.Validacion> e : model.getValidaciones().entrySet()) {
                String ruta = e.getKey();
                GuardarModel.Validacion val = e.getValue();
                if (ruta == null || ruta.isBlank() || val == null) {
                    throw new FiltroInvalidoException("Validacion sin campo o sin regla", null);
                }
                Object o = valorEnRuta(entity, ruta);
                if (val.getAcciones() == null) {
                    continue;
                }
                for (String vf : val.getAcciones()) {
                    String accion = vf == null ? "" : vf.trim();
                    if ("ISNOTNULL".equalsIgnoreCase(accion)) {
                        if (o == null || (o instanceof String && o.toString().trim().isEmpty())) {
                            msg += String.format(Messages.FALTA_INGRESAR_CAMPO, "Ingresar o Seleccionar", val.getDescripcionCampo()) + "\n";
                            ok = false;
                        }
                    } else if (">".equals(accion) || "<".equals(accion)) {
                        if (o == null) {
                            continue;
                        }
                        if (!(o instanceof Number)) {
                            throw new FiltroInvalidoException(limpiar("Validacion " + accion + " sobre un campo no numerico: " + ruta), null);
                        }
                        BigDecimal bd = new BigDecimal(o.toString());
                        if (">".equals(accion) && bd.compareTo(BigDecimal.ZERO) <= 0) {
                            msg += String.format(Messages.EXISTE_REGISTRO, "Mayor", "0") + "\n";
                            ok = false;
                        } else if ("<".equals(accion) && bd.compareTo(BigDecimal.ZERO) >= 0) {
                            msg += String.format(Messages.EXISTE_REGISTRO, "Menor", "0") + "\n";
                            ok = false;
                        }
                    } else {
                        throw new FiltroInvalidoException(limpiar("Validacion con accion desconocida en " + ruta), null);
                    }
                }
            }
        }
        if (!ok) {
            rws.setMensaje(msg);
            rws.setEstado(false);
        }
        return ok;
    }

    /** Valor de una ruta (a.b.c) en el objeto, buscando cada campo en la jerarquía; null si un tramo es null. */
    private Object valorEnRuta(Object entity, String ruta) {
        Object v = entity;
        for (String sp : ruta.split("\\.")) {
            if (v == null) {
                return null;
            }
            Field f = campo(Hibernate.getClass(v), sp);
            if (f == null) {
                throw new FiltroInvalidoException(limpiar("Validacion sobre un campo inexistente: " + ruta), null);
            }
            try {
                v = f.get(Hibernate.unproxy(v));
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("No se pudo leer " + sp, ex);
            }
        }
        return v;
    }

    //    @Override
    public Object findAllFunction(EjecucionFuncion funcion) {
        try {
            return null;
        } catch (Exception e) {
            LOGGER.log(Level.SEVERE, "findAllFunction", e);
        }
        return null;
    }

    /** Primer resultado de la búsqueda o null si no hay; un error sube. */
    public Object find(BusquedaModel busq) {
        Long transsaction = getIdTrans();
        String nameClazz = busq == null ? null : busq.getEntity();
        try {
            boolean isTuple = isMultiColumnQuery(busq);
            EntityType o = entidadRaiz(nameClazz, transsaction);
            Class domainClass = o.getJavaType();
            updateJoinMappings(transsaction, domainClass);
            CriteriaBuilder builder = this.getEntityManager().getCriteriaBuilder();
            CriteriaQuery query = builder.createQuery(domainClass);
            if (isTuple) {
                query = builder.createTupleQuery();
            }
            Root from = query.from(domainClass);
            processFunction(transsaction, busq, builder, query, from);
            processWhere(transsaction, builder, from, busq.getFilters(), query);
            processGroupBy(transsaction, busq, query, from);
            processOrderBY(transsaction, builder, from, busq.getOrders(), query);
            List list = getList(busq, isTuple, query);
            if (Utilities.isNotEmpty(list)) {
                return list.get(0);
            }
            return null;
        } catch (StackOverflowError e) {
            throw demasiadoAnidada(nameClazz);
        } finally {
            removeTranssaction(transsaction);
        }
    }

    /** true si alguna fila cumple los filtros; un error sube (la capa REST responde 409). */
    public boolean exists(BusquedaModel busq) {
        Long transsaction = getIdTrans();
        String nameClazz = busq == null ? null : busq.getEntity();
        try {
            EntityType o = entidadRaiz(nameClazz, transsaction);
            Class domainClass = o.getJavaType();
            CriteriaBuilder builder = this.getEntityManager().getCriteriaBuilder();
            CriteriaQuery<Long> countQuery = builder.createQuery(Long.class);
            updateJoinMappings(transsaction, domainClass);

            Root from = countQuery.from(domainClass);
            Predicate[] preds = processWhere(transsaction, builder, from, busq.getFilters(), countQuery);
            if (busq.getDistinct() != null && busq.getDistinct().equals(true)) {
                countQuery.select(builder.countDistinct(from)).where(preds);
            } else {
                countQuery.select(builder.count(from)).where(preds);
            }
            TypedQuery<Long> countTyped = this.getEntityManager().createQuery(countQuery);
            aplicarTimeout(countTyped);
            Long count = countTyped.getSingleResult();
            return count != null && count > 0;
        } catch (StackOverflowError e) {
            throw demasiadoAnidada(nameClazz);
        } finally {
            removeTranssaction(transsaction);
        }
    }

    /**
     * Elimina por id la entidad o el arreglo del modelo. Lista vacía, un elemento sin id o un id
     * que no existe responden 409 y no se elimina nada (la transacción se revierte).
     */
    @Transactional
    public boolean deleteModelAll(GuardarModel model) {
        Long transsaction = getIdTrans();
        try {
            if (model == null) {
                throw new FiltroInvalidoException("Eliminar: " + Messages.NO_DATO_ERROR_MENSAJE, null);
            }
            EntityType o = entidadEscritura(model.getEntity(), transsaction);
            List<Object> entidades = leerEntidades(model.getData(), o.getJavaType(), o.getJavaType().getSimpleName());
            boolean deleteAll = deleteAll(entidades);
            LOGGER.log(Level.FINE, "Eliminados " + entidades.size() + " registros de " + o.getName());
            return deleteAll;
        } finally {
            removeTranssaction(transsaction);
        }
    }

    /**
     * Elimina cada entidad por su id. Revisa primero que todas tengan id; si una no existe (0
     * filas) responde 409 y la transacción se revierte. Lista vacía: 409.
     */
    @Transactional
    public boolean deleteAll(Collection list) {
        if (list == null || list.isEmpty()) {
            throw new FiltroInvalidoException("Eliminar: la lista esta vacia", null);
        }
        Long transsaction = getIdTrans();
        try {
            List<Object[]> plan = new ArrayList<>(list.size());
            for (Object entity : list) {
                if (entity == null) {
                    throw new FiltroInvalidoException("Eliminar: elemento vacio en la lista", null);
                }
                EntityType o = getEntityTypeFromCache(entity.getClass().getSimpleName(), transsaction);
                if (o == null) {
                    throw entidadNoEncontrada(entity.getClass().getSimpleName());
                }
                String idName = o.getId(o.getIdType().getJavaType()).getName();
                Field f = campo(entity.getClass(), idName);
                Object idVal = f == null ? null : f.get(entity);
                if (idVal == null) {
                    throw new FiltroInvalidoException("Eliminar: " + o.getName() + " sin id", null);
                }
                plan.add(new Object[]{o, idName, idVal});
            }
            CriteriaBuilder cb = this.getEntityManager().getCriteriaBuilder();
            int n = 0;
            for (Object[] p : plan) {
                EntityType o = (EntityType) p[0];
                CriteriaDelete criteriaDelete = cb.createCriteriaDelete(o.getJavaType());
                Root from = criteriaDelete.from(o.getJavaType());
                criteriaDelete.where(cb.equal(from.get((String) p[1]), p[2]));
                int filas = this.getEntityManager().createQuery(criteriaDelete).executeUpdate();
                if (filas == 0) {
                    throw new FiltroInvalidoException("Eliminar: no existe " + o.getName() + " con ese id", null);
                }
                if (++n % JDBC_BATCH_SIZE == 0) {
                    this.getEntityManager().flush();
                    this.getEntityManager().clear();
                }
            }
            this.getEntityManager().flush();
            this.getEntityManager().clear();
            return true;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Eliminar: no se pudo leer el id", e);
        } finally {
            removeTranssaction(transsaction);
        }
    }

    /** Total de filas que cumplen los filtros; un error sube (la capa REST responde 409). */
    @Override
    public Long count(BusquedaModel searchCriteria) {
        String nameClazz = searchCriteria == null ? null : searchCriteria.getEntity();
        Long idTrans = getIdTrans();
        try {
            EntityType o = entidadRaiz(nameClazz, idTrans);
            Class domainClass = o.getJavaType();
            updateJoinMappings(idTrans, domainClass);
            CriteriaBuilder builder = this.getEntityManager().getCriteriaBuilder();
            Long count = countData(searchCriteria, builder, domainClass, idTrans);
            Utilities.logs(this, "Registros encontrados", count);
            return count;
        } catch (StackOverflowError e) {
            throw demasiadoAnidada(nameClazz);
        } finally {
            removeTranssaction(idTrans);
        }
    }
}
