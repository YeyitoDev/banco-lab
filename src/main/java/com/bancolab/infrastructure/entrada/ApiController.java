package com.bancolab.infrastructure.entrada;

import com.bancolab.infrastructure.kms.Json;
import com.bancolab.infrastructure.kms.Kms;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Toda operación de negocio entra y sale como application/jose. Lo único en claro son las claves públicas. */
@RestController
public class ApiController {
    private static final int MAXIMO = 64 * 1024;
    private static final String JOSE = "application/jose";

    private final PasarelaJwe pasarela;
    private final Kms kms;

    public ApiController(PasarelaJwe pasarela, Kms kms) {
        this.pasarela = pasarela;
        this.kms = kms;
    }

    @PostMapping(path = "/v1/{recurso}/{accion}", consumes = JOSE)
    public ResponseEntity<String> operar(@PathVariable("recurso") String recurso, @PathVariable("accion") String accion,
                                         InputStream cuerpo) throws IOException {
        String jwe = new String(cuerpo.readNBytes(MAXIMO + 1), StandardCharsets.US_ASCII);
        PasarelaJwe.Respuesta respuesta = pasarela.atender("/v1/" + recurso + "/" + accion, jwe);
        if (respuesta.jwe() == null) {
            return ResponseEntity.status(respuesta.estado()).build();
        }
        return ResponseEntity.status(respuesta.estado()).contentType(MediaType.parseMediaType(JOSE)).body(respuesta.jwe());
    }

    @GetMapping(path = "/.well-known/jwks.json", produces = MediaType.APPLICATION_JSON_VALUE)
    public String jwks() {
        return new String(Json.escribir(kms.jwks()), StandardCharsets.UTF_8);
    }
}
