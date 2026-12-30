package com.bancolab.infrastructure.mongo;

import com.bancolab.infrastructure.entrada.RegistroJti;
import com.mongodb.MongoWriteException;
import java.time.Instant;
import java.util.Date;
import org.bson.Document;

public class RegistroJtiMongo implements RegistroJti {
    private final SesionMongo mongo;

    public RegistroJtiMongo(SesionMongo mongo) {
        this.mongo = mongo;
    }

    @Override
    public boolean registrar(String canal, String jti, Instant expira) {
        try {
            mongo.insertar("jtis", new Document("_id", canal + "|" + jti).append("expira", Date.from(expira)));
            return true;
        } catch (MongoWriteException e) {
            if (SesionMongo.esDuplicado(e)) {
                return false;
            }
            throw e;
        }
    }
}
