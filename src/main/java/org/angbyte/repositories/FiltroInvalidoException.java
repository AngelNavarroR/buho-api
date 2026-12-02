package org.angbyte.repositories;

/**
 * Un filtro de la búsqueda no se pudo convertir en predicado (campo inexistente, valor que no
 * corresponde al tipo del campo, comparador inválido). La búsqueda falla en vez de ignorarlo.
 */
public class FiltroInvalidoException extends RuntimeException {

    public FiltroInvalidoException(String message, Throwable cause) {
        super(message, cause);
    }
}
