package com.bancolab.domain.fraude;

import java.time.Duration;

/** Bloquea cuando una tarjeta acumula demasiadas compras autorizadas en una ventana corta. */
public record PoliticaVelocidad(int maximoCompras, Duration ventana) {
    public PoliticaVelocidad {
        if (maximoCompras < 1 || ventana.isNegative() || ventana.isZero()) {
            throw new IllegalArgumentException("Política de velocidad inválida");
        }
    }

    public boolean sospechosa(long comprasEnVentana) {
        return comprasEnVentana >= maximoCompras;
    }
}
