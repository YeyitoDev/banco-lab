package com.bancolab.infrastructure.mongo;

import com.bancolab.application.puerto.CifradorDatos;
import com.bancolab.application.puerto.ClienteRepository;
import com.bancolab.domain.cliente.Cliente;
import com.bancolab.domain.cliente.DatosPersonales;
import com.bancolab.domain.cliente.Documento;
import com.mongodb.client.model.Filters;
import java.util.Optional;
import org.bson.Document;

/** Documento y datos personales se guardan juntos en un solo JWE; para buscar por documento se usa su huella. */
public class ClienteRepositoryMongo implements ClienteRepository {
    private static final String COLECCION = "clientes";

    private final SesionMongo mongo;
    private final CifradorDatos cifrador;

    public ClienteRepositoryMongo(SesionMongo mongo, CifradorDatos cifrador) {
        this.mongo = mongo;
        this.cifrador = cifrador;
    }

    @Override
    public Optional<Cliente> buscar(String id) {
        return mongo.primero(COLECCION, Filters.eq("_id", id)).map(d -> {
            Document p = Document.parse(cifrador.descifrar(d.getString("sobre"), contexto(id)));
            return new Cliente(id, new Documento(Documento.Tipo.valueOf(p.getString("tipo")), p.getString("numero")),
                    new DatosPersonales(p.getString("nombres"), p.getString("apellidos"), p.getString("email"),
                            p.getString("telefono"), p.getString("direccion")), d.getLong("version"));
        });
    }

    @Override
    public boolean existe(Documento documento) {
        return mongo.primero(COLECCION, Filters.eq("docHuella", huella(documento))).isPresent();
    }

    @Override
    public void guardar(Cliente c) {
        String personales = new Document("tipo", c.documento().tipo().name()).append("numero", c.documento().numero())
                .append("nombres", c.datos().nombres()).append("apellidos", c.datos().apellidos())
                .append("email", c.datos().email()).append("telefono", c.datos().telefono())
                .append("direccion", c.datos().direccion()).toJson();
        mongo.guardarVersionado(COLECCION, new Document("_id", c.id()).append("docHuella", huella(c.documento()))
                .append("sobre", cifrador.cifrar(personales, contexto(c.id()))), c.version());
    }

    private String huella(Documento documento) {
        return cifrador.huella("documento:" + documento.tipo() + ":" + documento.numero());
    }

    private static String contexto(String id) {
        return "cliente:" + id;
    }
}
