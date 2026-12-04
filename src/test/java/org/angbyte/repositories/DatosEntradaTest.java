package org.angbyte.repositories;

import org.angbyte.model.Respuesta;
import org.angbyte.repositories.BuhoPersistableImplTest.EscrituraPropietario;
import org.angbyte.repositories.BuhoPersistableImplTest.Predio;
import org.angbyte.resources.BuhoApi;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * Datos de entrada (D1-D22). Oráculo: la entrada inválida responde 409 con la cabecera
 * {@code error} y sin cambios en la base; la válida responde 200 con el número de filas o el
 * valor esperado según los datos de {@link BaseH2}.
 */
class DatosEntradaTest extends BaseH2 {

    /** JSON con comillas simples para que la tabla se lea mejor. */
    private static String j(String s) {
        return s.replace('\'', '"');
    }

    private static Arguments c(String id, String ruta, String json, int estado, long esperado) {
        return arguments(id, ruta, j(json), estado, esperado);
    }

    static Stream<Arguments> busquedas() {
        String prop = "{'entity':'Propietario',";
        String pred = "{'entity':'Predio',";
        return Stream.of(
                // D1 comparador desconocido -> 409; alias válidos siguen igual
                c("D1", "findBy", prop + "'filters':{'nombre':{'comparador':'XX','values':['Juan Pérez']}}}", 409, 0),
                c("D1", "findBy", prop + "'filters':{'nombre':{'comparador':'EQQ','values':['Juan Pérez']}}}", 409, 0),
                c("D1", "findBy", prop + "'filters':{'nombre':{'comparador':'=','values':['Juan Pérez']}}}", 200, 1),
                c("D1", "findBy", prop + "'filters':{'nombre':{'comparador':'EQUAL','values':['Juan Pérez']}}}", 200, 1),
                c("D1", "findBy", prop + "'filters':{'nombre':{'comparador':'ISNOTNULL'}}}", 200, 2),
                // D2 NOT_LIKE / NOT_CONTAINS = no contiene
                c("D2", "findBy", prop + "'filters':{'nombre':{'comparador':'NOT_LIKE','values':['Pér']}}}", 200, 1),
                c("D2", "findBy", prop + "'filters':{'nombre':{'comparador':'NOT_CONTAINS','values':['García']}}}", 200, 1),
                c("D2", "findBy", prop + "'filters':{'nombre':{'comparador':'NOT_LIKE','values':['Juan','María']}}}", 200, 0),
                // D3 condición sin valores o con claves desconocidas
                c("D3", "findBy", prop + "'filters':{'nombre':{'comparator':'EQ','valores':['Juan Pérez']}}}", 409, 0),
                c("D3", "findBy", prop + "'filters':{'nombre':{'comparador':'EQ'}}}", 409, 0),
                c("D3", "findBy", prop + "'filters':{'nombre':{'comparador':'GT','values':[]}}}", 409, 0),
                c("D3", "findBy", prop + "'filters':{'nombre':{'comparador':'IS_NULL'}}}", 200, 0),
                // D4 lista directa = IN exacto
                c("D4", "findBy", prop + "'filters':{'nombre':['Juan Pérez','María García']}}", 200, 2),
                c("D4", "findBy", prop + "'filters':{'nombre':['Juan Pérez']}}", 200, 1),
                c("D4", "findBy", prop + "'filters':{'nombre':['juan pérez']}}", 200, 0),
                // D5 ruta inválida en filtros, columnas y OR
                c("D5", "findBy", prop + "'filters':{'predio.noExiste':1}}", 409, 0),
                c("D5", "findBy", prop + "'columns':['predio.noExiste']}", 409, 0),
                c("D5", "findBy", prop + "'filters':{'id':{'comparador':'OR','values':[{'predio.noExiste':1}]}}}", 409, 0),
                // D6 conversiones estrictas
                c("D6", "findBy", pred + "'filters':{'activo':'si'}}", 409, 0),
                c("D6", "findBy", pred + "'filters':{'activo':' true '}}", 200, 1),
                c("D6", "findBy", pred + "'filters':{'pisos':'abc'}}", 409, 0),
                c("D6", "findBy", pred + "'filters':{'pisos':'3'}}", 200, 1),
                c("D6", "findBy", pred + "'filters':{'id':'x'}}", 409, 0),
                // D7 fechas
                c("D7", "findBy", "{'entity':'EscrituraPropietario','filters':{'fecha':'2024-02-30'}}", 409, 0),
                c("D7", "findBy", "{'entity':'EscrituraPropietario','filters':{'fecha':'123'}}", 409, 0),
                c("D7", "findBy", "{'entity':'EscrituraPropietario','filters':{'fecha':'2024-02-28'}}", 200, 0),
                // D8 orders
                c("D8", "findBy", prop + "'orders':{'noExiste':'ASC'}}", 409, 0),
                c("D8", "findBy", prop + "'orders':{'nombre':'ASCX'}}", 409, 0),
                c("D8", "findBy", prop + "'orders':{'nombre':' desc '}}", 200, 2),
                c("D8", "findBy", prop + "'orders':{'nombre':'noExiste'}}", 409, 0),
                // D9 LEFT JOIN: las relaciones nulas no quitan filas
                c("D9", "findBy", pred + "'orders':{'padre.claveCat':'ASC'},'distinct':false}", 200, 2),
                c("D9", "findBy", pred + "'columns':['claveCat','padre.claveCat']}", 200, 2),
                c("D9", "findBy", pred + "'filters':{'padre.claveCat':{'comparador':'IS_NULL'}}}", 200, 2),
                c("D9", "findBy/count", pred + "'orders':{'padre.claveCat':'ASC'}}", 200, 2),
                // D10 columns / functions inválidas
                c("D10", "findBy", prop + "'columns':['noExiste']}", 409, 0),
                c("D10", "findBy", prop + "'functions':{'id':'noExiste'}}", 409, 0),
                c("D10", "findBy", prop + "'columns':['id','(select 1)']}", 409, 0),
                c("D10", "findBy", prop + "'functions':{'count':'id'},'distinct':false}", 200, 1),
                // D11 seek
                c("D11", "findBy/page", prop + "'seek':true,'cursorField':'id','first':0,'pageSize':5}", 409, 0),
                c("D11", "findBy/page", prop + "'seek':true,'cursorField':'id','cursorDirection':'SIDEWAYS','first':0,'pageSize':5}", 409, 0),
                c("D11", "findBy/page", prop + "'seek':true,'cursorField':'id','cursorDirection':'ASC','cursorIdValue':1,'first':0,'pageSize':5}", 409, 0),
                c("D11", "findBy/page", prop + "'seek':true,'cursorField':'id','cursorDirection':' asc ','first':0,'pageSize':5}", 200, 2),
                // D12 groupsBy
                c("D12", "findBy", pred + "'groupsBy':['claveCat'],'columns':['claveCat'],'distinct':false}", 200, 2),
                c("D12", "findBy", pred + "'groupsBy':['claveCat'],'distinct':false}", 200, 2),
                c("D12", "findBy", pred + "'groupsBy':['noExiste'],'distinct':false}", 409, 0),
                c("D12", "findBy", pred + "'groupsBy':['padre.noExiste'],'functions':{'count':'id'}}", 409, 0),
                // D13 /findBy/max
                c("D13", "findBy/max", pred + "'columns':['pisos']}", 200, 5),
                c("D13", "findBy/max", pred + "'columns':['pisos'],'filters':{'activo':true}}", 200, 3),
                c("D13", "findBy/max", pred + "'columns':['pisos'],'filters':{'claveCat':'nada'}}", 200, 0),
                c("D13", "findBy/max", pred + "'filters':{'activo':true}}", 409, 0),
                // D16 LIKE con varios valores = OR; vacío = 409
                c("D16", "findBy", prop + "'filters':{'nombre':{'comparador':'LIKE','values':['Juan','María']}}}", 200, 2),
                c("D16", "findBy", prop + "'filters':{'nombre':{'comparador':'STARTS_WITH','values':['Ju','Ma']}}}", 200, 2),
                c("D16", "findBy", prop + "'filters':{'nombre':{'comparador':'CONTAINS','values':[]}}}", 409, 0),
                c("D16", "findBy", prop + "'filters':{'nombre':{'comparador':'ENDS_WITH','values':['Pérez','nada']}}}", 200, 1),
                // D18 sin resultados = []
                c("D18", "findBy", prop + "'columns':['nombre'],'filters':{'nombre':'nadie'}}", 200, 0),
                c("D18", "findBy", prop + "'functions':{'nombre':'nombre'},'filters':{'nombre':'nadie'}}", 200, 0),
                c("D18", "findBy", prop + "'filters':{'nombre':'nadie'}}", 200, 0),
                // D19 / D22 count y exists relanzan
                c("D22", "findBy/count", prop + "'filters':{'noExiste':1}}", 409, 0),
                c("D22", "findBy/exists", prop + "'filters':{'noExiste':1}}", 409, 0),
                c("D22", "findBy/count", prop + "'filters':{'nombre':{'comparador':'XX','values':['a']}}}", 409, 0),
                c("D22", "findBy/exists", prop + "'filters':{'nombre':'Juan Pérez'}}", 200, 1),
                // D21 NE con varios valores = NOT IN
                c("D21", "findBy", prop + "'filters':{'nombre':{'comparador':'NE','values':['Juan Pérez','María García']}}}", 200, 0),
                c("D21", "findBy", prop + "'filters':{'nombre':{'comparador':'NE','values':['Juan Pérez']}}}", 200, 1),
                c("D21", "findBy", prop + "'filters':{'nombre':{'comparador':'NE','values':['x','y']}}}", 200, 2)
        );
    }

