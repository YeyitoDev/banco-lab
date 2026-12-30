package com.bancolab.infrastructure.kms;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;

/** Conversión entre claves públicas de Java y JWK (RFC 7517). Curva única: P-256. */
public final class Jwk {
    static final ECParameterSpec P256 = p256();

    private Jwk() {}

    public static ObjectNode dePublica(PublicKey clave) {
        ObjectNode jwk = Json.MAPPER.createObjectNode();
        if (clave instanceof RSAPublicKey rsa) {
            return jwk.put("kty", "RSA").put("n", Json.b64(fijo(rsa.getModulus(), (rsa.getModulus().bitLength() + 7) / 8)))
                    .put("e", Json.b64(rsa.getPublicExponent().toByteArray()));
        }
        if (clave instanceof ECPublicKey ec) {
            return jwk.put("kty", "EC").put("crv", "P-256").put("x", Json.b64(fijo(ec.getW().getAffineX(), 32)))
                    .put("y", Json.b64(fijo(ec.getW().getAffineY(), 32)));
        }
        throw new IllegalArgumentException("Tipo de clave no soportado");
    }

    public static PublicKey aPublica(JsonNode jwk) {
        try {
            if ("RSA".equals(Json.texto(jwk, "kty"))) {
                BigInteger n = entero(jwk, "n");
                if (n.bitLength() < 2048) {
                    throw new CriptoException();
                }
                return KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n, entero(jwk, "e")));
            }
            if ("EC".equals(Json.texto(jwk, "kty")) && "P-256".equals(Json.texto(jwk, "crv"))) {
                ECPoint punto = new ECPoint(entero(jwk, "x"), entero(jwk, "y"));
                exigirEnCurva(punto);
                return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(punto, P256));
            }
        } catch (GeneralSecurityException e) {
            throw new CriptoException(e);
        }
        throw new CriptoException();
    }

    /** Sin esta validación, un punto fuera de la curva permitiría extraer la clave privada (invalid curve attack). */
    private static void exigirEnCurva(ECPoint punto) {
        BigInteger p = ((ECFieldFp) P256.getCurve().getField()).getP();
        BigInteger x = punto.getAffineX();
        BigInteger y = punto.getAffineY();
        BigInteger derecha = x.pow(3).add(P256.getCurve().getA().multiply(x)).add(P256.getCurve().getB()).mod(p);
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0 || !y.multiply(y).mod(p).equals(derecha)) {
            throw new CriptoException();
        }
    }

    private static BigInteger entero(JsonNode jwk, String campo) {
        return new BigInteger(1, Json.deB64(Json.texto(jwk, campo)));
    }

    private static byte[] fijo(BigInteger n, int largo) {
        byte[] crudo = n.toByteArray();
        byte[] salida = new byte[largo];
        int copia = Math.min(crudo.length, largo);
        System.arraycopy(crudo, crudo.length - copia, salida, largo - copia, copia);
        return salida;
    }

    private static ECParameterSpec p256() {
        try {
            AlgorithmParameters parametros = AlgorithmParameters.getInstance("EC");
            parametros.init(new ECGenParameterSpec("secp256r1"));
            return parametros.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }
}
