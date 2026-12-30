package com.bancolab.application.puerto;

import com.bancolab.domain.transaccion.Transaccion;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface TransaccionRepository {
    Optional<Transaccion> buscarPorIdempotencia(String canal, String clave);

    void registrar(Transaccion transaccion);

    List<Transaccion> ultimas(String tarjetaId, int limite);

    /** Compras autorizadas con desde &lt; fecha &lt;= hasta. */
    long contarCompras(String tarjetaId, Instant desde, Instant hasta);
}
