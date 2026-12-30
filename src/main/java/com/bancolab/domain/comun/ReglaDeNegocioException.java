package com.bancolab.domain.comun;

/** Una regla del dominio impide la operación. El código es estable y viaja al canal. */
public class ReglaDeNegocioException extends RuntimeException {
    private final String codigo;

    public ReglaDeNegocioException(String codigo, String mensaje) {
        super(mensaje);
        this.codigo = codigo;
    }

    public String codigo() {
        return codigo;
    }
}
