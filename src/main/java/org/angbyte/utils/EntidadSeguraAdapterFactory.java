package org.angbyte.utils;

import com.google.gson.Gson;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.Hibernate;
import org.hibernate.proxy.HibernateProxy;
import org.hibernate.proxy.LazyInitializer;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.IdentityHashMap;

/**
 * Serializa entidades con Gson sin cargar nada de más: un proxy perezoso sin cargar sale solo con
 * su id, y una entidad que ya se está escribiendo más arriba (ciclo A→B→A) también.
 */
public class EntidadSeguraAdapterFactory implements TypeAdapterFactory {

    private static final ThreadLocal<IdentityHashMap<Object, Boolean>> EN_CURSO =
            ThreadLocal.withInitial(IdentityHashMap::new);

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
        Class<? super T> raw = type.getRawType();
        if (HibernateProxy.class.isAssignableFrom(raw)) {
            return (TypeAdapter<T>) new TypeAdapter<HibernateProxy>() {
                @Override
                public void write(JsonWriter out, HibernateProxy value) throws IOException {
                    escribirProxy(gson, out, value);
                }

                @Override
                public HibernateProxy read(JsonReader in) {
                    throw new UnsupportedOperationException("Not supported");
                }
            };
        }
        if (!raw.isAnnotationPresent(Entity.class)) {
            return null;
        }
        TypeAdapter<T> delegate = gson.getDelegateAdapter(this, type);
        return new TypeAdapter<T>() {
            @Override
            public void write(JsonWriter out, T value) throws IOException {
                if (value == null) {
                    out.nullValue();
                    return;
                }
                IdentityHashMap<Object, Boolean> enCurso = EN_CURSO.get();
                if (enCurso.containsKey(value)) {
                    escribirSoloId(gson, out, value.getClass(), idDe(value));
                    return;
                }
                enCurso.put(value, Boolean.TRUE);
                try {
                    delegate.write(out, value);
                } finally {
                    enCurso.remove(value);
                }
            }

            @Override
            public T read(JsonReader in) throws IOException {
                return delegate.read(in);
            }
        };
    }

    /** Proxy cargado: se escribe la entidad real; sin cargar: solo su id (o null). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void escribirProxy(Gson gson, JsonWriter out, HibernateProxy value) throws IOException {
        if (value == null) {
            out.nullValue();
            return;
        }
        LazyInitializer li = value.getHibernateLazyInitializer();
        if (!Hibernate.isInitialized(value)) {
            escribirSoloId(gson, out, li.getPersistentClass(), li.getIdentifier());
            return;
        }
        Object real = li.getImplementation();
        TypeAdapter adapter = gson.getAdapter(TypeToken.get(real.getClass()));
        adapter.write(out, real);
    }

    /** Escribe {"<campo id>": id}, o null si no se conoce el campo del id. */
    static void escribirSoloId(Gson gson, JsonWriter out, Class<?> clase, Object id) throws IOException {
        Field campo = campoId(clase);
        if (campo == null || id == null) {
            out.nullValue();
            return;
        }
        out.beginObject();
        out.name(campo.getName());
        gson.toJson(id, id.getClass(), out);
        out.endObject();
    }

    private static Object idDe(Object entidad) {
        Field campo = campoId(entidad.getClass());
        if (campo == null) {
            return null;
        }
        try {
            campo.setAccessible(true);
            return campo.get(entidad);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** Campo con @Id o @EmbeddedId en la clase o sus padres; null si no hay. */
    static Field campoId(Class<?> clase) {
        for (Class<?> c = clase; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.isAnnotationPresent(Id.class) || f.isAnnotationPresent(EmbeddedId.class)) {
                    return f;
                }
            }
        }
        return null;
    }
}
