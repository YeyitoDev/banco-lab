package com.bancolab.infrastructure.mongo;

import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import java.util.concurrent.TimeUnit;

/** Índices: son los que garantizan unicidad e idempotencia cuando hay concurrencia. */
public final class EsquemaMongo {
    private EsquemaMongo() {}

    public static MongoDatabase preparar(MongoDatabase db) {
        IndexOptions unico = new IndexOptions().unique(true);
        db.getCollection("clientes").createIndex(Indexes.ascending("docHuella"), unico);
        db.getCollection("contratos").createIndex(Indexes.ascending("clienteId"));
        db.getCollection("tarjetas").createIndex(Indexes.ascending("panHuella"), unico);
        db.getCollection("transacciones").createIndex(Indexes.ascending("canal", "claveIdempotencia"), unico);
        db.getCollection("transacciones").createIndex(Indexes.compoundIndex(Indexes.ascending("tarjetaId"), Indexes.descending("fecha")));
        db.getCollection("outbox").createIndex(Indexes.ascending("publicadoEn", "creadoEn"));
        // Una sola clave activa por uso, aunque roten dos instancias a la vez.
        db.getCollection("kms_claves").createIndex(Indexes.ascending("uso"),
                new IndexOptions().unique(true).partialFilterExpression(Filters.eq("estado", "ACTIVA")));
        // TTL: MongoDB borra solo lo que ya no hace falta.
        db.getCollection("jtis").createIndex(Indexes.ascending("expira"), new IndexOptions().expireAfter(0L, TimeUnit.SECONDS));
        db.getCollection("eventos_procesados").createIndex(Indexes.ascending("fecha"), new IndexOptions().expireAfter(30L, TimeUnit.DAYS));
        db.getCollection("outbox").createIndex(Indexes.ascending("publicadoEn"), new IndexOptions().expireAfter(7L, TimeUnit.DAYS));
        return db;
    }
}
