package com.bancolab.infrastructure.mensajeria;

import com.bancolab.infrastructure.mongo.OutboxMongo;
import java.util.concurrent.TimeUnit;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** Outbox → Kafka. Si cae entre enviar y marcar, el evento sale dos veces: por eso el consumidor es idempotente. */
public class RelevoOutbox {
    private final OutboxMongo outbox;
    private final KafkaTemplate<String, String> kafka;

    public RelevoOutbox(OutboxMongo outbox, KafkaTemplate<String, String> kafka) {
        this.outbox = outbox;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelayString = "${banco.outbox.pausa-ms:500}")
    public void relevar() throws Exception {
        for (OutboxMongo.Pendiente p : outbox.pendientes(100)) {
            kafka.send(p.topico(), p.clave(), p.jwe()).get(15, TimeUnit.SECONDS); // si falla, corta aquí y conserva el orden
            outbox.marcarPublicado(p.id());
        }
    }
}
