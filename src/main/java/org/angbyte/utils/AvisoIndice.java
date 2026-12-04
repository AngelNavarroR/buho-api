package org.angbyte.utils;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Avisa, cuando una busqueda paginada tarda demasiado, de que le falta un indice — y dice cual.
 *
 * <p><b>Por que existe.</b> Una grilla pide diez filas, pero si no hay un indice que case con
 * (columnas filtradas por igualdad + columnas de orden), la base tiene que leer y ordenar todas
 * las filas que pasan el filtro para quedarse con esas diez. Eso no se ve por ningun lado: la
 * pantalla simplemente "va lenta", y descubrirlo exige mirar un plan de ejecucion a mano. Este
 * aviso convierte ese sintoma en una instruccion concreta en el log.
 *
 * <p><b>Lo que NO hace.</b> No crea nada ni cambia ninguna consulta: solo mira el catalogo y
 * escribe. La decision de crear el indice —y de si compensa en esa tabla— sigue siendo de una
 * persona.
 *
 * <p><b>Coste.</b> Se dispara solo por encima del umbral, y el veredicto se recuerda por
 * (tabla + columnas), asi que una misma pantalla lo calcula una vez y no vuelve a consultar el
 * catalogo.
 */
public final class AvisoIndice {

    private static final Logger LOG = Logger.getLogger(AvisoIndice.class.getName());

    /** Veredictos ya calculados: evita ir al catalogo en cada consulta lenta repetida. */
    private static final ConcurrentHashMap<String, Boolean> YA_AVISADO = new ConcurrentHashMap<>();

    /**
     * Sugerencias detectadas, para poder CONSULTARLAS en vez de tener que encontrarlas en el log.
     * Una linea de log se pierde entre miles; esto deja la lista a mano mientras el servicio viva.
     */
    private static final ConcurrentHashMap<String, Sugerencia> SUGERENCIAS = new ConcurrentHashMap<>();

    /** Tope de entradas de cada mapa: al llegar, YA_AVISADO se vacía y SUGERENCIAS deja de crecer. */
    static final int MAX_ENTRADAS = 10_000;

    /** Una falta de indice detectada: donde, con que, cuanto tardo y cuantas veces ha pasado. */
    public static final class Sugerencia {
        private final String tabla;
        private final List<String> filtradoPor;
        private final List<String> ordenadoPor;
        private final String sql;
        private long peorMillis;
        private long veces;
        private String ultimaVez;

        Sugerencia(String tabla, List<String> filtradoPor, List<String> ordenadoPor, String sql, long millis) {
            this.tabla = tabla;
            this.filtradoPor = filtradoPor;
            this.ordenadoPor = ordenadoPor;
            this.sql = sql;
            this.peorMillis = millis;
            this.veces = 1;
            this.ultimaVez = java.time.LocalDateTime.now().toString();
        }

        synchronized void otraVez(long millis) {
            this.veces++;
            if (millis > this.peorMillis) {
                this.peorMillis = millis;
            }
            this.ultimaVez = java.time.LocalDateTime.now().toString();
        }

        public String getTabla() { return tabla; }
        public List<String> getFiltradoPor() { return filtradoPor; }
        public List<String> getOrdenadoPor() { return ordenadoPor; }
        public String getSql() { return sql; }
        public long getPeorMillis() { return peorMillis; }
        public long getVeces() { return veces; }
        public String getUltimaVez() { return ultimaVez; }
    }

    /** Las sugerencias acumuladas, de la mas lenta a la menos. */
    public static List<Sugerencia> sugerencias() {
        List<Sugerencia> out = new ArrayList<>(SUGERENCIAS.values());
        out.sort((a, b) -> Long.compare(b.getPeorMillis(), a.getPeorMillis()));
        return out;
    }

    /** Vacia lo acumulado (util tras crear los indices, para ver si vuelve a aparecer algo). */
    public static void limpiar() {
        SUGERENCIAS.clear();
        YA_AVISADO.clear();
    }

    private AvisoIndice() {
    }

    /**
     * Revisa si la tabla tiene un indice util para este filtro y este orden; si no, lo dice.
     *
     * @param em          para consultar {@code pg_indexes}
     * @param esquema     esquema de la tabla ({@code null} si no se declaro)
     * @param tabla       nombre fisico de la tabla
     * @param columnasEq  columnas filtradas por igualdad (las que pueden ir al principio del indice)
     * @param columnasOrden columnas del ORDER BY, en su orden
     * @param millis      lo que tardo la consulta, solo para el mensaje
     */
    public static void revisar(EntityManager em, String esquema, String tabla,
                               List<String> columnasEq, List<String> columnasOrden, long millis) {
        revisar(em, esquema, tabla, columnasEq, columnasOrden, null, millis);
    }

