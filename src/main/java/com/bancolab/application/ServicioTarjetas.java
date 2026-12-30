package com.bancolab.application;

import com.bancolab.application.puerto.CifradorDatos;
import com.bancolab.application.puerto.ContratoRepository;
import com.bancolab.application.puerto.PublicadorEventos;
import com.bancolab.application.puerto.TarjetaRepository;
import com.bancolab.application.puerto.UnidadDeTrabajo;
import com.bancolab.domain.comun.Monto;
import com.bancolab.domain.comun.Validar;
import com.bancolab.domain.contrato.Contrato;
import com.bancolab.domain.evento.Evento;
import com.bancolab.domain.tarjeta.Pan;
import com.bancolab.domain.tarjeta.PanProtegido;
import com.bancolab.domain.tarjeta.Tarjeta;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;

public class ServicioTarjetas {
    private static final int ANIOS_VIGENCIA = 5;

    private final TarjetaRepository tarjetas;
    private final ContratoRepository contratos;
    private final ServicioClientes clientes;
    private final CifradorDatos cifrador;
    private final PublicadorEventos eventos;
    private final UnidadDeTrabajo unidad;
    private final Clock reloj;
    private final SecureRandom azar = new SecureRandom();

    public ServicioTarjetas(TarjetaRepository tarjetas, ContratoRepository contratos, ServicioClientes clientes,
                            CifradorDatos cifrador, PublicadorEventos eventos, UnidadDeTrabajo unidad, Clock reloj) {
        this.tarjetas = tarjetas;
        this.contratos = contratos;
        this.clientes = clientes;
        this.cifrador = cifrador;
        this.eventos = eventos;
        this.unidad = unidad;
        this.reloj = reloj;
    }

    public Tarjeta crear(String clienteId) {
        String cliente = clientes.consultar(clienteId).id();
        return unidad.ejecutar(() -> {
            String id = UUID.randomUUID().toString();
            Tarjeta tarjeta = Tarjeta.titular(id, cliente, nuevoPan(id), vencimiento());
            tarjetas.guardar(tarjeta);
            return tarjeta;
        });
    }

    public Tarjeta crearAdicional(String titularId, String clienteId, String topePorCompra) {
        String cliente = clientes.consultar(clienteId).id();
        return unidad.ejecutar(() -> {
            Tarjeta titular = consultar(titularId);
            Monto tope = null;
            if (topePorCompra != null && titular.contratoId() != null) {
                tope = Monto.de(topePorCompra, contrato(titular.contratoId()).linea().moneda()).exigirPositivo();
            }
            String id = UUID.randomUUID().toString();
            Tarjeta adicional = titular.emitirAdicional(id, cliente, nuevoPan(id), vencimiento(), tope);
            tarjetas.guardar(adicional);
            return adicional;
        });
    }

    public Tarjeta asociar(String tarjetaId, String contratoId) {
        return unidad.ejecutar(() -> {
            Tarjeta tarjeta = consultar(tarjetaId);
            Contrato contrato = contrato(contratoId);
            Tarjeta activa = tarjeta.asociar(contrato.id());
            contratos.guardar(contrato.conTitular(tarjeta));
            tarjetas.guardar(activa);
            return activa;
        });
    }

    public Tarjeta bloquear(String tarjetaId, String motivo) {
        return unidad.ejecutar(() -> {
            Tarjeta tarjeta = consultar(tarjetaId);
            Tarjeta bloqueada = tarjeta.bloquear(motivo);
            if (bloqueada != tarjeta) {
                tarjetas.guardar(bloqueada);
                eventos.publicar(new Evento(UUID.randomUUID().toString(), Evento.Tipo.TARJETA_BLOQUEADA, reloj.instant(),
                        tarjeta.id(), Map.of("tarjetaId", tarjeta.id(), "motivo", bloqueada.motivoBloqueo())));
            }
            return bloqueada;
        });
    }

    public Tarjeta consultar(String id) {
        return tarjetas.buscar(Validar.texto(id, "tarjetaId", 36)).orElseThrow(() -> new NoEncontradoException("La tarjeta"));
    }

    private Contrato contrato(String id) {
        return contratos.buscar(Validar.texto(id, "contratoId", 36)).orElseThrow(() -> new NoEncontradoException("El contrato"));
    }

    private PanProtegido nuevoPan(String tarjetaId) {
        String pan = Pan.generar(azar);
        return new PanProtegido(cifrador.cifrar(pan, "tarjeta:" + tarjetaId), cifrador.huella(pan), pan.substring(12));
    }

    private YearMonth vencimiento() {
        return YearMonth.now(reloj).plusYears(ANIOS_VIGENCIA);
    }
}