    @ParameterizedTest(name = "{0} {1} -> {3}/{4}: {2}")
    @MethodSource("busquedas")
    void busqueda(String id, String ruta, String json, int estado, long esperado) {
        ResponseEntity<?> r = buscar(api(), ruta, json);
        assertEquals(estado, r.getStatusCode().value(), id + " cabecera error=" + error(r));
        if (estado == 409) {
            assertNotNull(error(r), "409 lleva la cabecera error");
            return;
        }
        Object b = r.getBody();
        assertNotNull(b, "nunca cuerpo vacío");
        long valor = b instanceof List ? ((List<?>) b).size()
                : b instanceof Boolean ? ((Boolean) b ? 1 : 0)
                : ((Number) b).longValue();
        assertEquals(esperado, valor, id);
    }

    // ---------------------------------------------------------------- D8 orden real

    @ParameterizedTest(name = "D8 dirección {0}")
    @ValueSource(strings = {"desc", " DESC ", "Desc"})
    void d8DireccionSinDistinguirMayusculas(String dir) {
        ResponseEntity<?> r = buscar(api(), "findBy", j("{'entity':'Propietario','columns':['nombre'],'orders':{'nombre':'" + dir + "'}}"));
        assertEquals(200, r.getStatusCode().value(), error(r));
        List<?> filas = (List<?>) r.getBody();
        assertEquals("María García", ((java.util.Map<?, ?>) filas.get(0)).values().iterator().next());
    }

