package com.bancolab.domain.tarjeta;

/** Lo único que el dominio ve de un número de tarjeta. */
public record PanProtegido(String cifrado, String huella, String ultimos4) {}
