package com.bancolab.infrastructure.mongo;

import com.bancolab.application.puerto.ConflictoException;
import com.bancolab.infrastructure.kms.AlmacenClaves;
import com.bancolab.infrastructure.kms.ClaveKms;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.bson.Document;
import org.bson.types.Binary;

public class AlmacenClavesMongo implements AlmacenClaves {
    private static final String COLECCION = "kms_claves";

    private final MongoDatabase db;
    private final SesionMongo mongo;

    public AlmacenClavesMongo(MongoDatabase db, SesionMongo mongo) {
        this.db = db;
        this.mongo = mongo;
    }

    /** Lee fuera de cualquier transacción en curso: su snapshot podría no ver una rotación reciente. */
    @Override
    public List<ClaveKms> todas() {
        List<ClaveKms> claves = new ArrayList<>();
        db.getCollection(COLECCION).find().forEach(d -> claves.add(new ClaveKms(d.getString("_id"),
                ClaveKms.Uso.valueOf(d.getString("uso")), ClaveKms.Estado.valueOf(d.getString("estado")),
                d.getString("algoritmo"), d.getString("publicaJwk"), d.get("material", Binary.class).getData(),
                d.getDate("creadaEn").toInstant())));
        return claves;
    }

    @Override
    public void activar(ClaveKms nueva, ClaveKms anterior) {
        mongo.ejecutar(() -> {
            if (anterior != null && mongo.actualizar(COLECCION,
                    Filters.and(Filters.eq("_id", anterior.kid()), Filters.eq("estado", "ACTIVA")),
                    Updates.set("estado", "RETIRADA")) == 0) {
                throw new ConflictoException("Otra instancia ya rotó la clave");
            }
            mongo.insertar(COLECCION, new Document("_id", nueva.kid()).append("uso", nueva.uso().name())
                    .append("estado", "ACTIVA").append("algoritmo", nueva.algoritmo()).append("publicaJwk", nueva.publicaJwk())
                    .append("material", new Binary(nueva.materialEnvuelto())).append("creadaEn", Date.from(nueva.creadaEn())));
            return null;
        });
    }
}