    // ---------------------------------------------------------------- D17 rootSize real

    @ParameterizedTest(name = "D17 first={0} pageSize={1}")
    @org.junit.jupiter.params.provider.CsvSource({"10,5", "1,1", "0,1", "2,0"})
    void d17RootSizeReal(int first, int pageSize) {
        ResponseEntity<?> r = buscar(api(), "findBy/page",
                j("{'entity':'Propietario','first':" + first + ",'pageSize':" + pageSize + ",'orders':{'id':'ASC'}}"));
        assertEquals(200, r.getStatusCode().value(), error(r));
        assertEquals("2", r.getHeaders().getFirst("rootSize"));
    }

    // ---------------------------------------------------------------- D14 eliminar

    private Long idEscritura(String num) {
        return em.createQuery("SELECT e.id FROM EscrituraPropietario e WHERE e.numEscritura = :n", Long.class)
                .setParameter("n", num).getSingleResult();
    }

    @Test
    void d14EliminarPorIdDaEstadoTrue() {
        ResponseEntity<?> r = escribir(api(), "eliminar/entiti",
                j("{'entity':'EscrituraPropietario','data':'{\\'id\\':" + idEscritura("ESC-002") + "}'}"));
        assertEquals(200, r.getStatusCode().value(), error(r));
        Object b = r.getBody();
        assertTrue(b instanceof Respuesta ? ((Respuesta) b).getEstado() : (Boolean) b);
        assertEquals(2, contar("EscrituraPropietario"));
    }

