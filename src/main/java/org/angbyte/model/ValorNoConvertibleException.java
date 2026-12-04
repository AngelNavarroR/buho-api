package org.angbyte.model;

/**
 * Un valor de filtro no se pudo convertir al tipo del campo. El mensaje nombra el tipo, nunca el
 * valor, porque viaja a la cabecera {@code error} y al log.
 */
public class ValorNoConvertibleException extends IllegalArgumentException {

    public ValorNoConvertibleException(String message) {
        super(message);
    }
}
