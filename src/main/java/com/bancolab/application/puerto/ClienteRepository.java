package com.bancolab.application.puerto;

import com.bancolab.domain.cliente.Cliente;
import com.bancolab.domain.cliente.Documento;
import java.util.Optional;

public interface ClienteRepository {
    Optional<Cliente> buscar(String id);

    boolean existe(Documento documento);

    void guardar(Cliente cliente);
}