    @ParameterizedTest(name = "D14 eliminar inválido: {0}")
    @ValueSource(strings = {"vacia", "inexistente", "mezcla", "sin-id"})
    void d14EliminarInvalidoNoBorraNada(String caso) {
        long id1 = idEscritura("ESC-001");
        String data = switch (caso) {
            case "vacia" -> "[]";
            case "inexistente" -> "{'id':999999}";
            case "mezcla" -> "[{'id':" + id1 + "},{'id':999999}]";
            default -> "[{'id':" + id1 + "},{'numEscritura':'X'}]";
        };
        ResponseEntity<?> r = escribir(api(), "eliminar/entiti",
                j("{'entity':'EscrituraPropietario','data':'" + data.replace("'", "\\'") + "'}"));
        assertEquals(409, r.getStatusCode().value());
        assertNotNull(error(r));
        assertEquals(3, contar("EscrituraPropietario"), "no se borra nada");
    }

    // ---------------------------------------------------------------- D14 guardar

    @ParameterizedTest(name = "D14 guardar inválido: {0}")
    @ValueSource(strings = {"campo-inexistente", "accion-desconocida", "mayor-sobre-texto", "lista-vacia", "json-roto"})
    void d14GuardarInvalidoNoPersisteNada(String caso) {
        String data = "[{'numEscritura':'N-1'},{'numEscritura':'N-2'}]";
        String validaciones = switch (caso) {
            case "campo-inexistente" -> "{'noExiste':{'descripcionCampo':'x','acciones':['ISNOTNULL']}}";
            case "accion-desconocida" -> "{'numEscritura':{'descripcionCampo':'x','acciones':['RARO']}}";
            case "mayor-sobre-texto" -> "{'numEscritura':{'descripcionCampo':'x','acciones':['>']}}";
            default -> "{}";
        };
        if ("lista-vacia".equals(caso)) data = "[]";
        if ("json-roto".equals(caso)) data = "[{'numEscritura':";
        ResponseEntity<?> r = escribir(api(), "save/entiti", j("{'entity':'EscrituraPropietario','data':'"
                                                                  + data.replace("'", "\\'") + "','validaciones':" + validaciones + "}"));
        assertEquals(409, r.getStatusCode().value());
        assertEquals(3, contar("EscrituraPropietario"), "no se guarda ninguno");
    }

    @ParameterizedTest(name = "D14 validación en la jerarquía/ruta: {0}")
    @ValueSource(strings = {"propietario.nombre", "numEscritura", "propietario.predio.claveCat"})
    void d14ValidacionPorRuta(String ruta) {
        String data = "{'numEscritura':'N-9','propietario':{'id':" + idJuan + ",'nombre':'Juan Pérez','predio':{'id':" + idP1
                      + ",'claveCat':'" + P1 + "'}}}";
        ResponseEntity<?> r = escribir(api(), "save/entiti", j("{'entity':'EscrituraPropietario','data':'"
                                                                  + data.replace("'", "\\'") + "','validaciones':{'" + ruta
                                                                  + "':{'descripcionCampo':'x','acciones':['ISNOTNULL']}}}"));
        assertEquals(200, r.getStatusCode().value(), error(r));
        assertTrue(((Respuesta) r.getBody()).getEstado());
        assertEquals(4, contar("EscrituraPropietario"));
    }

    // ---------------------------------------------------------------- D15 autorreferencias y parcial

    private void ponerPadre() {
        em.getTransaction().begin();
        em.createQuery("UPDATE Predio p SET p.padre = (SELECT q FROM Predio q WHERE q.id = :p2) WHERE p.id = :p1")
                .setParameter("p1", idP1).setParameter("p2", idP2).executeUpdate();
        em.getTransaction().commit();
        em.clear();
    }

    @ParameterizedTest(name = "D15 /save/entiti/map parcial: {0}")
    @ValueSource(strings = {"direccion", "pisos", "activo"})
    void d15ParcialSoloCambiaLoQueVino(String campo) {
        ponerPadre();
        String valor = switch (campo) {
            case "pisos" -> "9";
            case "activo" -> "false";
            default -> "'Nueva 1'";
        };
        ResponseEntity<?> r = escribir(api(), "save/entiti/map",
                j("{'entity':'Predio','dataMap':{'id':" + idP1 + ",'" + campo + "':" + valor + "}}"));
        assertEquals(200, r.getStatusCode().value(), error(r));
        Predio p = em.find(Predio.class, idP1);
        assertEquals(P1, p.getClaveCat());
        assertEquals("clave-p1", p.getSecreto(), "@JsonIgnore no se pisa");
        assertNotNull(p.getPadre(), "la autorreferencia no se pisa");
        assertEquals("direccion".equals(campo) ? "Nueva 1" : "Av. Principal 123", p.getDireccion());
        assertEquals("pisos".equals(campo) ? 9 : 3, p.getPisos());
        assertEquals(!"activo".equals(campo), p.getActivo());
    }

