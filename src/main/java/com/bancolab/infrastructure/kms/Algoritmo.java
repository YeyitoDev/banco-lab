package com.bancolab.infrastructure.kms;

import java.util.Set;

/** Par JWE: cómo se protege la clave de contenido (alg) y cómo se cifra el contenido (enc). */
public record Algoritmo(String alg, String enc) {
    public static final String RSA = "RSA-OAEP-256";
    public static final String ECDH = "ECDH-ES+A256KW";
    public static final String AES_KW = "A256KW";
    public static final String GCM = "A256GCM";
    public static final String CBC_HMAC = "A256CBC-HS512";

    public Algoritmo {
        if (!Set.of(RSA, ECDH, AES_KW).contains(alg) || !Set.of(GCM, CBC_HMAC).contains(enc)) {
            throw new IllegalArgumentException("Algoritmo no permitido: " + alg + "/" + enc);
        }
    }

    /** Formato de configuración: "alg/enc". */
    public static Algoritmo de(String texto) {
        String[] partes = texto.strip().split("/");
        if (partes.length != 2) {
            throw new IllegalArgumentException("Se espera alg/enc: " + texto);
        }
        return new Algoritmo(partes[0], partes[1]);
    }

    @Override
    public String toString() {
        return alg + "/" + enc;
    }
}
