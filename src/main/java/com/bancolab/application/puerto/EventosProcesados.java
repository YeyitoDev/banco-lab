package com.bancolab.application.puerto;

/** Idempotencia del consumidor. */
public interface EventosProcesados {
    /** @return false si el evento ya se había procesado. */
    boolean registrar(String eventoId);
}
