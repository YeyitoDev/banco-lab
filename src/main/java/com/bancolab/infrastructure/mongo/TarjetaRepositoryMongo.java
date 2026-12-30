package com.bancolab.infrastructure.mongo;

import com.bancolab.application.puerto.TarjetaRepository;
import com.bancolab.domain.tarjeta.Tarjeta;
import com.mongodb.client.model.Filters;
import java.time.YearMonth;
import java.util.Optional;
import org.bson.Document;

public class TarjetaRepositoryMongo implements TarjetaRepository {
    private static final String COLECCION = "tarjetas";

    private final SesionMongo mongo;

    public TarjetaRepositoryMongo(SesionMongo mongo) {
        this.mongo = mongo;
    }

    @Override
    public Optional<Tarjeta> buscar(String id) {
        return mongo.primero(COLECCION, Filters.eq("_id", id)).map(d -> new Tarjeta(id,
                Tarjeta.Tipo.valueOf(d.getString("tipo")), Tarjeta.Estado.valueOf(d.getString("estado")),
                d.getString("clienteId"), d.getString("contratoId"), d.getString("titularId"),
                d.getString("panCifrado"), d.getString("panHuella"), d.getString("ultimos4"),
                YearMonth.parse(d.getString("vencimiento")), Montos.aMonto(d.get("topePorCompra", Document.class)),
                d.getString("motivoBloqueo"), d.getLong("version")));
    }

    @Override
    public void guardar(Tarjeta t) {
        mongo.guardarVersionado(COLECCION, new Document("_id", t.id()).append("tipo", t.tipo().name())
                .append("estado", t.estado().name()).append("clienteId", t.clienteId()).append("contratoId", t.contratoId())
                .append("titularId", t.titularId()).append("panCifrado", t.panCifrado()).append("panHuella", t.panHuella())
                .append("ultimos4", t.ultimos4()).append("vencimiento", t.vencimiento().toString())
                .append("topePorCompra", Montos.aDocumento(t.topePorCompra())).append("motivoBloqueo", t.motivoBloqueo()),
                t.version());
    }
}
