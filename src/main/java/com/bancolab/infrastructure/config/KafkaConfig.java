package com.bancolab.infrastructure.config;

import com.bancolab.application.ServicioFraude;
import com.bancolab.infrastructure.kms.CriptoException;
import com.bancolab.infrastructure.mensajeria.CodificadorEventos;
import com.bancolab.infrastructure.mensajeria.FraudeListener;
import com.bancolab.infrastructure.mensajeria.RelevoOutbox;
import com.bancolab.infrastructure.mongo.OutboxMongo;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableScheduling
public class KafkaConfig {
    private static final String DLT = ".dlt";

    @Bean
    KafkaAdmin.NewTopics topicos(BancoProperties p) {
        String nombre = p.kafka().topico();
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name(nombre).partitions(p.kafka().particiones()).replicas(1).build(),
                TopicBuilder.name(nombre + DLT).partitions(p.kafka().particiones()).replicas(1).build());
    }

    /** Tres reintentos y, si sigue fallando, a la dead letter: un mensaje malo no frena la partición. */
    @Bean
    DefaultErrorHandler manejadorErrores(KafkaTemplate<String, String> kafka) {
        DefaultErrorHandler manejador = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka,
                (mensaje, error) -> new TopicPartition(mensaje.topic() + DLT, mensaje.partition())), new FixedBackOff(1000L, 3L));
        manejador.addNotRetryableExceptions(CriptoException.class);
        return manejador;
    }

    @Bean
    RelevoOutbox relevoOutbox(OutboxMongo outbox, KafkaTemplate<String, String> kafka) {
        return new RelevoOutbox(outbox, kafka);
    }

    @Bean
    FraudeListener fraudeListener(CodificadorEventos codificador, ServicioFraude fraude) {
        return new FraudeListener(codificador, fraude);
    }
}
