package com.bancolab.infrastructure.mensajeria;

import com.bancolab.application.ServicioFraude;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;

/** Adaptador de entrada: consume eventos. El offset se confirma recién cuando termina sin error. */
public class FraudeListener {
    private final CodificadorEventos codificador;
    private final ServicioFraude fraude;

    public FraudeListener(CodificadorEventos codificador, ServicioFraude fraude) {
        this.codificador = codificador;
        this.fraude = fraude;
    }

    @KafkaListener(topics = "${banco.kafka.topico}", groupId = "fraude")
    public void recibir(ConsumerRecord<String, String> mensaje) {
        fraude.procesar(codificador.descifrar(mensaje.value(), mensaje.topic()));
    }
}
