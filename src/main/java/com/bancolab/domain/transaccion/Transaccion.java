package com.bancolab.domain.transaccion;

import com.bancolab.domain.comun.Monto;
import java.time.Instant;
import java.util.Objects;

/** Hecho inmutable: una transacción rechazada también se registra. */
public record Transaccion(
        String id, String canal, String claveIdempotencia, Tipo tipo, String tarjetaId, String contratoId,
        Monto monto, String comercio, Instant fecha, Estado estado, String motivo) {

    public enum Tipo { COMPRA, PAGO }

    public enum Estado { AUTORIZADA, RECHAZADA }

    /** ¿El reintento pide exactamente lo mismo que la transacción original? */
    public boolean mismaSolicitud(Tipo tipo, String tarjetaId, Monto monto, String comercio) {
        return this.tipo == tipo && this.tarjetaId.equals(tarjetaId) && this.monto.equals(monto)
                && Objects.equals(this.comercio, comercio);
    }
}
