package com.bancolab;

import com.bancolab.infrastructure.kms.*;
import org.junit.jupiter.api.Test;

import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class JweTest {
    private static final byte[] TEXTO = "línea S/ 1,000.00".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    private static KeyPair par(String tipo) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance(tipo);
        if (tipo.equals("RSA")) {
            g.initialize(2048);
        } else {
            g.initialize(new ECGenParameterSpec("secp256r1"));
        }
        return g.generateKeyPair();
    }

    @Test
    void idaYVueltaConCadaAlgoritmo() throws Exception {
        for (String nombre : new String[]{"RSA-OAEP-256/A256GCM", "RSA-OAEP-256/A256CBC-HS512",
                "ECDH-ES+A256KW/A256GCM", "ECDH-ES+A256KW/A256CBC-HS512"}) {
            KeyPair par = par(nombre.startsWith("RSA") ? "RSA" : "EC");
            Algoritmo a = Algoritmo.de(nombre);
            assertArrayEquals(TEXTO, Jwe.descifrar(Jwe.cifrar(TEXTO, a, "k", par.getPublic(), null), a, par.getPrivate(), null), nombre);
        }
    }

    @Test
    void cualquierParteAlteradaSeRechaza() {
        for (String enc : new String[]{Algoritmo.GCM, Algoritmo.CBC_HMAC}) {
            Algoritmo a = new Algoritmo(Algoritmo.AES_KW, enc);
            SecretKeySpec clave = new SecretKeySpec(new byte[32], "AES");
            String[] partes = Jwe.cifrar(TEXTO, a, "k", clave, "c").split("\\.");
            for (int i = 0; i < 5; i++) {
                String[] copia = partes.clone();
                byte[] crudo = Base64.getUrlDecoder().decode(copia[i]);
                crudo[crudo.length / 2] ^= 1;
                copia[i] = Base64.getUrlEncoder().withoutPadding().encodeToString(crudo);
                String alterado = String.join(".", copia);
                assertThrows(CriptoException.class, () -> Jwe.descifrar(alterado, a, clave, "c"), enc + " parte " + i);
            }
        }
    }

    @Test
    void elAlgoritmoLoDecideLaClaveYNoElMensaje() {
        SecretKeySpec clave = new SecretKeySpec(new byte[32], "AES");
        String jwe = Jwe.cifrar(TEXTO, new Algoritmo(Algoritmo.AES_KW, Algoritmo.CBC_HMAC), "k", clave, null);
        assertThrows(CriptoException.class, () -> Jwe.descifrar(jwe, new Algoritmo(Algoritmo.AES_KW, Algoritmo.GCM), clave, null));
    }

    @Test
    void elContextoAmarraElMensajeASuDueno() {
        Mundo m = new Mundo();
        String jwe = m.kms.cifrar("9999", "tarjeta:1");
        assertEquals("9999", m.kms.descifrar(jwe, "tarjeta:1"));
        assertThrows(CriptoException.class, () -> m.kms.descifrar(jwe, "tarjeta:2"));
    }

    @Test
    void puntoFueraDeLaCurvaSeRechaza() throws Exception {
        var jwk = Jwk.dePublica(par("EC").getPublic());
        jwk.put("y", Base64.getUrlEncoder().withoutPadding().encodeToString(new BigInteger(200, new SecureRandom()).toByteArray()));
        assertThrows(CriptoException.class, () -> Jwk.aPublica(jwk));
    }

    @Test
    void rotarCambiaElAlgoritmoYLoAntiguoSigueLegible() {
        Mundo m = new Mundo();
        String antes = m.kms.cifrar("dato", "x");
        ClaveKms datos = m.kms.rotar(ClaveKms.Uso.DATOS);
        assertEquals("dato", m.kms.descifrar(antes, "x"));
        assertEquals(datos.kid(), Jwe.kid(m.kms.cifrar("dato", "x")));
        assertEquals("ECDH-ES+A256KW/A256GCM", m.kms.rotar(ClaveKms.Uso.TRANSPORTE).algoritmo());
        assertEquals("ECDH-ES+A256KW/A256CBC-HS512", m.kms.rotar(ClaveKms.Uso.TRANSPORTE).algoritmo());
        assertEquals("RSA-OAEP-256/A256GCM", m.kms.rotar(ClaveKms.Uso.TRANSPORTE).algoritmo());
    }

    @Test
    void sinLaClaveMaestraNoSeAbreNada() {
        Mundo m = new Mundo();
        byte[] otra = new byte[32];
        otra[0] = 1;
        Kms intruso = new Kms(m.almacen, otra, java.util.List.of(Algoritmo.de("RSA-OAEP-256/A256GCM")), m.reloj);
        assertThrows(IllegalStateException.class, intruso::inicializar);
    }
}
