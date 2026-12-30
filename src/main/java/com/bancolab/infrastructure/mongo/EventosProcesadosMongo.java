package com.bancolab.infrastructure.mongo;

import com.bancolab.application.puerto.EventosProcesados;
import com.mongodb.client.model.Filters;
import java.time.Clock;
import java.util.Date;
import org.bson.Document;

/** Se llama dentro de la transacción del consumidor: marcar y bloquear ocurren juntos o no ocurren. */
public class EventosProcesadosMongo implements EventosProcesados {
    private final SesionMongo mongo;
    private final Clock reloj;

    public EventosProcesadosMongo(SesionMongo mongo, Clock reloj) {
        this.mongo = mongo;
        this.reloj = reloj;
    }

    @Override
    public boolean registrar(String eventoId) {
        if (mongo.primero("eventos_procesados", Filters.eq("_id", eventoId)).isPresent()) {
            return false;
        }
        mongo.insertar("eventos_procesados", new Document("_id", eventoId).append("fecha", Date.from(reloj.instant())));
        return true;
    }
}
