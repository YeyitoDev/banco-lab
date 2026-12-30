package com.bancolab.domain.contrato;

import com.bancolab.domain.comun.Monto;
import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.domain.tarjeta.Tarjeta;

/** Agregado dueño de la línea de crédito: titular y adicionales consumen el mismo saldo. */
public record Contrato(String id, String clienteId, Monto linea, Monto utilizado, String tarjetaTitularId, long version) {

    public static Contrato nuevo(String id, String clienteId, Monto linea) {
        return new Contrato(id, clienteId, linea.exigirPositivo(), Monto.cero(linea.moneda()), null, 0);
    }

    public Contrato conTitular(Tarjeta tarjeta) {
        if (tarjetaTitularId != null) {
            throw new ReglaDeNegocioException("CONTRATO_CON_TITULAR", "El contrato ya tiene tarjeta titular");
        }
        if (!clienteId.equals(tarjeta.clienteId())) {
            throw new ReglaDeNegocioException("CLIENTE_DISTINTO", "La tarjeta y el contrato son de clientes distintos");
        }
        return new Contrato(id, clienteId, linea, utilizado, tarjeta.id(), version);
    }

    public Monto disponible() {
        return linea.menos(utilizado);
    }

    public Contrato cargar(Monto monto) {
        if (monto.mayorQue(disponible())) {
            throw new ReglaDeNegocioException("LINEA_INSUFICIENTE", "La línea disponible no alcanza");
        }
        return new Contrato(id, clienteId, linea, utilizado.mas(monto), tarjetaTitularId, version);
    }

    public Contrato abonar(Monto monto) {
        if (monto.mayorQue(utilizado)) {
            throw new ReglaDeNegocioException("PAGO_EXCEDE_DEUDA", "El pago supera la deuda");
        }
        return new Contrato(id, clienteId, linea, utilizado.menos(monto), tarjetaTitularId, version);
    }
}