    /**
     * Igual que el anterior, pero sabiendo ADEMAS por que valor se filtra cada columna de igualdad.
     *
     * <p><b>Por que importa el valor.</b> Con el se puede proponer un indice <b>parcial</b>
     * ({@code ... WHERE estado = 'PENDIENTE'}) en lugar de uno compuesto. La diferencia no esta
     * en la lectura —las dos formas resuelven la misma consulta— sino en <b>lo que cuesta
     * mantenerlo</b>: un indice se paga en cada insert, update y delete de la tabla. Medido en
     * {@code ventas.pedido} (11,9 M de filas):
     *
     * <pre>
     *   (estado, fecha_creacion, id)                    768 MB - lo toca CUALQUIER fila que entre
     *   (fecha_creacion) WHERE estado = 'PENDIENTE'      16 kB - solo las filas que casan
     * </pre>
     *
     * <p><b>Contrapartida honesta:</b> el parcial sirve solo para ESE valor. Si la pantalla filtra
     * por varios estados distintos hace falta uno por valor, o el compuesto de toda la vida. Por
     * eso solo se propone cuando se conoce el valor de <em>todas</em> las columnas de igualdad.
     *
     * @param valorFijo columna fisica -&gt; valor unico por el que se filtra ({@code null} si no se sabe)
     */
    public static void revisar(EntityManager em, String esquema, String tabla,
                               List<String> columnasEq, List<String> columnasOrden,
                               Map<String, String> valorFijo, long millis) {
        try {
            if (tabla == null || (columnasOrden.isEmpty() && columnasEq.isEmpty())) {
                return;
            }
            String tablaCompleta = (esquema == null ? tabla : esquema + "." + tabla);
            // La clave lleva qué columnas tienen valor fijo, no los valores del cliente.
            String clave = tablaCompleta + "|" + columnasEq + "|" + columnasOrden
                    + "|" + (valorFijo == null ? "" : new java.util.TreeSet<>(valorFijo.keySet()).toString());
            if (YA_AVISADO.size() >= MAX_ENTRADAS) {
                YA_AVISADO.clear();
            }
            if (YA_AVISADO.putIfAbsent(clave, Boolean.TRUE) != null) {
                // Ya se reviso esta combinacion: no se vuelve al catalogo, pero si ya estaba
                // marcada como falta de indice se anota que ha vuelto a pasar (y lo que tardo).
                Sugerencia previa = SUGERENCIAS.get(clave);
                if (previa != null) {
                    previa.otraVez(millis);
                }
                return;
            }

            List<String> definiciones = definicionesDeIndices(em, esquema, tabla);
            if (definiciones.isEmpty()) {
                // Sin catalogo accesible (no-Postgres o permisos) no se puede opinar: mejor callar
                // que soltar una recomendacion a ciegas.
                return;
            }

            for (String def : definiciones) {
                if (cubre(def, columnasEq, columnasOrden, valorFijo)) {
                    return; // ya hay un indice que sirve; la lentitud viene de otra cosa
                }
            }

            List<String> necesarias = new ArrayList<>();
            necesarias.addAll(columnasEq);
            necesarias.addAll(columnasOrden);

            // Solo cabe el parcial si se conoce el valor de TODAS las columnas de igualdad y queda
            // algo que ordenar; en otro caso el indice no resolveria la consulta entera.
            boolean cabeParcial = valorFijo != null && !valorFijo.isEmpty()
                    && !columnasOrden.isEmpty() && valorFijo.size() == columnasEq.size();

            String sqlSugerido;
            if (cabeParcial) {
                StringBuilder predicado = new StringBuilder();
                for (Map.Entry<String, String> e : valorFijo.entrySet()) {
                    if (predicado.length() > 0) {
                        predicado.append(" AND ");
                    }
                    predicado.append(e.getKey()).append(" = '")
                            .append(e.getValue().replace("'", "''")).append("'");
                }
                sqlSugerido = "CREATE INDEX CONCURRENTLY "
                        + nombreDeIndice(tabla, valorFijo.values(), columnasOrden)
                        + "\n        ON " + tablaCompleta
                        + " (" + String.join(", ", columnasOrden) + ")"
                        + "\n     WHERE " + predicado + ";";
            } else {
                sqlSugerido = "CREATE INDEX CONCURRENTLY "
                        + nombreDeIndice(tabla, null, necesarias)
                        + "\n        ON " + tablaCompleta
                        + " (" + String.join(", ", necesarias) + ");";
            }

            if (SUGERENCIAS.size() < MAX_ENTRADAS) {
                SUGERENCIAS.put(clave, new Sugerencia(tablaCompleta,
                        new ArrayList<>(columnasEq), new ArrayList<>(columnasOrden), sqlSugerido, millis));
            }

            // En el log, el índice parcial va sin los valores del filtro (pueden ser datos).
            String sqlLog = cabeParcial
                    ? "CREATE INDEX CONCURRENTLY " + nombreDeIndice(tabla, List.of("parcial"), columnasOrden)
                      + "\n        ON " + tablaCompleta + " (" + String.join(", ", columnasOrden) + ")"
                      + "\n     WHERE " + String.join(" = ? AND ", valorFijo.keySet()) + " = ?;"
                    : sqlSugerido;
            LOG.log(Level.WARNING,
                    "Busqueda lenta ({0} ms) sobre {1}: no hay indice que case con el filtro y el"
                            + " orden. Filtra por {2} y ordena por {3}, asi que la base ordena TODAS"
                            + " las filas que pasan el filtro para devolver una pagina."
                            + " Indice que lo resolveria:\n{4}\n"
                            + "  (comprobar antes con EXPLAIN: un indice se paga en cada insert de"
                            + " la tabla, por eso se propone PARCIAL cuando se conoce el valor;"
                            + " el SQL con los valores esta en AvisoIndice.sugerencias())",
                    new Object[]{millis, tablaCompleta, columnasEq, columnasOrden, sqlLog});
        } catch (Exception e) {
            LOG.log(Level.FINE, "No se pudo revisar los indices de " + tabla, e);
        }
    }

