package com.bancolab.infrastructure.entrada;

import com.bancolab.application.NoEncontradoException;
import com.bancolab.application.puerto.ConflictoException;
import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.infrastructure.kms.CriptoException;
import com.bancolab.infrastructure.kms.Json;
import com.bancolab.infrastructure.kms.Jwe;
import com.bancolab.infrastructure.kms.Jws;
import com.bancolab.infrastructure.kms.Kms;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Única puerta de entrada. Petición: JWE(JWS(claims)) con la clave pública del banco y la firma del canal.
 * Respuesta: JWE(JWS(claims)) con la clave pública del canal y la firma del banco. No depende de Spring.
 */
public class PasarelaJwe {
    private static final Logger LOG = System.getLogger(PasarelaJwe.class.getName());
    private static final String BANCO = "banco-lab";
    private static final long VENTANA_SEGUNDOS = 60;
    private static final int MAXIMO = 64 * 1024;

    /** jwe es null solo si no se pudo identificar al canal: sin su clave no hay cómo cifrarle una respuesta. */
    public record Respuesta(int estado, String jwe) {}

    private final Kms kms;
    private final Map<String, Canal> canales;
    private final RegistroJti jtis;
    private final Operaciones operaciones;
    private final Clock reloj;

    public PasarelaJwe(Kms kms, Collection<Canal> canales, RegistroJti jtis, Operaciones operaciones, Clock reloj) {
        this.kms = kms;
        this.canales = canales.stream().collect(Collectors.toUnmodifiableMap(Canal::id, Function.identity()));
        this.jtis = jtis;
        this.operaciones = operaciones;
        this.reloj = reloj;
    }

    public Respuesta atender(String ruta, String jwe) {
        Canal canal;
        ObjectNode claims;
        String jti;
        try {
            if (jwe == null || jwe.length() > MAXIMO) {
                throw new CriptoException();
            }
            String jws = new String(kms.abrirTransporte(jwe.strip()), StandardCharsets.UTF_8);
            canal = canales.get(Jws.kid(jws));
            if (canal == null) {
                throw new CriptoException();
            }
            claims = Json.objeto(Jws.verificar(jws, canal.firma()));
            jti = claims.path("jti").asText();
            validar(claims, canal, ruta, jti);
        } catch (CriptoException e) {
            LOG.log(Level.WARNING, "Petición rechazada en {0}", ruta);
            return new Respuesta(401, null);
        }
        try {
            Object datos = operaciones.ejecutar(ruta, new Operaciones.Peticion(canal, claims.path("datos")));
            return responder(canal, ruta, jti, 200, "datos", datos);
        } catch (ReglaDeNegocioException e) {
            return error(canal, ruta, jti, 422, e.codigo(), e.getMessage());
        } catch (NoEncontradoException e) {
            return error(canal, ruta, jti, 404, "NO_ENCONTRADO", e.getMessage());
        } catch (ConflictoException e) {
            return error(canal, ruta, jti, 409, "CONFLICTO", e.getMessage());
        } catch (Operaciones.NoAutorizadoException e) {
            return error(canal, ruta, jti, 403, "NO_AUTORIZADO", "El canal no puede ejecutar esta operación");
        } catch (RuntimeException e) {
            LOG.log(Level.ERROR, "Error no controlado en " + ruta, e);
            return error(canal, ruta, jti, 500, "ERROR_INTERNO", "No se pudo completar la operación");
        }
    }

    /** La firma cubre la ruta: un mensaje capturado no sirve para otra operación, ni dos veces, ni más tarde. */
    private void validar(ObjectNode claims, Canal canal, String ruta, String jti) {
        long ahora = reloj.instant().getEpochSecond();
        long emitido = claims.path("iat").asLong(0);
        boolean valido = canal.id().equals(claims.path("iss").asText()) && BANCO.equals(claims.path("aud").asText())
                && ruta.equals(claims.path("op").asText()) && claims.path("datos").isObject()
                && emitido >= ahora - VENTANA_SEGUNDOS && emitido <= ahora + VENTANA_SEGUNDOS
                && jti.length() >= 16 && jti.length() <= 64;
        if (!valido || !jtis.registrar(canal.id(), jti, Instant.ofEpochSecond(emitido + 2 * VENTANA_SEGUNDOS))) {
            throw new CriptoException();
        }
    }

    private Respuesta error(Canal canal, String ruta, String jti, int estado, String codigo, String mensaje) {
        return responder(canal, ruta, jti, estado, "error", Map.of("codigo", codigo, "mensaje", mensaje));
    }

    private Respuesta responder(Canal canal, String ruta, String jti, int estado, String campo, Object contenido) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", BANCO);
        claims.put("aud", canal.id());
        claims.put("op", ruta);
        claims.put("iat", reloj.instant().getEpochSecond());
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("en_respuesta_a", jti);
        claims.put("estado", estado);
        claims.put(campo, contenido);
        String jws = kms.firmar(Json.escribir(claims));
        return new Respuesta(estado, Jwe.cifrar(jws.getBytes(StandardCharsets.UTF_8), canal.algoritmo(),
                canal.kidCifrado(), canal.cifrado(), null));
    }
}
