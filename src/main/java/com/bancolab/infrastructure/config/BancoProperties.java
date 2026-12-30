package com.bancolab.infrastructure.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("banco")
public record BancoProperties(String canalesDir, Mongo mongo, Kms kms, Fraude fraude, Kafka kafka) {
    public record Mongo(String uri, String base) {}

    /** transporte: lista "alg/enc" por la que avanza cada rotación. */
    public record Kms(String claveMaestra, List<String> transporte) {
        @Override
        public String toString() {
            return "Kms[***]";
        }
    }

    public record Fraude(int maximoCompras, Duration ventana) {}

    public record Kafka(String topico, int particiones) {}
}