    /** Nombre legal de indice: minusculas, sin rarezas y recortado a los 63 bytes de Postgres. */
    public static String nombreDeIndice(String tabla, Collection<String> valores, List<String> columnas) {
        StringBuilder sb = new StringBuilder("ix_").append(tabla);
        if (valores != null) {
            for (String v : valores) {
                sb.append('_').append(v);
            }
        }
        for (String c : columnas) {
            sb.append('_').append(c);
        }
        String nombre = sb.toString().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        return nombre.length() > 63 ? nombre.substring(0, 63) : nombre;
    }

    /**
     * Un indice sirve si empieza por las columnas de igualdad (en cualquier orden entre ellas) y
     * sigue con las de orden en su mismo orden. Es la regla de oro de los indices compuestos.
     *
     * <p>Caso aparte: un indice <b>parcial</b> cuyo WHERE ya fija esas columnas de igualdad al
     * valor que se busca. Ahi las columnas de igualdad no hacen falta DENTRO del indice —todas sus
     * filas cumplen ya el filtro—, asi que basta con que las indexadas sirvan para el orden. Sin
     * esto, el aviso no reconoceria el indice que el mismo propuso y lo seguiria pidiendo.
     */
    public static boolean cubre(String definicion, List<String> columnasEq,
                                 List<String> columnasOrden, Map<String, String> valorFijo) {
        List<String> cols = columnasDe(definicion);
        if (predicadoFijaElFiltro(definicion, columnasEq, valorFijo)) {
            return empiezaPor(cols, columnasOrden);
        }
        if (cols.size() < columnasEq.size() + columnasOrden.size()) {
            return false;
        }
        Set<String> eq = new LinkedHashSet<>(columnasEq);
        int i = 0;
        while (i < cols.size() && !eq.isEmpty()) {
            if (!eq.remove(cols.get(i))) {
                return false; // aparece una columna que no es de igualdad antes de agotarlas
            }
            i++;
        }
        if (!eq.isEmpty()) {
            return false;
        }
        for (String orden : columnasOrden) {
            if (i >= cols.size() || !cols.get(i).equals(orden)) {
                return false;
            }
            i++;
        }
        return true;
    }

    /**
     * Dice si el WHERE de un indice parcial deja fijadas TODAS las columnas de igualdad, y justo
     * con los valores que se estan buscando.
     *
     * <p>Se compara sobre el texto de {@code pg_indexes.indexdef}, que Postgres normaliza asi:
     * {@code WHERE ((estado)::text = 'PENDIENTE'::text)}. Por eso se busca el nombre de la
     * columna y el valor entrecomillado, sin analizar la expresion: basta para no repetir un aviso
     * ya atendido, y un falso negativo solo cuesta un aviso de mas.
     */
    private static boolean predicadoFijaElFiltro(String definicion, List<String> columnasEq,
                                                 Map<String, String> valorFijo) {
        if (valorFijo == null || valorFijo.isEmpty() || columnasEq.isEmpty()) {
            return false;
        }
        int donde = definicion.toUpperCase(Locale.ROOT).lastIndexOf(" WHERE ");
        if (donde < 0) {
            return false;
        }
        String predicado = definicion.substring(donde + 7).toLowerCase(Locale.ROOT);
        for (String col : columnasEq) {
            String valor = valorFijo.get(col);
            if (valor == null
                    || !predicado.contains(col.toLowerCase(Locale.ROOT))
                    || !predicado.contains("'" + valor.toLowerCase(Locale.ROOT) + "'")) {
                return false;
            }
        }
        return true;
    }

