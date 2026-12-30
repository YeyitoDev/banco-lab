package com.bancolab.infrastructure.mongo;

import com.bancolab.domain.comun.Moneda;
import com.bancolab.domain.comun.Monto;
import org.bson.Document;
import org.bson.types.Decimal128;

final class Montos {
    private Montos() {}

    /** Decimal128 conserva los céntimos exactos y permite sumar dentro de MongoDB. */
    static Document aDocumento(Monto monto) {
        return monto == null ? null : new Document("valor", new Decimal128(monto.valor())).append("moneda", monto.moneda().name());
    }

    static Monto aMonto(Document d) {
        return d == null ? null : new Monto(d.get("valor", Decimal128.class).bigDecimalValue(), Moneda.valueOf(d.getString("moneda")));
    }
}