    @ParameterizedTest(name = "D15 parcial inválido: {0}")
    @ValueSource(strings = {"noExiste", "secreto", "id-inexistente"})
    void d15ParcialInvalido(String caso) {
        String json = switch (caso) {
            case "noExiste" -> "{'entity':'Predio','dataMap':{'id':" + idP1 + ",'noExiste':1}}";
            case "secreto" -> "{'entity':'Predio','dataMap':{'id':" + idP1 + ",'secreto':'x'}}";
            default -> "{'entity':'Predio','dataMap':{'id':999999,'direccion':'x'}}";
        };
        ResponseEntity<?> r = escribir(api(), "save/entiti/map", j(json));
        assertEquals(409, r.getStatusCode().value());
        assertEquals("clave-p1", em.find(Predio.class, idP1).getSecreto());
    }

    @ParameterizedTest(name = "D15 /save/entiti conserva la autorreferencia: {0}")
    @ValueSource(strings = {"objeto", "arreglo", "nuevo"})
    void d15GuardarConAutorreferencia(String caso) {
        String predio = "nuevo".equals(caso)
                ? "{'claveCat':'NUEVA','direccion':'d','padre':{'id':" + idP2 + "}}"
                : "{'id':" + idP1 + ",'claveCat':'" + P1 + "','direccion':'d','padre':{'id':" + idP2 + "}}";
        String data = "arreglo".equals(caso) ? "[" + predio + "]" : predio;
        ResponseEntity<?> r = escribir(api(), "save/entiti", j("{'entity':'Predio','data':'" + data.replace("'", "\\'") + "'}"));
        assertEquals(200, r.getStatusCode().value(), error(r));
        Long id = "nuevo".equals(caso) ? ((Respuesta) r.getBody()).getId() : idP1;
        Predio p = em.find(Predio.class, id);
        assertNotNull(p.getPadre(), "el padre se guarda");
        assertEquals(idP2, p.getPadre().getId());
    }

    // ---------------------------------------------------------------- D14 escritura deshabilitada / entidades

    @ParameterizedTest(name = "escritura deshabilitada: {0}")
    @ValueSource(strings = {"save/entiti", "save/entiti/map", "eliminar/entiti"})
    void escrituraDeshabilitadaDa403(String ruta) {
        props.getEscritura().setHabilitada(false);
        BuhoApi api = api();
        String json = "save/entiti/map".equals(ruta)
                ? j("{'entity':'Predio','dataMap':{'id':" + idP1 + ",'direccion':'x'}}")
                : j("{'entity':'EscrituraPropietario','data':'{\\'id\\':" + idEscritura("ESC-001") + "}'}");
        ResponseEntity<?> r = escribir(api, ruta, json);
        assertEquals(403, r.getStatusCode().value());
        assertEquals(3, contar("EscrituraPropietario"));
        assertEquals("Av. Principal 123", em.find(Predio.class, idP1).getDireccion());
    }

    @ParameterizedTest(name = "entidades permitidas: {0}")
    @ValueSource(strings = {"Propietario", "Predio", "EscrituraPropietario"})
    void entidadesPermitidas(String entidad) {
        props.setEntidadesPermitidas(List.of("Propietario"));
        ResponseEntity<?> r = buscar(api(), "findBy", j("{'entity':'" + entidad + "'}"));
        assertEquals("Propietario".equals(entidad) ? 200 : 409, r.getStatusCode().value());
        // Un join a una entidad no permitida también se rechaza.
        ResponseEntity<?> j = buscar(api(), "findBy", j("{'entity':'Propietario','filters':{'predio.claveCat':'" + P1 + "'}}"));
        assertEquals(409, j.getStatusCode().value());
        assertNotNull(em.find(EscrituraPropietario.class, idEscritura("ESC-001")));
    }
}
