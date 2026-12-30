package com.bancolab.infrastructure.kms;

/** Mensaje único a propósito: el detalle ayudaría a un atacante a distinguir por qué falló. */
public class CriptoException extends RuntimeException {
    public CriptoException() {
        super("Mensaje criptográfico inválido");
    }

    public CriptoException(Throwable causa) {
        super("Mensaje criptográfico inválido", causa);
    }
}
