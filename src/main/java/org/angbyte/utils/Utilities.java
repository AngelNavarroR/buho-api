package org.angbyte.utils;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import jakarta.servlet.http.HttpServletRequest;
import org.angbyte.config.BuhoProperties;
import org.angbyte.model.BusquedaModel;
import org.angbyte.model.GuardarModel;

import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.util.*;
import java.util.logging.Level;

public class Utilities {
    private static final java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(Utilities.class.getName());
    private static BuhoProperties buhoProperties;

    /** Profundidad máxima de anidamiento ({ y [) que se acepta en un JSON de filtros o de datos. */
    public static final int PROFUNDIDAD_MAXIMA = 32;

    /** Con debug, registra la ruta y la entidad (nunca filtros, datos ni filas). */
    public static void logs(Object origen, Object data, HttpServletRequest request, Object result) {
        if (Variables.debug) {
            java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(origen.getClass().getName());
            LOG.log(Level.INFO, request.getRequestURI() + ": " + describir(data) + " result = " + ((result == null) ? "null" : "Con datos"));
        }
    }

    public static void logs(Object origen, String mensaje, Object result) {
        if (Variables.debug) {
            java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(origen.getClass().getName());
            LOG.log(Level.INFO, mensaje + " result = " + ((result == null) ? "null" : (result instanceof Long ? result : "Con datos")));
        }
    }

    public static void logs(Object origen, String mensaje) {
        if (Variables.debug) {
            java.util.logging.Logger LOG = java.util.logging.Logger.getLogger(origen.getClass().getName());
            LOG.log(Level.INFO, mensaje);
        }
    }

    /** Texto para el log de una petición: entidad y tipo, sin valores. */
    public static String describir(Object data) {
        if (data instanceof BusquedaModel b) {
            return "entity=" + b.getEntity();
        }
        if (data instanceof GuardarModel g) {
            return "entity=" + g.getEntity();
        }
        return data == null ? "null" : data.getClass().getSimpleName();
    }

