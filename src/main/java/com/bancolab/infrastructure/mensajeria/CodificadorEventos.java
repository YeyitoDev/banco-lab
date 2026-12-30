package com.bancolab.infrastructure.mensajeria;

import com.bancolab.domain.evento.Evento;
import com.bancolab.infrastructure.kms.ClaveKms;
import com.bancolab.infrastructure.kms.Json;
import com.bancolab.infrastructure.kms.Kms;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Los eventos viajan y esperan en el outbox siempre como JWE; el tópico queda amarrado al mensaje. */
public class CodificadorEventos {
    private final Kms kms;

    public CodificadorEventos(Kms kms) {
        this.kms = kms;
    }

    public String cifrar(Evento e, String topico) {
        byte[] json = Json.escribir(Map.of("id", e.id(), "tipo", e.tipo().name(), "ocurridoEn", e.ocurridoEn().toString(),
                "clave", e.clave(), "datos", e.datos()));
        return kms.cifrar(ClaveKms.Uso.EVENTOS, new String(json, StandardCharsets.UTF_8), "topico:" + topico);
    }

    public Evento descifrar(String jwe, String topico) {
        ObjectNode json = Json.objeto(kms.descifrar(ClaveKms.Uso.EVENTOS, jwe, "topico:" + topico).getBytes(StandardCharsets.UTF_8));
        Map<String, String> datos = new LinkedHashMap<>();
        json.path("datos").fields().forEachRemaining(campo -> datos.put(campo.getKey(), campo.getValue().asText()));
        return new Evento(json.path("id").asText(), Evento.Tipo.valueOf(json.path("tipo").asText()),
                Instant.parse(json.path("ocurridoEn").asText()), json.path("clave").asText(), datos);
    }
}
