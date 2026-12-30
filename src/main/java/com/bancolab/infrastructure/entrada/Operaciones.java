package com.bancolab.infrastructure.entrada;

import com.bancolab.application.NoEncontradoException;
import com.bancolab.application.ServicioClientes;
import com.bancolab.application.ServicioContratos;
import com.bancolab.application.ServicioTarjetas;
import com.bancolab.application.ServicioTransacciones;
import com.bancolab.domain.cliente.Cliente;
import com.bancolab.domain.cliente.DatosPersonales;
import com.bancolab.domain.cliente.Documento;
import com.bancolab.domain.comun.Moneda;
import com.bancolab.domain.comun.Monto;
import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.domain.comun.Validar;
import com.bancolab.domain.contrato.Contrato;
import com.bancolab.domain.tarjeta.Tarjeta;
import com.bancolab.domain.transaccion.Transaccion;
import com.bancolab.infrastructure.kms.ClaveKms;
import com.bancolab.infrastructure.kms.Kms;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Traduce cada operación del contrato (contracts/openapi.yaml) a un caso de uso. Solo expone vistas, nunca agregados. */
public class Operaciones {
    /** Petición ya descifrada y autenticada. */
    public record Peticion(Canal canal, JsonNode datos) {
        String texto(String campo) {
            JsonNode valor = datos.path(campo);
            if (valor.isMissingNode() || valor.isNull()) {
                return null;
            }
            if (!valor.isTextual()) {
                throw new ReglaDeNegocioException("DATO_INVALIDO", campo + " debe ser texto");
            }
            return valor.textValue();
        }

        <E extends Enum<E>> E opcion(String campo, Class<E> tipo) {
            String valor = Validar.texto(texto(campo), campo, 30);
            return Arrays.stream(tipo.getEnumConstants()).filter(e -> e.name().equals(valor)).findFirst()
                    .orElseThrow(() -> new ReglaDeNegocioException("DATO_INVALIDO", campo + " no es válido"));
        }
    }

    private final Map<String, Function<Peticion, Object>> mapa = new LinkedHashMap<>();

    public Operaciones(ServicioClientes clientes, ServicioContratos contratos, ServicioTarjetas tarjetas,
                       ServicioTransacciones transacciones, Kms kms) {
        mapa.put("/v1/clientes/crear", p -> vista(clientes.crear(
                new Documento(p.opcion("tipoDocumento", Documento.Tipo.class), p.texto("numeroDocumento")),
                new DatosPersonales(p.texto("nombres"), p.texto("apellidos"), p.texto("email"), p.texto("telefono"), p.texto("direccion")))));
        mapa.put("/v1/clientes/actualizar", p -> vista(clientes.actualizar(p.texto("clienteId"), p.texto("nombres"),
                p.texto("apellidos"), p.texto("email"), p.texto("telefono"), p.texto("direccion"))));
        mapa.put("/v1/clientes/consultar", p -> vista(clientes.consultar(p.texto("clienteId"))));

        mapa.put("/v1/contratos/crear", p -> vista(contratos.crear(p.texto("clienteId"),
                Monto.de(p.texto("lineaCredito"), p.opcion("moneda", Moneda.class)))));
        mapa.put("/v1/contratos/consultar", p -> vista(contratos.consultar(p.texto("contratoId"))));

        mapa.put("/v1/tarjetas/crear", p -> vista(tarjetas.crear(p.texto("clienteId"))));
        mapa.put("/v1/tarjetas/crear-adicional", p -> vista(tarjetas.crearAdicional(
                p.texto("tarjetaTitularId"), p.texto("clienteId"), p.texto("topePorCompra"))));
        mapa.put("/v1/tarjetas/asociar-contrato", p -> vista(tarjetas.asociar(p.texto("tarjetaId"), p.texto("contratoId"))));
        mapa.put("/v1/tarjetas/bloquear", p -> vista(tarjetas.bloquear(p.texto("tarjetaId"), p.texto("motivo"))));
        mapa.put("/v1/tarjetas/consultar", p -> vista(tarjetas.consultar(p.texto("tarjetaId"))));

        mapa.put("/v1/transacciones/comprar", p -> vista(transacciones.comprar(solicitud(p, p.texto("comercio")))));
        mapa.put("/v1/transacciones/pagar", p -> vista(transacciones.pagar(solicitud(p, null))));
        mapa.put("/v1/transacciones/listar", p -> Map.of("transacciones",
                transacciones.listar(p.texto("tarjetaId"), 50).stream().map(Operaciones::vista).toList()));

        mapa.put("/v1/kms/rotar", p -> {
            if (!p.canal().administrador()) {
                throw new NoAutorizadoException();
            }
            ClaveKms clave = kms.rotar(p.opcion("uso", ClaveKms.Uso.class));
            return Map.of("kid", clave.kid(), "algoritmo", clave.algoritmo());
        });
    }

    public static class NoAutorizadoException extends RuntimeException {}

    public Set<String> rutas() {
        return Collections.unmodifiableSet(mapa.keySet());
    }

    Object ejecutar(String ruta, Peticion peticion) {
        Function<Peticion, Object> operacion = mapa.get(ruta);
        if (operacion == null) {
            throw new NoEncontradoException("La operación");
        }
        return operacion.apply(peticion);
    }

    private static ServicioTransacciones.Solicitud solicitud(Peticion p, String comercio) {
        return new ServicioTransacciones.Solicitud(p.canal().id(), p.texto("claveIdempotencia"), p.texto("tarjetaId"),
                Monto.de(p.texto("monto"), p.opcion("moneda", Moneda.class)), comercio);
    }

    private static Map<String, Object> vista(Cliente c) {
        return campos("clienteId", c.id(), "tipoDocumento", c.documento().tipo().name(), "numeroDocumento", c.documento().numero(),
                "nombres", c.datos().nombres(), "apellidos", c.datos().apellidos(), "email", c.datos().email(),
                "telefono", c.datos().telefono(), "direccion", c.datos().direccion());
    }

    private static Map<String, Object> vista(Contrato c) {
        return campos("contratoId", c.id(), "clienteId", c.clienteId(), "moneda", c.linea().moneda().name(),
                "lineaCredito", c.linea().toString(), "utilizado", c.utilizado().toString(),
                "disponible", c.disponible().toString(), "tarjetaTitularId", c.tarjetaTitularId());
    }

    private static Map<String, Object> vista(Tarjeta t) {
        return campos("tarjetaId", t.id(), "tipo", t.tipo().name(), "estado", t.estado().name(), "clienteId", t.clienteId(),
                "contratoId", t.contratoId(), "tarjetaTitularId", t.titularId(), "numero", "**** **** **** " + t.ultimos4(),
                "vencimiento", t.vencimiento().toString(),
                "topePorCompra", t.topePorCompra() == null ? null : t.topePorCompra().toString(), "motivoBloqueo", t.motivoBloqueo());
    }

    private static Map<String, Object> vista(Transaccion t) {
        return campos("transaccionId", t.id(), "tipo", t.tipo().name(), "estado", t.estado().name(), "motivo", t.motivo(),
                "tarjetaId", t.tarjetaId(), "monto", t.monto().toString(), "moneda", t.monto().moneda().name(),
                "comercio", t.comercio(), "fecha", t.fecha().toString());
    }

    private static Map<String, Object> campos(Object... pares) {
        Map<String, Object> campos = new LinkedHashMap<>();
        for (int i = 0; i < pares.length; i += 2) {
            if (pares[i + 1] != null) {
                campos.put((String) pares[i], pares[i + 1]);
            }
        }
        return campos;
    }
}
