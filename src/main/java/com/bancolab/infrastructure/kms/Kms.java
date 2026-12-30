package com.bancolab.infrastructure.kms;

import com.bancolab.application.puerto.CifradorDatos;
import com.bancolab.application.puerto.ConflictoException;
import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.infrastructure.kms.ClaveKms.Estado;
import com.bancolab.infrastructure.kms.ClaveKms.Uso;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * KMS local de aprendizaje. Imita lo esencial de uno real: claves versionadas por kid, envelope encryption,
 * rotación con cambio de algoritmo y claves privadas que no salen de esta clase.
 */
public class Kms implements CifradorDatos {
    private static final Duration VIGENCIA_CACHE = Duration.ofSeconds(30);
    private static final Algoritmo INTERNO = new Algoritmo(Algoritmo.AES_KW, Algoritmo.GCM);

    private record Cargada(ClaveKms datos, Key secreta) {}

    private record Foto(Map<String, Cargada> porKid, Instant leidaEn) {}

    private final AlmacenClaves almacen;
    private final byte[] maestra;
    private final List<Algoritmo> politicaTransporte;
    private final Clock reloj;
    private volatile Foto foto = new Foto(Map.of(), Instant.EPOCH);

    /** @param politicaTransporte algoritmos entre los que avanza cada rotación de TRANSPORTE. */
    public Kms(AlmacenClaves almacen, byte[] maestra, List<Algoritmo> politicaTransporte, Clock reloj) {
        if (maestra.length != 32) {
            throw new IllegalArgumentException("La clave maestra debe tener 32 bytes");
        }
        if (politicaTransporte.isEmpty() || politicaTransporte.stream().anyMatch(a -> a.alg().equals(Algoritmo.AES_KW))) {
            throw new IllegalArgumentException("La política de transporte requiere algoritmos asimétricos");
        }
        this.almacen = almacen;
        this.maestra = maestra.clone();
        this.politicaTransporte = List.copyOf(politicaTransporte);
        this.reloj = reloj;
    }

    /** Crea las claves que falten. Seguro si arrancan varias instancias a la vez. */
    public void inicializar() {
        recargar();
        for (Uso uso : Uso.values()) {
            if (buscarActiva(uso) == null) {
                try {
                    almacen.activar(generar(uso, politicaTransporte.getFirst()), null);
                } catch (ConflictoException e) {
                    // otra instancia la creó primero
                }
            }
        }
        recargar();
    }

    /** @return kid y algoritmo de la nueva clave activa. */
    public synchronized ClaveKms rotar(Uso uso) {
        if (uso == Uso.HUELLA) {
            throw new ReglaDeNegocioException("CLAVE_NO_ROTABLE", "La clave de huellas no rota");
        }
        recargar();
        ClaveKms anterior = activa(uso).datos();
        int siguiente = uso == Uso.TRANSPORTE
                ? (politicaTransporte.indexOf(Algoritmo.de(anterior.algoritmo())) + 1) % politicaTransporte.size() : 0;
        ClaveKms nueva = generar(uso, politicaTransporte.get(siguiente));
        almacen.activar(nueva, anterior);
        recargar();
        return nueva;
    }

    public byte[] abrirTransporte(String jwe) {
        Cargada clave = porKid(Jwe.kid(jwe), Uso.TRANSPORTE);
        return Jwe.descifrar(jwe, Algoritmo.de(clave.datos().algoritmo()), clave.secreta(), null);
    }

    public String firmar(byte[] contenido) {
        Cargada clave = activa(Uso.FIRMA);
        return Jws.firmar(contenido, clave.datos().kid(), (PrivateKey) clave.secreta());
    }

    public String cifrar(Uso uso, String claro, String contexto) {
        Cargada clave = activa(exigirInterno(uso));
        return Jwe.cifrar(claro.getBytes(StandardCharsets.UTF_8), INTERNO, clave.datos().kid(), clave.secreta(), contexto);
    }

    public String descifrar(Uso uso, String jwe, String contexto) {
        Cargada clave = porKid(Jwe.kid(jwe), exigirInterno(uso));
        return new String(Jwe.descifrar(jwe, INTERNO, clave.secreta(), contexto), StandardCharsets.UTF_8);
    }

    @Override
    public String cifrar(String claro, String contexto) {
        return cifrar(Uso.DATOS, claro, contexto);
    }

    @Override
    public String descifrar(String cifrado, String contexto) {
        return descifrar(Uso.DATOS, cifrado, contexto);
    }

