package com.bancolab.infrastructure.mongo;

import com.bancolab.application.puerto.ContratoRepository;
import com.bancolab.domain.contrato.Contrato;
import com.mongodb.client.model.Filters;
import java.util.Optional;
import org.bson.Document;

public class ContratoRepositoryMongo implements ContratoRepository {
    private static final String COLECCION = "contratos";

    private final SesionMongo mongo;

    public ContratoRepositoryMongo(SesionMongo mongo) {
        this.mongo = mongo;
    }

    @Override
    public Optional<Contrato> buscar(String id) {
        return mongo.primero(COLECCION, Filters.eq("_id", id)).map(d -> new Contrato(id, d.getString("clienteId"),
                Montos.aMonto(d.get("linea", Document.class)), Montos.aMonto(d.get("utilizado", Document.class)),
                d.getString("tarjetaTitularId"), d.getLong("version")));
    }

    @Override
    public void guardar(Contrato c) {
        mongo.guardarVersionado(COLECCION, new Document("_id", c.id()).append("clienteId", c.clienteId())
                .append("linea", Montos.aDocumento(c.linea())).append("utilizado", Montos.aDocumento(c.utilizado()))
                .append("tarjetaTitularId", c.tarjetaTitularId()), c.version());
    }
}
