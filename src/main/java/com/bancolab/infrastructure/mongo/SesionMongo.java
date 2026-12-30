package com.bancolab.infrastructure.mongo;

import com.bancolab.application.puerto.ConflictoException;
import com.bancolab.application.puerto.UnidadDeTrabajo;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.ReadConcern;
import com.mongodb.ReadPreference;
import com.mongodb.TransactionOptions;
import com.mongodb.WriteConcern;
import com.mongodb.client.ClientSession;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Filters;
import java.util.Optional;
import java.util.function.Supplier;
import org.bson.Document;
import org.bson.conversions.Bson;

/** Transacción multi-documento de MongoDB; requiere replica set. Los repositorios toman la sesión de aquí. */
public class SesionMongo implements UnidadDeTrabajo {
    private static final TransactionOptions OPCIONES = TransactionOptions.builder()
            .readPreference(ReadPreference.primary()).readConcern(ReadConcern.SNAPSHOT).writeConcern(WriteConcern.MAJORITY).build();

    private final MongoClient cliente;
    private final MongoDatabase db;
    private final ThreadLocal<ClientSession> actual = new ThreadLocal<>();

    public SesionMongo(MongoClient cliente, MongoDatabase db) {
        this.cliente = cliente;
        this.db = db;
    }

    @Override
    public <T> T ejecutar(Supplier<T> trabajo) {
        if (actual.get() != null) {
            return trabajo.get(); // ya hay una transacción abierta: se suma a ella
        }
        try {
            return intentar(trabajo);
        } catch (MongoWriteException e) {
            if (!esDuplicado(e)) {
                throw e;
            }
        }
        // Otro hilo insertó lo mismo: al reintentar, el caso de uso ya lo encuentra.
        try {
            return intentar(trabajo);
        } catch (MongoWriteException e) {
            throw esDuplicado(e) ? new ConflictoException("El registro ya existe") : e;
        }
    }

    /** withTransaction reintenta por sí solo los conflictos de escritura transitorios. */
    private <T> T intentar(Supplier<T> trabajo) {
        try (ClientSession sesion = cliente.startSession()) {
            actual.set(sesion);
            return sesion.withTransaction(trabajo::get, OPCIONES);
        } finally {
            actual.remove();
        }
    }

    static boolean esDuplicado(MongoWriteException e) {
        return e.getError().getCategory() == ErrorCategory.DUPLICATE_KEY;
    }

    Optional<Document> primero(String coleccion, Bson filtro) {
        return Optional.ofNullable(buscar(coleccion, filtro).first());
    }

    FindIterable<Document> buscar(String coleccion, Bson filtro) {
        ClientSession sesion = actual.get();
        return sesion == null ? db.getCollection(coleccion).find(filtro) : db.getCollection(coleccion).find(sesion, filtro);
    }

    long contar(String coleccion, Bson filtro) {
        ClientSession sesion = actual.get();
        return sesion == null ? db.getCollection(coleccion).countDocuments(filtro)
                : db.getCollection(coleccion).countDocuments(sesion, filtro);
    }

    void insertar(String coleccion, Document documento) {
        ClientSession sesion = actual.get();
        if (sesion == null) {
            db.getCollection(coleccion).insertOne(documento);
        } else {
            db.getCollection(coleccion).insertOne(sesion, documento);
        }
    }

    long actualizar(String coleccion, Bson filtro, Bson cambio) {
        ClientSession sesion = actual.get();
        return (sesion == null ? db.getCollection(coleccion).updateOne(filtro, cambio)
                : db.getCollection(coleccion).updateOne(sesion, filtro, cambio)).getMatchedCount();
    }

    /** Inserta si version es 0; si no, reemplaza solo cuando nadie la cambió antes (optimistic locking). */
    void guardarVersionado(String coleccion, Document documento, long version) {
        documento.append("version", version + 1);
        if (version == 0) {
            insertar(coleccion, documento);
            return;
        }
        Bson filtro = Filters.and(Filters.eq("_id", documento.get("_id")), Filters.eq("version", version));
        ClientSession sesion = actual.get();
        long encontrados = (sesion == null ? db.getCollection(coleccion).replaceOne(filtro, documento)
                : db.getCollection(coleccion).replaceOne(sesion, filtro, documento)).getMatchedCount();
        if (encontrados == 0) {
            throw new ConflictoException("El registro cambió mientras se procesaba");
        }
    }
}
