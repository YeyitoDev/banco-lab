package com.bancolab.infrastructure.kms;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.util.Arrays;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

/**
 * JWE compacto (RFC 7516/7518) sobre las primitivas del JDK. El formato lo implementamos aquí;
 * los algoritmos son estándar. Nunca se inventa un cifrado propio.
 */
public final class Jwe {
    private static final SecureRandom AZAR = new SecureRandom();
    private static final Set<String> CABECERAS = Set.of("alg", "enc", "kid", "epk", "cty", "typ", "ctx", "apu", "apv");

    private Jwe() {}

    /** @param contexto opcional; viaja autenticado en la cabecera "ctx". */
    public static String cifrar(byte[] claro, Algoritmo algoritmo, String kid, Key clave, String contexto) {
        try {
            byte[] cek = aleatorio(algoritmo.enc().equals(Algoritmo.GCM) ? 32 : 64);
            ObjectNode cabecera = Json.MAPPER.createObjectNode()
                    .put("alg", algoritmo.alg()).put("enc", algoritmo.enc()).put("kid", kid);
            if (contexto != null) {
                cabecera.put("ctx", contexto);
            }
            byte[] cekCifrada = switch (algoritmo.alg()) {
                case Algoritmo.RSA -> {
                    Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPPadding");
                    rsa.init(Cipher.ENCRYPT_MODE, clave, oaep());
                    yield rsa.doFinal(cek);
                }
                case Algoritmo.ECDH -> {
                    KeyPairGenerator generador = KeyPairGenerator.getInstance("EC");
                    generador.initialize(Jwk.P256);
                    KeyPair efimera = generador.generateKeyPair();
                    cabecera.set("epk", Jwk.dePublica(efimera.getPublic()));
                    yield envolver(derivar(efimera.getPrivate(), (PublicKey) clave, new byte[0], new byte[0]), cek);
                }
                default -> envolver(clave, cek);
            };
            String cabecera64 = Json.b64(Json.escribir(cabecera));
            byte[] aad = Json.ascii(cabecera64);
            byte[] iv = aleatorio(algoritmo.enc().equals(Algoritmo.GCM) ? 12 : 16);
            byte[] cifrado;
            byte[] tag;
            if (algoritmo.enc().equals(Algoritmo.GCM)) {
                byte[] todo = gcm(Cipher.ENCRYPT_MODE, cek, iv, aad, claro);
                cifrado = Arrays.copyOf(todo, todo.length - 16);
                tag = Arrays.copyOfRange(todo, todo.length - 16, todo.length);
            } else {
                cifrado = cbc(Cipher.ENCRYPT_MODE, cek, iv, claro);
                tag = tagCbc(cek, aad, iv, cifrado);
            }
            return String.join(".", cabecera64, Json.b64(cekCifrada), Json.b64(iv), Json.b64(cifrado), Json.b64(tag));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo cifrar", e);
        }
    }

    /** Lee la cabecera sin autenticar: solo sirve para ubicar la clave por kid. */
    public static String kid(String jwe) {
        return Json.texto(Json.objeto(Json.deB64(partes(jwe)[0])), "kid");
    }

    /**
     * El algoritmo lo impone la clave, no el mensaje: si la cabecera declara otro, se rechaza
     * (evita algorithm confusion).
     */
    public static byte[] descifrar(String jwe, Algoritmo esperado, Key clave, String contexto) {
        try {
            String[] partes = partes(jwe);
            ObjectNode cabecera = Json.objeto(Json.deB64(partes[0]));
            cabecera.fieldNames().forEachRemaining(campo -> {
                if (!CABECERAS.contains(campo)) {
                    throw new CriptoException(); // incluye "zip" y "crit"
                }
            });
            if (!esperado.alg().equals(Json.texto(cabecera, "alg")) || !esperado.enc().equals(Json.texto(cabecera, "enc"))
                    || (contexto != null && !contexto.equals(Json.texto(cabecera, "ctx")))) {
                throw new CriptoException();
            }
            byte[] cekCifrada = Json.deB64(partes[1]);
            byte[] cek = switch (esperado.alg()) {
                case Algoritmo.RSA -> {
                    Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPPadding");
                    rsa.init(Cipher.DECRYPT_MODE, clave, oaep());
                    yield rsa.doFinal(cekCifrada);
                }
                case Algoritmo.ECDH -> desenvolver(derivar((PrivateKey) clave, Jwk.aPublica(cabecera.path("epk")),
                        Json.deB64(Json.texto(cabecera, "apu")), Json.deB64(Json.texto(cabecera, "apv"))), cekCifrada);
                default -> desenvolver(clave, cekCifrada);
            };
            boolean gcm = esperado.enc().equals(Algoritmo.GCM);
            byte[] aad = Json.ascii(partes[0]);
            byte[] iv = Json.deB64(partes[2]);
            byte[] cifrado = Json.deB64(partes[3]);
            byte[] tag = Json.deB64(partes[4]);
            if (cek.length != (gcm ? 32 : 64) || iv.length != (gcm ? 12 : 16) || tag.length != (gcm ? 16 : 32)) {
                throw new CriptoException();
            }
            if (gcm) {
                byte[] todo = Arrays.copyOf(cifrado, cifrado.length + 16);
                System.arraycopy(tag, 0, todo, cifrado.length, 16);
                return gcm(Cipher.DECRYPT_MODE, cek, iv, aad, todo);
            }
            if (!MessageDigest.isEqual(tag, tagCbc(cek, aad, iv, cifrado))) {
                throw new CriptoException();
            }
            return cbc(Cipher.DECRYPT_MODE, cek, iv, cifrado);
        } catch (GeneralSecurityException e) {
            throw new CriptoException(e);
        }
    }

