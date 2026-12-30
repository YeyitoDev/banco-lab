package com.bancolab.infrastructure.kms;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

public final class Json {
    public static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .serializationInclusion(JsonInclude.Include.NON_NULL)
            .build();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private Json() {}

    public static byte[] escribir(Object valor) {
        try {
            return MAPPER.writeValueAsBytes(valor);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public static ObjectNode objeto(byte[] json) {
        try {
            if (MAPPER.readTree(json) instanceof ObjectNode nodo) {
                return nodo;
            }
        } catch (IOException e) {
            throw new CriptoException(e);
        }
        throw new CriptoException();
    }

    /** Devuelve "" si el campo falta o no es texto. */
    static String texto(JsonNode nodo, String campo) {
        return nodo.path(campo).isTextual() ? nodo.path(campo).textValue() : "";
    }

    static String b64(byte[] datos) {
        return B64.encodeToString(datos);
    }

    static byte[] deB64(String texto) {
        try {
            return Base64.getUrlDecoder().decode(texto);
        } catch (IllegalArgumentException e) {
            throw new CriptoException(e);
        }
    }

    static byte[] ascii(String texto) {
        return texto.getBytes(StandardCharsets.US_ASCII);
    }
}
