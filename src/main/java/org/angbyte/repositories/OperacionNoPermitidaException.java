package org.angbyte.repositories;

/**
 * La operación está deshabilitada por configuración (escritura apagada o entidad fuera de la
 * lista permitida). La capa REST la responde con 403 sin tocar la base.
 */
public class OperacionNoPermitidaException extends RuntimeException {

    public OperacionNoPermitidaException(String message) {
        super(message);
    }
}