    @Override
    public String huella(String claro) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(activa(Uso.HUELLA).secreta());
            return Json.b64(mac.doFinal(claro.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Claves públicas: la de transporte vigente y todas las de firma, para validar respuestas anteriores. */
    public Map<String, Object> jwks() {
        List<ObjectNode> claves = new ArrayList<>();
        for (Cargada clave : vigente().porKid().values()) {
            ClaveKms datos = clave.datos();
            boolean transporte = datos.uso() == Uso.TRANSPORTE && datos.estado() == Estado.ACTIVA;
            if (!transporte && datos.uso() != Uso.FIRMA) {
                continue;
            }
            ObjectNode jwk = Json.objeto(datos.publicaJwk().getBytes(StandardCharsets.UTF_8)).put("kid", datos.kid());
            if (transporte) {
                Algoritmo algoritmo = Algoritmo.de(datos.algoritmo());
                jwk.put("use", "enc").put("alg", algoritmo.alg()).put("enc", algoritmo.enc());
            } else {
                jwk.put("use", "sig").put("alg", "ES256");
            }
            claves.add(jwk);
        }
        return Map.of("keys", claves);
    }

    private static Uso exigirInterno(Uso uso) {
        if (uso != Uso.DATOS && uso != Uso.EVENTOS) {
            throw new IllegalArgumentException("Uso no simétrico: " + uso);
        }
        return uso;
    }

    private ClaveKms generar(Uso uso, Algoritmo transporte) {
        try {
            String kid = uso.name().toLowerCase(Locale.ROOT) + "-" + UUID.randomUUID();
            String algoritmo = switch (uso) {
                case TRANSPORTE -> transporte.toString();
                case FIRMA -> "ES256";
                case HUELLA -> "HS256";
                default -> INTERNO.toString();
            };
            byte[] material;
            String publica = null;
            if (uso == Uso.TRANSPORTE || uso == Uso.FIRMA) {
                boolean rsa = uso == Uso.TRANSPORTE && transporte.alg().equals(Algoritmo.RSA);
                KeyPairGenerator generador = KeyPairGenerator.getInstance(rsa ? "RSA" : "EC");
                if (rsa) {
                    generador.initialize(3072);
                } else {
                    generador.initialize(Jwk.P256);
                }
                KeyPair par = generador.generateKeyPair();
                material = par.getPrivate().getEncoded();
                publica = Jwk.dePublica(par.getPublic()).toString();
            } else {
                material = Jwe.aleatorio(32);
            }
            byte[] iv = Jwe.aleatorio(12);
            byte[] cifrado = Jwe.gcm(Cipher.ENCRYPT_MODE, maestra, iv, aad(kid, uso, algoritmo), material);
            Arrays.fill(material, (byte) 0);
            byte[] envuelto = ByteBuffer.allocate(12 + cifrado.length).put(iv).put(cifrado).array();
            return new ClaveKms(kid, uso, Estado.ACTIVA, algoritmo, publica, envuelto, reloj.instant());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se pudo generar la clave", e);
        }
    }

    private Cargada cargar(ClaveKms clave) {
        try {
            byte[] envuelto = clave.materialEnvuelto();
            byte[] material = Jwe.gcm(Cipher.DECRYPT_MODE, maestra, Arrays.copyOf(envuelto, 12),
                    aad(clave.kid(), clave.uso(), clave.algoritmo()), Arrays.copyOfRange(envuelto, 12, envuelto.length));
            Key secreta = switch (clave.uso()) {
                case TRANSPORTE -> KeyFactory.getInstance(clave.algoritmo().startsWith(Algoritmo.RSA) ? "RSA" : "EC")
                        .generatePrivate(new PKCS8EncodedKeySpec(material));
                case FIRMA -> KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(material));
                case HUELLA -> new SecretKeySpec(material, "HmacSHA256");
                default -> new SecretKeySpec(material, "AES");
            };
            return new Cargada(clave, secreta);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("La clave maestra no corresponde a las claves guardadas", e);
        }
    }

    /** Amarra el material a su identidad: no se puede intercambiar entre registros. */
    private static byte[] aad(String kid, Uso uso, String algoritmo) {
        return (kid + "|" + uso + "|" + algoritmo).getBytes(StandardCharsets.UTF_8);
    }

    private Cargada activa(Uso uso) {
        Cargada clave = buscarActiva(uso);
        if (clave == null) {
            throw new IllegalStateException("Sin clave activa para " + uso);
        }
        return clave;
    }

    private Cargada buscarActiva(Uso uso) {
        return vigente().porKid().values().stream()
                .filter(c -> c.datos().uso() == uso && c.datos().estado() == Estado.ACTIVA).findFirst().orElse(null);
    }

    private Cargada porKid(String kid, Uso uso) {
        Cargada clave = vigente().porKid().get(kid);
        if (clave == null && foto.leidaEn().isBefore(reloj.instant().minusSeconds(1))) {
            recargar(); // pudo rotar en otra instancia; como máximo una relectura por segundo
            clave = foto.porKid().get(kid);
        }
        if (clave == null || clave.datos().uso() != uso) {
            throw new CriptoException();
        }
        return clave;
    }

    private Foto vigente() {
        if (foto.leidaEn().plus(VIGENCIA_CACHE).isBefore(reloj.instant())) {
            recargar();
        }
        return foto;
    }

    private synchronized void recargar() {
        Map<String, Cargada> claves = new LinkedHashMap<>();
        for (ClaveKms clave : almacen.todas()) {
            Cargada previa = foto.porKid().get(clave.kid());
            claves.put(clave.kid(), previa == null ? cargar(clave) : new Cargada(clave, previa.secreta()));
        }
        foto = new Foto(Collections.unmodifiableMap(claves), reloj.instant());
    }
}
