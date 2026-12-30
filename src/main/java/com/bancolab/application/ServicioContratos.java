package com.bancolab.application;

import com.bancolab.application.puerto.ContratoRepository;
import com.bancolab.domain.comun.Monto;
import com.bancolab.domain.comun.Validar;
import com.bancolab.domain.contrato.Contrato;
import java.util.UUID;

public class ServicioContratos {
    private final ContratoRepository contratos;
    private final ServicioClientes clientes;

    public ServicioContratos(ContratoRepository contratos, ServicioClientes clientes) {
        this.contratos = contratos;
        this.clientes = clientes;
    }

    public Contrato crear(String clienteId, Monto linea) {
        String titular = clientes.consultar(clienteId).id();
        Contrato contrato = Contrato.nuevo(UUID.randomUUID().toString(), titular, linea);
        contratos.guardar(contrato);
        return contrato;
    }

    public Contrato consultar(String id) {
        return contratos.buscar(Validar.texto(id, "contratoId", 36)).orElseThrow(() -> new NoEncontradoException("El contrato"));
    }
}
