package com.bancolab.domain.tarjeta;

import com.bancolab.domain.comun.Monto;
import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.domain.comun.Validar;
import java.time.YearMonth;

/** Agregado. Solo conoce el PAN cifrado y sus últimos cuatro dígitos. */
public record Tarjeta(
        String id, Tipo tipo, Estado estado, String clienteId, String contratoId, String titularId,
        String panCifrado, String panHuella, String ultimos4, YearMonth vencimiento,
        Monto topePorCompra, String motivoBloqueo, long version) {

    public enum Tipo { TITULAR, ADICIONAL }

    /** EMITIDA: todavía sin contrato, no puede operar. */
    public enum Estado { EMITIDA, ACTIVA, BLOQUEADA }

    public static Tarjeta titular(String id, String clienteId, PanProtegido pan, YearMonth vencimiento) {
        return new Tarjeta(id, Tipo.TITULAR, Estado.EMITIDA, clienteId, null, null,
                pan.cifrado(), pan.huella(), pan.ultimos4(), vencimiento, null, null, 0);
    }

    /** Una adicional nace activa sobre el contrato de su titular. El tope por compra es opcional. */
    public Tarjeta emitirAdicional(String id, String clienteId, PanProtegido pan, YearMonth vencimiento, Monto tope) {
        if (tipo != Tipo.TITULAR || estado != Estado.ACTIVA) {
            throw new ReglaDeNegocioException("TITULAR_NO_ACTIVA", "Se requiere una tarjeta titular activa");
        }
        return new Tarjeta(id, Tipo.ADICIONAL, Estado.ACTIVA, clienteId, contratoId, this.id,
                pan.cifrado(), pan.huella(), pan.ultimos4(), vencimiento, tope, null, 0);
    }

    public Tarjeta asociar(String contrato) {
        if (tipo != Tipo.TITULAR || estado != Estado.EMITIDA) {
            throw new ReglaDeNegocioException("TARJETA_NO_ASOCIABLE", "Solo una titular sin contrato puede asociarse");
        }
        return con(Estado.ACTIVA, contrato, null);
    }

    public Tarjeta bloquear(String motivo) {
        if (estado == Estado.BLOQUEADA) {
            return this;
        }
        return con(Estado.BLOQUEADA, contratoId, Validar.texto(motivo, "motivo", 100));
    }

    public void validarCompra(Monto monto, YearMonth hoy) {
        if (estado != Estado.ACTIVA) {
            throw new ReglaDeNegocioException("TARJETA_NO_ACTIVA", "La tarjeta no está activa");
        }
        if (hoy.isAfter(vencimiento)) {
            throw new ReglaDeNegocioException("TARJETA_VENCIDA", "La tarjeta está vencida");
        }
        if (topePorCompra != null && monto.mayorQue(topePorCompra)) {
            throw new ReglaDeNegocioException("SUPERA_TOPE", "La compra supera el tope de la adicional");
        }
    }

    private Tarjeta con(Estado nuevo, String contrato, String motivo) {
        return new Tarjeta(id, tipo, nuevo, clienteId, contrato, titularId, panCifrado, panHuella, ultimos4,
                vencimiento, topePorCompra, motivo, version);
    }
}
