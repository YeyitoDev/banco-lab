package com.bancolab.infrastructure.mongo;

import com.bancolab.application.puerto.PublicadorEventos;
import com.bancolab.domain.evento.Evento;
import com.bancolab.infrastructure.mensajeria.CodificadorEventos;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.bson.Document;

/** El evento se guarda, ya cifrado, en la misma transacción que el negocio. RelevoOutbox lo lleva a Kafka después. */
public class OutboxMongo implements PublicadorEventos {
    private static final String COLECCION = "outbox";

    public record Pendiente(String id, String topico, String clave, String jwe) {}

    private final SesionMongo mongo;
    private final CodificadorEventos codificador;
    private final String topico;
    private final Clock reloj;

    public OutboxMongo(SesionMongo mongo, CodificadorEventos codificador, String topico, Clock reloj) {
        this.mongo = mongo;
        this.codificador = codificador;
        this.topico = topico;
        this.reloj = reloj;
    }

    @Override
    public void publicar(Evento evento) {
        mongo.insertar(COLECCION, new Document("_id", evento.id()).append("topico", topico).append("clave", evento.clave())
                .append("jwe", codificador.cifrar(evento, topico)).append("creadoEn", Date.from(reloj.instant()))
                .append("publicadoEn", null));
    }

    public List<Pendiente> pendientes(int limite) {
        List<Pendiente> lista = new ArrayList<>();
        mongo.buscar(COLECCION, Filters.eq("publicadoEn", null)).sort(Sorts.ascending("creadoEn")).limit(limite)
                .forEach(d -> lista.add(new Pendiente(d.getString("_id"), d.getString("topico"), d.getString("clave"), d.getString("jwe"))));
        return lista;
    }

    public void marcarPublicado(String id) {
        mongo.actualizar(COLECCION, Filters.eq("_id", id), Updates.set("publicadoEn", Date.from(reloj.instant())));
    }
}
