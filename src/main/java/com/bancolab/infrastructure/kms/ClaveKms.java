package com.bancolab.infrastructure.kms;

import java.time.Instant;

/** Lo que se persiste de una clave. El material privado siempre va envuelto con la clave maestra. */
public record ClaveKms(String kid, Uso uso, Estado estado, String algoritmo, String publicaJwk, byte[] materialEnvuelto, Instant creadaEn) {

    public enum Uso {
        /** Peticiones que entran por el API. */
        TRANSPORTE,
        /** Respuestas del banco. */
        FIRMA,
        /** Mensajes de Kafka. */
        EVENTOS,
        /** Campos sensibles en MongoDB. */
        DATOS,
        /** HMAC para búsquedas; no rota porque invalidaría los índices. */
        HUELLA
    }

    /** RETIRADA: ya no cifra ni firma, pero aún descifra lo antiguo. */
    public enum Estado { ACTIVA, RETIRADA }

    public ClaveKms retirada() {
        return new ClaveKms(kid, uso, Estado.RETIRADA, algoritmo, publicaJwk, materialEnvuelto, creadaEn);
    }
}
