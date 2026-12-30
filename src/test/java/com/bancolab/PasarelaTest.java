package com.bancolab;

import com.bancolab.infrastructure.entrada.*;
import com.bancolab.infrastructure.kms.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class PasarelaTest {
    private static final Algoritmo ECDH = Algoritmo.de("ECDH-ES+A256KW/A256GCM");
    private final Mundo m = new Mundo();
    private final KeyPair firma = ec();
    private final KeyPair cifrado = ec();
    private final PasarelaJwe pasarela = m.pasarela(List.of(
            new Canal("app", false, firma.getPublic(), cifrado.getPublic(), "app-1", ECDH)));

    private static KeyPair ec() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            return g.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode banco(String uso) {
        for (JsonNode jwk : Json.objeto(Json.escribir(m.kms.jwks())).path("keys")) {
            if (jwk.path("use").asText().equals(uso)) {
                return jwk;
            }
        }
        throw new AssertionError();
    }

    private String sobre(String op, Object datos, PrivateKey clave) {
        byte[] claims = Json.escribir(Map.of("iss", "app", "aud", "banco-lab", "op", op, "jti", UUID.randomUUID().toString(),
                "iat", m.reloj.instant().getEpochSecond(), "datos", datos));
        JsonNode jwk = banco("enc");
        return Jwe.cifrar(Jws.firmar(claims, "app", clave).getBytes(StandardCharsets.UTF_8),
                new Algoritmo(jwk.path("alg").asText(), jwk.path("enc").asText()), jwk.path("kid").asText(), Jwk.aPublica(jwk), null);
    }

    private JsonNode abrir(PasarelaJwe.Respuesta r) {
        String jws = new String(Jwe.descifrar(r.jwe(), ECDH, cifrado.getPrivate(), null), StandardCharsets.UTF_8);
        return Json.objeto(Jws.verificar(jws, Jwk.aPublica(banco("sig"))));
    }

    private static final String CREAR = "/v1/clientes/crear";
    private static final Map<String, String> ANA = Map.of("tipoDocumento", "DNI", "numeroDocumento", "11111111", "nombres", "Ana",
            "apellidos", "Pérez", "email", "ana@example.com", "telefono", "999999999", "direccion", "Lima");

    @Test
    void respondeCifradoYFirmadoInclusoLosErrores() {
        PasarelaJwe.Respuesta ok = pasarela.atender(CREAR, sobre(CREAR, ANA, firma.getPrivate()));
        assertEquals(200, ok.estado());
        assertEquals("Pérez", abrir(ok).path("datos").path("apellidos").asText());
        PasarelaJwe.Respuesta duplicado = pasarela.atender(CREAR, sobre(CREAR, ANA, firma.getPrivate()));
        assertEquals(422, duplicado.estado());
        assertEquals("CLIENTE_DUPLICADO", abrir(duplicado).path("error").path("codigo").asText());
        String noExiste = "/v1/nada/hacer";
        assertEquals(404, abrir(pasarela.atender(noExiste, sobre(noExiste, Map.of(), firma.getPrivate()))).path("estado").asInt());
    }

    @Test
    void rechazaRepetidosVencidosDesviadosYFirmasAjenas() {
        String jwe = sobre(CREAR, ANA, firma.getPrivate());
        assertEquals(401, pasarela.atender("/v1/clientes/consultar", jwe).estado());
        assertEquals(200, pasarela.atender(CREAR, jwe).estado());
        assertEquals(new PasarelaJwe.Respuesta(401, null), pasarela.atender(CREAR, jwe));
        assertEquals(401, pasarela.atender(CREAR, sobre(CREAR, ANA, ec().getPrivate())).estado());
        String viejo = sobre(CREAR, ANA, firma.getPrivate());
        m.reloj.avanzar(Duration.ofSeconds(61));
        assertEquals(401, pasarela.atender(CREAR, viejo).estado());
        for (String basura : new String[]{"", "{}", "a.b.c.d.e", "....", "{\"nombres\":\"Ana\"}"}) {
            assertEquals(401, pasarela.atender(CREAR, basura).estado(), basura);
        }
    }

    @Test
    void sigueAtendiendoTrasRotarYSoloElAdministradorRota() {
        String rotar = "/v1/kms/rotar";
        assertEquals(403, pasarela.atender(rotar, sobre(rotar, Map.of("uso", "TRANSPORTE"), firma.getPrivate())).estado());
        String previo = sobre(CREAR, ANA, firma.getPrivate());
        m.kms.rotar(ClaveKms.Uso.TRANSPORTE);
        assertEquals(200, pasarela.atender(CREAR, previo).estado());
        assertEquals(422, pasarela.atender(CREAR, sobre(CREAR, ANA, firma.getPrivate())).estado());
    }

    /** API First: si el código y el contrato se separan, el build falla. */
    @Test
    void lasRutasSonLasDelContrato() throws Exception {
        Map<String, Object> contrato = new Yaml().load(Files.readString(Path.of("contracts/openapi.yaml")));
        Set<String> rutas = new TreeSet<>(((Map<String, ?>) contrato.get("paths")).keySet());
        rutas.remove("/.well-known/jwks.json");
        assertEquals(rutas, new TreeSet<>(m.operaciones.rutas()));
    }
}
