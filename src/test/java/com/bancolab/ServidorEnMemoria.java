package com.bancolab;

import com.bancolab.infrastructure.entrada.*;
import com.bancolab.infrastructure.kms.Json;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** El API completo sin MongoDB ni Kafka, para probar el protocolo JWE. Los datos se pierden al cerrar. */
public class ServidorEnMemoria {
    public static void main(String[] args) throws Exception {
        List<Canal> canales = new ArrayList<>();
        try (var archivos = Files.newDirectoryStream(Path.of(args.length > 0 ? args[0] : ".local/canales"), "*.json")) {
            for (Path archivo : archivos) {
                canales.add(Canal.leer(Files.readAllBytes(archivo)));
            }
        }
        Mundo mundo = new Mundo();
        mundo.reloj.real = true;
        PasarelaJwe pasarela = mundo.pasarela(canales);
        HttpServer servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 8080), 0);
        servidor.createContext("/v1/", intercambio -> {
            String jwe = new String(intercambio.getRequestBody().readNBytes(65537), StandardCharsets.US_ASCII);
            PasarelaJwe.Respuesta r;
            synchronized (mundo) {
                r = pasarela.atender(intercambio.getRequestURI().getPath(), jwe);
                mundo.entregarEventos();
            }
            byte[] cuerpo = r.jwe() == null ? new byte[0] : r.jwe().getBytes(StandardCharsets.US_ASCII);
            intercambio.getResponseHeaders().set("Content-Type", "application/jose");
            intercambio.sendResponseHeaders(r.estado(), cuerpo.length == 0 ? -1 : cuerpo.length);
            intercambio.getResponseBody().write(cuerpo);
            intercambio.close();
        });
        servidor.createContext("/.well-known/jwks.json", intercambio -> {
            byte[] cuerpo = Json.escribir(mundo.kms.jwks());
            intercambio.getResponseHeaders().set("Content-Type", "application/json");
            intercambio.sendResponseHeaders(200, cuerpo.length);
            intercambio.getResponseBody().write(cuerpo);
            intercambio.close();
        });
        servidor.start();
        System.out.println("Banco en memoria en http://127.0.0.1:8080");
    }
}
