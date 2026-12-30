package com.bancolab.application.puerto;

import com.bancolab.domain.contrato.Contrato;
import java.util.Optional;

public interface ContratoRepository {
    Optional<Contrato> buscar(String id);

    void guardar(Contrato contrato);
}