    /**
     * Mayor anidamiento de llaves y corchetes del texto (fuera de cadenas). Se mide antes de
     * pasarlo a Gson, que no tiene límite propio.
     */
    public static int profundidadJson(String json) {
        if (json == null) {
            return 0;
        }
        int nivel = 0;
        int max = 0;
        boolean enCadena = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (enCadena) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    enCadena = false;
                }
            } else if (c == '"') {
                enCadena = true;
            } else if (c == '{' || c == '[') {
                nivel++;
                max = Math.max(max, nivel);
            } else if (c == '}' || c == ']') {
                nivel--;
            }
        }
        return max;
    }

    /**
     * Gson con fechas "yyyy-MM-dd HH:mm:ss", números perezosos y sin estáticos. Salta los campos
     * con {@code @JsonIgnore} y, si {@code saltarPropioTipo}, los del mismo tipo que {@code clazz}.
     */
    /** java.time en texto ISO-8601 (Gson no puede leer sus campos privados en Java 17). */
    private static final TypeAdapterFactory TIEMPO = new TypeAdapterFactory() {
        private final Map<Class<?>, java.util.function.Function<String, Object>> lectores = Map.of(
                java.time.LocalDate.class, java.time.LocalDate::parse,
                java.time.LocalDateTime.class, java.time.LocalDateTime::parse,
                java.time.LocalTime.class, java.time.LocalTime::parse,
                java.time.OffsetDateTime.class, java.time.OffsetDateTime::parse,
                java.time.ZonedDateTime.class, java.time.ZonedDateTime::parse,
                java.time.Instant.class, java.time.Instant::parse);

        @Override
        @SuppressWarnings("unchecked")
        public <T> TypeAdapter<T> create(Gson gson, com.google.gson.reflect.TypeToken<T> type) {
            java.util.function.Function<String, Object> leer = lectores.get(type.getRawType());
            if (leer == null) {
                return null;
            }
            return (TypeAdapter<T>) new TypeAdapter<Object>() {
                @Override
                public void write(com.google.gson.stream.JsonWriter out, Object v) throws java.io.IOException {
                    if (v == null) out.nullValue();
                    else out.value(v.toString());
                }

                @Override
                public Object read(com.google.gson.stream.JsonReader in) throws java.io.IOException {
                    if (in.peek() == com.google.gson.stream.JsonToken.NULL) {
                        in.nextNull();
                        return null;
                    }
                    return leer.apply(in.nextString());
                }
            }.nullSafe();
        }
    };

    private static Gson gsonLectura(Class clazz, boolean saltarPropioTipo) {
        return new GsonBuilder().registerTypeAdapterFactory(TIEMPO).enableComplexMapKeySerialization().setDateFormat("yyyy-MM-dd HH:mm:ss")
                .excludeFieldsWithModifiers(Modifier.STATIC).setObjectToNumberStrategy(ToNumberPolicy.LAZILY_PARSED_NUMBER)
                .setExclusionStrategies(new ExclusionStrategy() {
                    @Override
                    public boolean shouldSkipField(FieldAttributes field) {
                        if (field.getAnnotation(JsonIgnore.class) != null) {
                            return true;
                        }
                        return saltarPropioTipo && field.getDeclaredType().equals(clazz);
                    }

                    @Override
                    public boolean shouldSkipClass(Class<?> c) {
                        return false;
                    }
                }).create();
    }

    /**
     * Convierte el JSON en {@code clazz} o lanza {@link IllegalArgumentException} (sin el texto del
     * JSON en el mensaje). Rechaza el JSON con más de {@link #PROFUNDIDAD_MAXIMA} niveles.
     * Con {@code saltarPropioTipo=false} conserva las autorreferencias (para guardar).
     */
    public static Object leerJson(Object json, Class clazz, boolean saltarPropioTipo) {
        if (json == null) {
            return null;
        }
        String texto = json.toString();
        if (profundidadJson(texto) > PROFUNDIDAD_MAXIMA) {
            throw new IllegalArgumentException("JSON con mas de " + PROFUNDIDAD_MAXIMA + " niveles de anidamiento");
        }
        try {
            return gsonLectura(clazz, saltarPropioTipo).fromJson(texto, clazz);
        } catch (RuntimeException | StackOverflowError e) {
            throw new IllegalArgumentException("JSON no valido para " + clazz.getSimpleName()
                                               + " (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    /** Igual que {@link #leerJson(Object, Class, boolean)} saltando el propio tipo, pero devuelve null si falla. */
    public static Object toObjectFromJson(Object json, Class clazz) {
        try {
            return leerJson(json, clazz, true);
        } catch (IllegalArgumentException e) {
            LOG.log(Level.WARNING, "Transformar json a objeto " + (clazz == null ? "" : clazz.getSimpleName()) + ": " + e.getMessage());
            return null;
        }
    }

    public static Object toObjecttoHashMap(Object json) {
        return toObjecttoHashMap(json, null, null);
    }

    /**
     * Pasa entidades a mapas con Gson, saltando {@code ignoreFields}, {@code ignoreClass}, los
     * {@code @JsonIgnore} y los campos del mismo tipo que la raíz. Los proxies sin cargar salen
     * solo con su id y los ciclos se cortan en el id. Si falla lanza {@link IllegalStateException}.
     */
    public static Object toObjecttoHashMap(Object json, List<String> ignoreFields, List<Class> ignoreClass) {
        if (json == null) {
            return null;
        }
        Class finalParentClazz;
        Type typeOfHashMap;
        if (json instanceof Collection) {
            Collection l = (Collection) json;
            finalParentClazz = l.isEmpty() || l.iterator().next() == null ? Object.class : l.iterator().next().getClass();
            typeOfHashMap = new TypeToken<List<Map<String, Object>>>() {
            }.getType();
        } else {
            typeOfHashMap = new TypeToken<Map<String, Object>>() {
            }.getType();
            finalParentClazz = json.getClass();
        }
        List<String> finalIgnoreFields = ignoreFields == null ? new ArrayList<>() : ignoreFields;
        List<Class> finalIgnoreClass = ignoreClass == null ? new ArrayList<>() : ignoreClass;
        try {
            Gson gson2 = new GsonBuilder().registerTypeAdapterFactory(TIEMPO).enableComplexMapKeySerialization().setDateFormat("yyyy-MM-dd HH:mm:ss")
                    .excludeFieldsWithModifiers(Modifier.STATIC).setObjectToNumberStrategy(ToNumberPolicy.LAZILY_PARSED_NUMBER)
                    .setExclusionStrategies(new ExclusionStrategy() {
                        @Override
                        public boolean shouldSkipField(FieldAttributes field) {
                            if (field.getAnnotation(JsonIgnore.class) != null) {
                                return true;
                            }
                            if (finalIgnoreFields.contains(field.getName())) {
                                return true;
                            }
                            return field.getDeclaredClass().equals(finalParentClazz);
                        }

                        @Override
                        public boolean shouldSkipClass(Class<?> clazz) {
                            return finalIgnoreClass.contains(clazz);
                        }
                    }).registerTypeAdapterFactory(new EntidadSeguraAdapterFactory()).create();
            String js = gson2.toJson(json);
            return gson2.fromJson(js, typeOfHashMap);
        } catch (RuntimeException | StackOverflowError e) {
            int tamano = json instanceof Collection ? ((Collection) json).size() : 1;
            LOG.log(Level.SEVERE, "Transformar a mapa: " + finalParentClazz.getSimpleName() + " (" + tamano + " elementos)", e);
            throw new IllegalStateException("No se pudo convertir el resultado a JSON (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    public static String toJson(Object obj) {
        try {
            if (obj == null) {
                return null;
            }
            Class parentClazz = obj.getClass();
            if (parentClazz.equals(Collection.class) || parentClazz.equals(ArrayList.class)) {
                List c = (List) obj;
                if (c.size() == 0) {
                    return null;
                }
                parentClazz = c.get(0).getClass();
            }
            GsonBuilder builder = new GsonBuilder().registerTypeAdapterFactory(TIEMPO);
            Class finalParentClazz = parentClazz;
            builder.enableComplexMapKeySerialization().setDateFormat("yyyy-MM-dd HH:mm:ss").excludeFieldsWithModifiers(Modifier.STATIC).setExclusionStrategies(new ExclusionStrategy() {
                @Override
                public boolean shouldSkipField(FieldAttributes field) {
                    if (field.getAnnotation(JsonIgnore.class) != null) {
                        return true;
                    }
                    return field.getDeclaredType().equals(finalParentClazz);
                }

                @Override
                public boolean shouldSkipClass(Class<?> clazz) {
                    return false;
                }
            });
            builder.registerTypeAdapterFactory(new EntidadSeguraAdapterFactory());
            Gson gson2 = builder.create();
            return gson2.toJson(obj);
        } catch (RuntimeException | StackOverflowError e) {
            LOG.log(Level.SEVERE, "Generar Json de " + obj.getClass().getSimpleName(), e);
        }
        return null;
    }


    public static String getUltimaPosicion(String key, String s) {
        try {
            String[] sp = key.split(s);
            return sp[sp.length - 1];
        } catch (Exception e) {
            LOG.log(Level.SEVERE, "Obtener ultima posición desde un string.", e);
            return null;
        }
    }

    public static boolean isEmpty(Collection l) {
        if (l == null) {
            return true;
        } else return l.size() == 0;
    }

    @SuppressWarnings("rawtypes")
    public static boolean isNotEmpty(Collection l) {
        return !isEmpty(l);
    }

    @SuppressWarnings("rawtypes")
    public static boolean isEmpty(Object[] l) {
        if (l == null) {
            return true;
        } else return l.length == 0;
    }

    @SuppressWarnings("rawtypes")
    public static boolean isNotEmpty(Object[] l) {
        return !isEmpty(l);
    }
}