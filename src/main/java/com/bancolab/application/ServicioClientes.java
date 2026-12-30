package com.bancolab.application;

import com.bancolab.application.puerto.ClienteRepository;
import com.bancolab.application.puerto.UnidadDeTrabajo;
import com.bancolab.domain.cliente.Cliente;
import com.bancolab.domain.cliente.DatosPersonales;
import com.bancolab.domain.cliente.Documento;
import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.domain.comun.Validar;
import java.util.UUID;

public class ServicioClientes {
    private final ClienteRepository clientes;
    private final UnidadDeTrabajo unidad;

    public ServicioClientes(ClienteRepository clientes, UnidadDeTrabajo unidad) {
        this.clientes = clientes;
        this.unidad = unidad;
    }

    public Cliente crear(Documento documento, DatosPersonales datos) {
        Cliente cliente = Cliente.nuevo(UUID.randomUUID().toString(), documento, datos);
        return unidad.ejecutar(() -> {
            if (clientes.existe(documento)) {
                throw new ReglaDeNegocioException("CLIENTE_DUPLICADO", "Ya existe un cliente con ese documento");
            }
            clientes.guardar(cliente);
            return cliente;
        });
    }

    /** Los campos null no cambian. */
    public Cliente actualizar(String id, String nombres, String apellidos, String email, String telefono, String direccion) {
        return unidad.ejecutar(() -> {
            Cliente actual = consultar(id);
            Cliente nuevo = actual.conDatos(actual.datos().con(nombres, apellidos, email, telefono, direccion));
            clientes.guardar(nuevo);
            return nuevo;
        });
    }

    public Cliente consultar(String id) {
        return clientes.buscar(Validar.texto(id, "clienteId", 36)).orElseThrow(() -> new NoEncontradoException("El cliente"));
    }
}
