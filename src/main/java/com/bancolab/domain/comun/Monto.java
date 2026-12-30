package com.bancolab.domain.comun;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Value object: dinero con dos decimales y moneda. Nunca usa double ni redondea en silencio. */
public record Monto(BigDecimal valor, Moneda moneda) {
    private static final BigDecimal MAXIMO = new BigDecimal("999999999.99");

    public Monto {
        Validar.presente(valor, "monto");
        Validar.presente(moneda, "moneda");
        if (valor.signum() < 0 || valor.compareTo(MAXIMO) > 0) {
            throw new ReglaDeNegocioException("MONTO_INVALIDO", "El monto está fuera de rango");
        }
        try {
            valor = valor.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new ReglaDeNegocioException("MONTO_INVALIDO", "El monto admite dos decimales");
        }
    }

    public static Monto de(String valor, Moneda moneda) {
        String texto = Validar.texto(valor, "monto", 15);
        if (!texto.matches("\\d{1,9}(\\.\\d{1,2})?")) {
            throw new ReglaDeNegocioException("MONTO_INVALIDO", "Formato de monto inválido");
        }
        return new Monto(new BigDecimal(texto), moneda);
    }

    public static Monto cero(Moneda moneda) {
        return new Monto(BigDecimal.ZERO, moneda);
    }

    public Monto exigirPositivo() {
        if (valor.signum() == 0) {
            throw new ReglaDeNegocioException("MONTO_INVALIDO", "El monto debe ser mayor que cero");
        }
        return this;
    }

    public Monto mas(Monto otro) {
        exigirMisma(otro);
        return new Monto(valor.add(otro.valor), moneda);
    }

    public Monto menos(Monto otro) {
        exigirMisma(otro);
        return new Monto(valor.subtract(otro.valor), moneda);
    }

    public boolean mayorQue(Monto otro) {
        exigirMisma(otro);
        return valor.compareTo(otro.valor) > 0;
    }

    private void exigirMisma(Monto otro) {
        if (moneda != otro.moneda) {
            throw new ReglaDeNegocioException("MONEDA_DISTINTA", "Las monedas no coinciden");
        }
    }

    @Override
    public String toString() {
        return valor.toPlainString();
    }
}
