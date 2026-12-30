package com.bancolab.infrastructure.config;

import com.bancolab.infrastructure.entrada.Canal;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

final class Canales {
    private Canales() {}

    static List<Canal> leer(Path carpeta) {
        try (Stream<Path> archivos = Files.list(carpeta)) {
            List<Canal> canales = new ArrayList<>();
            for (Path archivo : archivos.filter(a -> a.toString().endsWith(".json")).sorted().toList()) {
                canales.add(Canal.leer(Files.readAllBytes(archivo)));
            }
            if (canales.isEmpty()) {
                throw new IllegalStateException("No hay canales en " + carpeta + ". Ejecuta: python3 scripts/demo.py init");
            }
            return canales;
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudo leer " + carpeta + ". Ejecuta: python3 scripts/demo.py init", e);
        }
    }
}