    /** Dice si las primeras columnas del indice son exactamente estas, y en este orden. */
    private static boolean empiezaPor(List<String> cols, List<String> esperadas) {
        if (cols.size() < esperadas.size()) {
            return false;
        }
        for (int i = 0; i < esperadas.size(); i++) {
            if (!cols.get(i).equals(esperadas.get(i))) {
                return false;
            }
        }
        return true;
    }

    /** Saca la lista de columnas de un {@code CREATE INDEX ... ON tabla (a, b, c)}. */
    public static List<String> columnasDe(String definicion) {
        List<String> cols = new ArrayList<>();
        int ini = definicion.indexOf('(');
        if (ini < 0) {
            return cols;
        }
        // Se busca el parentesis que CIERRA el primero, contando anidados. Con lastIndexOf(')')
        // un indice parcial se lleva por delante su propio WHERE:
        //   CREATE INDEX ... (fecha_creacion) WHERE ((estado)::text = 'PENDIENTE'::text)
        // y la columna salia como "fecha_creacion)". Las columnas del WHERE, ademas, no cuentan
        // para el orden del indice.
        int nivel = 0, fin = -1;
        for (int i = ini; i < definicion.length(); i++) {
            char ch = definicion.charAt(i);
            if (ch == '(') {
                nivel++;
            } else if (ch == ')') {
                nivel--;
                if (nivel == 0) {
                    fin = i;
                    break;
                }
            }
        }
        if (fin <= ini) {
            return cols;
        }
        String dentro = definicion.substring(ini + 1, fin);
        for (String parte : dentro.split(",")) {
            String col = parte.trim().toLowerCase(Locale.ROOT);
            // quita modificadores: "fecha_creacion DESC NULLS LAST", comillas, etc.
            col = col.replace("\"", "");
            int esp = col.indexOf(' ');
            if (esp > 0) {
                col = col.substring(0, esp);
            }
            if (!col.isEmpty()) {
                cols.add(col);
            }
        }
        return cols;
    }

    /**
     * Nombre fisico de la columna de un atributo: el de {@code @Column(name=...)} si lo declara y,
     * si no, la conversion camelCase -> snake_case que aplica Spring Boot por defecto.
     *
     * <p>Es una aproximacion deliberada: el resultado va a un MENSAJE de log, no a una consulta.
     * Si la estrategia de nombres fuera otra, el aviso seguiria siendo util aunque el nombre
     * exacto haya que ajustarlo a mano.
     */
    public static String columnaDe(Class<?> entidad, String atributo) {
        if (atributo == null || atributo.isEmpty()) {
            return null;
        }
        // Solo atributos propios: una ruta con punto apunta a otra tabla y no entra en el indice.
        if (atributo.indexOf('.') >= 0) {
            return null;
        }
        Class<?> c = entidad;
        while (c != null && c != Object.class) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(atributo);
                jakarta.persistence.Column col = f.getAnnotation(jakarta.persistence.Column.class);
                if (col != null && col.name() != null && !col.name().isEmpty()) {
                    return col.name().toLowerCase(Locale.ROOT);
                }
                jakarta.persistence.JoinColumn jc = f.getAnnotation(jakarta.persistence.JoinColumn.class);
                if (jc != null && jc.name() != null && !jc.name().isEmpty()) {
                    return jc.name().toLowerCase(Locale.ROOT);
                }
                return aSnake(atributo);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        return aSnake(atributo);
    }

    public static String aSnake(String nombre) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < nombre.length(); i++) {
            char ch = nombre.charAt(i);
            if (Character.isUpperCase(ch)) {
                if (i > 0) {
                    sb.append('_');
                }
                sb.append(Character.toLowerCase(ch));
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static List<String> definicionesDeIndices(EntityManager em, String esquema, String tabla) {
        try {
            String sql = "SELECT indexdef FROM pg_indexes WHERE tablename = :t"
                    + (esquema != null ? " AND schemaname = :s" : "");
            Query q = em.createNativeQuery(sql);
            q.setParameter("t", tabla);
            if (esquema != null) {
                q.setParameter("s", esquema);
            }
            List<String> out = new ArrayList<>();
            for (Object o : q.getResultList()) {
                if (o != null) {
                    out.add(o.toString());
                }
            }
            return out;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }
}
