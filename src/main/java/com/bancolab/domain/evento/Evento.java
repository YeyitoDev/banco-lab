package com.bancolab.domain.evento;

import java.time.Instant;
import java.util.Map;

/** Hecho ya ocurrido. La clave decide la partición y, con ella, el orden. */
public record Evento(String id, Tipo tipo, Instant ocurridoEn, String clave, Map<String, String> datos) {
    public enum Tipo { TRANSACCION_AUTORIZADA, TRANSACCION_RECHAZADA, TARJETA_BLOQUEADA }
}
