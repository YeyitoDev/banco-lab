package com.bancolab.infrastructure.mongo;

import com.bancolab.application.puerto.TransaccionRepository;
import com.bancolab.domain.transaccion.Transaccion;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.bson.Document;

public class TransaccionRepositoryMongo implements TransaccionRepository {
    private static final String COLECCION = "transacciones";

    private final SesionMongo mongo;

    public TransaccionRepositoryMongo(SesionMongo mongo) {
        this.mongo = mongo;
    }

    @Override
    public Optional<Transaccion> buscarPorIdempotencia(String canal, String clave) {
        return mongo.primero(COLECCION, Filters.and(Filters.eq("canal", canal), Filters.eq("claveIdempotencia", clave)))
                .map(TransaccionRepositoryMongo::leer);
    }

    @Override
    public void registrar(Transaccion t) {
        mongo.insertar(COLECCION, new Document("_id", t.id()).append("canal", t.canal())
                .append("claveIdempotencia", t.claveIdempotencia()).append("tipo", t.tipo().name())
                .append("tarjetaId", t.tarjetaId()).append("contratoId", t.contratoId())
                .append("monto", Montos.aDocumento(t.monto())).append("comercio", t.comercio())
                .append("fecha", Date.from(t.fecha())).append("estado", t.estado().name()).append("motivo", t.motivo()));
    }

    @Override
    public List<Transaccion> ultimas(String tarjetaId, int limite) {
        List<Transaccion> lista = new ArrayList<>();
        mongo.buscar(COLECCION, Filters.eq("tarjetaId", tarjetaId)).sort(Sorts.descending("fecha")).limit(limite)
                .forEach(d -> lista.add(leer(d)));
        return lista;
    }

    @Override
    public long contarCompras(String tarjetaId, Instant desde, Instant hasta) {
        return mongo.contar(COLECCION, Filters.and(Filters.eq("tarjetaId", tarjetaId), Filters.eq("tipo", "COMPRA"),
                Filters.eq("estado", "AUTORIZADA"), Filters.gt("fecha", Date.from(desde)), Filters.lte("fecha", Date.from(hasta))));
    }

    private static Transaccion leer(Document d) {
        return new Transaccion(d.getString("_id"), d.getString("canal"), d.getString("claveIdempotencia"),
                Transaccion.Tipo.valueOf(d.getString("tipo")), d.getString("tarjetaId"), d.getString("contratoId"),
                Montos.aMonto(d.get("monto", Document.class)), d.getString("comercio"), d.getDate("fecha").toInstant(),
                Transaccion.Estado.valueOf(d.getString("estado")), d.getString("motivo"));
    }
}
