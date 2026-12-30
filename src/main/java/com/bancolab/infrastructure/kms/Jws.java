package com.bancolab.infrastructure.kms;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;

/** JWS compacto con ES256 (RFC 7515). El cifrado oculta; la firma prueba quién lo envió. */
public final class Jws {
    private static final String ES256 = "SHA256withECDSAinP1363Format";

    private Jws() {}

    public static String firmar(byte[] contenido, String kid, PrivateKey clave) {
        try {
            byte[] cabecera = Json.escribir(Json.MAPPER.createObjectNode().put("alg", "ES256").put("kid", kid));
            String firmado = Json.b64(cabecera) + "." + Json.b64(contenido);
            Signature firma = Signature.getInstance(ES256);
            firma.initSign(clave);
            firma.update(Json.ascii(firmado));
            return firmado + "." + Json.b64(firma.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo firmar", e);
        }
    }

    public static String kid(String jws) {
        return Json.texto(cabecera(jws), "kid");
    }

    public static byte[] verificar(String jws, PublicKey clave) {
        try {
            ObjectNode cabecera = cabecera(jws);
            if (!"ES256".equals(Json.texto(cabecera, "alg")) || cabecera.has("crit")) {
                throw new CriptoException();
            }
            String[] partes = jws.split("\\.", -1);
            Signature firma = Signature.getInstance(ES256);
            firma.initVerify(clave);
            firma.update(Json.ascii(partes[0] + "." + partes[1]));
            if (!firma.verify(Json.deB64(partes[2]))) {
                throw new CriptoException();
            }
            return Json.deB64(partes[1]);
        } catch (GeneralSecurityException e) {
            throw new CriptoException(e);
        }
    }

    private static ObjectNode cabecera(String jws) {
        String[] partes = jws.split("\\.", -1);
        if (partes.length != 3) {
            throw new CriptoException();
        }
        return Json.objeto(Json.deB64(partes[0]));
    }
}
