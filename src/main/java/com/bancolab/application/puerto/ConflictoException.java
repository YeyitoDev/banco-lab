package com.bancolab.application.puerto;

/** El registro ya existe o cambió mientras se procesaba. */
public class ConflictoException extends RuntimeException {
    public ConflictoException(String mensaje) {
        super(mensaje);
    }
}
