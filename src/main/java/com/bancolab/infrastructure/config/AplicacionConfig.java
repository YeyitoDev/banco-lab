package com.bancolab.infrastructure.config;

import com.bancolab.application.ServicioClientes;
import com.bancolab.application.ServicioContratos;
import com.bancolab.application.ServicioFraude;
import com.bancolab.application.ServicioTarjetas;
import com.bancolab.application.ServicioTransacciones;
import com.bancolab.domain.fraude.PoliticaVelocidad;
import com.bancolab.infrastructure.entrada.Operaciones;
import com.bancolab.infrastructure.entrada.PasarelaJwe;
import com.bancolab.infrastructure.kms.Algoritmo;
import com.bancolab.infrastructure.kms.Kms;
import com.bancolab.infrastructure.mensajeria.CodificadorEventos;
import com.bancolab.infrastructure.mongo.AlmacenClavesMongo;
import com.bancolab.infrastructure.mongo.ClienteRepositoryMongo;
import com.bancolab.infrastructure.mongo.ContratoRepositoryMongo;
import com.bancolab.infrastructure.mongo.EsquemaMongo;
import com.bancolab.infrastructure.mongo.EventosProcesadosMongo;
import com.bancolab.infrastructure.mongo.OutboxMongo;
import com.bancolab.infrastructure.mongo.RegistroJtiMongo;
import com.bancolab.infrastructure.mongo.SesionMongo;
import com.bancolab.infrastructure.mongo.TarjetaRepositoryMongo;
import com.bancolab.infrastructure.mongo.TransaccionRepositoryMongo;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Base64;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Único lugar donde se conectan puertos y adaptadores. */
@Configuration
public class AplicacionConfig {
    @Bean
    Clock reloj() {
        return Clock.system(ZoneId.of("America/Lima"));
    }

    @Bean(destroyMethod = "close")
    MongoClient mongoClient(BancoProperties p) {
        return MongoClients.create(p.mongo().uri());
    }

    @Bean
    MongoDatabase mongoDatabase(MongoClient cliente, BancoProperties p) {
        return EsquemaMongo.preparar(cliente.getDatabase(p.mongo().base()));
    }

    @Bean
    SesionMongo sesionMongo(MongoClient cliente, MongoDatabase db) {
        return new SesionMongo(cliente, db);
    }

    @Bean
    Kms kms(MongoDatabase db, SesionMongo mongo, BancoProperties p, Clock reloj) {
        if (p.kms().claveMaestra() == null || p.kms().claveMaestra().isBlank()) {
            throw new IllegalStateException("Falta BANCO_KMS_CLAVE_MAESTRA (32 bytes en Base64)");
        }
        Kms kms = new Kms(new AlmacenClavesMongo(db, mongo), Base64.getDecoder().decode(p.kms().claveMaestra().strip()),
                p.kms().transporte().stream().map(Algoritmo::de).toList(), reloj);
        kms.inicializar();
        return kms;
    }

    @Bean
    CodificadorEventos codificadorEventos(Kms kms) {
        return new CodificadorEventos(kms);
    }

    @Bean
    OutboxMongo outbox(SesionMongo mongo, CodificadorEventos codificador, BancoProperties p, Clock reloj) {
        return new OutboxMongo(mongo, codificador, p.kafka().topico(), reloj);
    }

    @Bean
    ServicioClientes servicioClientes(SesionMongo mongo, Kms kms) {
        return new ServicioClientes(new ClienteRepositoryMongo(mongo, kms), mongo);
    }

    @Bean
    ServicioContratos servicioContratos(SesionMongo mongo, ServicioClientes clientes) {
        return new ServicioContratos(new ContratoRepositoryMongo(mongo), clientes);
    }

    @Bean
    ServicioTarjetas servicioTarjetas(SesionMongo mongo, ServicioClientes clientes, Kms kms, OutboxMongo outbox, Clock reloj) {
        return new ServicioTarjetas(new TarjetaRepositoryMongo(mongo), new ContratoRepositoryMongo(mongo), clientes, kms,
                outbox, mongo, reloj);
    }

    @Bean
    ServicioTransacciones servicioTransacciones(SesionMongo mongo, OutboxMongo outbox, Clock reloj) {
        return new ServicioTransacciones(new TransaccionRepositoryMongo(mongo), new TarjetaRepositoryMongo(mongo),
                new ContratoRepositoryMongo(mongo), outbox, mongo, reloj);
    }

    @Bean
    ServicioFraude servicioFraude(SesionMongo mongo, ServicioTarjetas tarjetas, BancoProperties p, Clock reloj) {
        return new ServicioFraude(new TransaccionRepositoryMongo(mongo), tarjetas, new EventosProcesadosMongo(mongo, reloj),
                mongo, new PoliticaVelocidad(p.fraude().maximoCompras(), p.fraude().ventana()));
    }

    @Bean
    PasarelaJwe pasarela(Kms kms, SesionMongo mongo, ServicioClientes clientes, ServicioContratos contratos,
                         ServicioTarjetas tarjetas, ServicioTransacciones transacciones, BancoProperties p, Clock reloj) {
        return new PasarelaJwe(kms, Canales.leer(Path.of(p.canalesDir())), new RegistroJtiMongo(mongo),
                new Operaciones(clientes, contratos, tarjetas, transacciones, kms), reloj);
    }
}