    private static String[] partes(String jwe) {
        String[] partes = jwe == null ? new String[0] : jwe.split("\\.", -1);
        if (partes.length != 5) {
            throw new CriptoException();
        }
        return partes;
    }

    private static OAEPParameterSpec oaep() {
        return new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT);
    }

    /** ECDH + Concat KDF (RFC 7518, 4.6.2) para obtener la clave de envoltura de 256 bits. */
    private static SecretKey derivar(PrivateKey privada, PublicKey publica, byte[] apu, byte[] apv) throws GeneralSecurityException {
        KeyAgreement acuerdo = KeyAgreement.getInstance("ECDH");
        acuerdo.init(privada);
        acuerdo.doPhase(publica, true);
        byte[] secreto = acuerdo.generateSecret();
        byte[] alg = Json.ascii(Algoritmo.ECDH);
        ByteBuffer entrada = ByteBuffer.allocate(4 + secreto.length + 4 + alg.length + 4 + apu.length + 4 + apv.length + 4);
        entrada.putInt(1).put(secreto).putInt(alg.length).put(alg).putInt(apu.length).put(apu)
                .putInt(apv.length).put(apv).putInt(256);
        return new SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(entrada.array()), "AES");
    }

    private static byte[] envolver(Key kek, byte[] cek) throws GeneralSecurityException {
        Cipher aes = Cipher.getInstance("AESWrap");
        aes.init(Cipher.WRAP_MODE, kek);
        return aes.wrap(new SecretKeySpec(cek, "AES"));
    }

    private static byte[] desenvolver(Key kek, byte[] cekCifrada) throws GeneralSecurityException {
        Cipher aes = Cipher.getInstance("AESWrap");
        aes.init(Cipher.UNWRAP_MODE, kek);
        return aes.unwrap(cekCifrada, "AES", Cipher.SECRET_KEY).getEncoded();
    }

    static byte[] gcm(int modo, byte[] clave, byte[] iv, byte[] aad, byte[] datos) throws GeneralSecurityException {
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(modo, new SecretKeySpec(clave, "AES"), new GCMParameterSpec(128, iv));
        aes.updateAAD(aad);
        return aes.doFinal(datos);
    }

    private static byte[] cbc(int modo, byte[] cek, byte[] iv, byte[] datos) throws GeneralSecurityException {
        Cipher aes = Cipher.getInstance("AES/CBC/PKCS5Padding");
        aes.init(modo, new SecretKeySpec(cek, 32, 32, "AES"), new IvParameterSpec(iv));
        return aes.doFinal(datos);
    }

    private static byte[] tagCbc(byte[] cek, byte[] aad, byte[] iv, byte[] cifrado) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA512");
        mac.init(new SecretKeySpec(cek, 0, 32, "HmacSHA512"));
        mac.update(aad);
        mac.update(iv);
        mac.update(cifrado);
        mac.update(ByteBuffer.allocate(8).putLong(aad.length * 8L).array());
        return Arrays.copyOf(mac.doFinal(), 32);
    }

    static byte[] aleatorio(int largo) {
        byte[] bytes = new byte[largo];
        AZAR.nextBytes(bytes);
        return bytes;
    }
}
