package com.bancolab.application.puerto;

import com.bancolab.domain.tarjeta.Tarjeta;
import java.util.Optional;

public interface TarjetaRepository {
    Optional<Tarjeta> buscar(String id);

    void guardar(Tarjeta tarjeta);
}
