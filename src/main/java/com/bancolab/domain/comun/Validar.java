package com.bancolab.domain.comun;

public final class Validar {
    private Validar() {}

    public static String texto(String valor, String campo, int maximo) {
        if (valor == null || valor.isBlank()) {
            throw new ReglaDeNegocioException("DATO_INVALIDO", campo + " es obligatorio");
        }
        String limpio = valor.strip();
        if (limpio.length() > maximo) {
            throw new ReglaDeNegocioException("DATO_INVALIDO", campo + " supera " + maximo + " caracteres");
        }
        return limpio;
    }

    public static <T> T presente(T valor, String campo) {
        if (valor == null) {
            throw new ReglaDeNegocioException("DATO_INVALIDO", campo + " es obligatorio");
        }
        return valor;
    }
}
