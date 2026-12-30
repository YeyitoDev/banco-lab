package com.bancolab.infrastructure.entrada;

import com.bancolab.infrastructure.kms.Algoritmo;
import com.bancolab.infrastructure.kms.Json;
import com.bancolab.infrastructure.kms.Jwk;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.PublicKey;

/** Consumidor autorizado (app, web, cajero). Solo guardamos sus claves públicas. */
public record Canal(String id, boolean administrador, PublicKey firma, PublicKey cifrado, String kidCifrado, Algoritmo algoritmo) {

    /** Lee {id, administrador, firma: jwk, cifrado: jwk con kid, alg y enc}. */
    public static Canal leer(byte[] json) {
        ObjectNode nodo = Json.objeto(json);
        JsonNode cifrado = nodo.path("cifrado");
        Algoritmo algoritmo = new Algoritmo(cifrado.path("alg").asText(), cifrado.path("enc").asText());
        PublicKey firma = Jwk.aPublica(nodo.path("firma"));
        PublicKey clave = Jwk.aPublica(cifrado);
        String esperada = algoritmo.alg().equals(Algoritmo.RSA) ? "RSA" : "EC";
        if (algoritmo.alg().equals(Algoritmo.AES_KW) || !clave.getAlgorithm().equals(esperada) || !firma.getAlgorithm().equals("EC")
                || nodo.path("id").asText().isBlank()) {
            throw new IllegalArgumentException("Canal mal configurado");
        }
        return new Canal(nodo.path("id").asText(), nodo.path("administrador").asBoolean(false), firma, clave,
                cifrado.path("kid").asText(), algoritmo);
    }
}
