package com.bancolab.domain.cliente;

/** Agregado. El documento identifica a la persona y no cambia; los datos personales sí. */
public record Cliente(String id, Documento documento, DatosPersonales datos, long version) {

    public static Cliente nuevo(String id, Documento documento, DatosPersonales datos) {
        return new Cliente(id, documento, datos, 0);
    }

    public Cliente conDatos(DatosPersonales nuevos) {
        return new Cliente(id, documento, nuevos, version);
    }
}
