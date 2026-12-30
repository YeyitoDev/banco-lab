package com.bancolab.application;

import com.bancolab.application.puerto.ContratoRepository;
import com.bancolab.application.puerto.PublicadorEventos;
import com.bancolab.application.puerto.TarjetaRepository;
import com.bancolab.application.puerto.TransaccionRepository;
import com.bancolab.application.puerto.UnidadDeTrabajo;
import com.bancolab.domain.comun.Monto;
import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.domain.comun.Validar;
import com.bancolab.domain.contrato.Contrato;
import com.bancolab.domain.evento.Evento;
import com.bancolab.domain.tarjeta.Tarjeta;
import com.bancolab.domain.transaccion.Transaccion;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ServicioTransacciones {
    private final TransaccionRepository transacciones;
    private final TarjetaRepository tarjetas;
    private final ContratoRepository contratos;
    private final PublicadorEventos eventos;
    private final UnidadDeTrabajo unidad;
    private final Clock reloj;

    public ServicioTransacciones(TransaccionRepository transacciones, TarjetaRepository tarjetas, ContratoRepository contratos,
                                 PublicadorEventos eventos, UnidadDeTrabajo unidad, Clock reloj) {
        this.transacciones = transacciones;
        this.tarjetas = tarjetas;
        this.contratos = contratos;
        this.eventos = eventos;
        this.unidad = unidad;
        this.reloj = reloj;
    }

    /** @param canal quién la pide; la clave de idempotencia es única por canal. */
    public record Solicitud(String canal, String claveIdempotencia, String tarjetaId, Monto monto, String comercio) {
        public Solicitud {
            Validar.texto(canal, "canal", 60);
            claveIdempotencia = Validar.texto(claveIdempotencia, "claveIdempotencia", 64);
            tarjetaId = Validar.texto(tarjetaId, "tarjetaId", 36);
            Validar.presente(monto, "monto").exigirPositivo();
        }
    }

    public Transaccion comprar(Solicitud solicitud) {
        Validar.texto(solicitud.comercio(), "comercio", 80);
        return procesar(Transaccion.Tipo.COMPRA, solicitud);
    }

    public Transaccion pagar(Solicitud solicitud) {
        return procesar(Transaccion.Tipo.PAGO, solicitud);
    }

    public List<Transaccion> listar(String tarjetaId, int limite) {
        if (limite < 1 || limite > 100) {
            throw new ReglaDeNegocioException("DATO_INVALIDO", "limite debe estar entre 1 y 100");
        }
        return transacciones.ultimas(tarjeta(Validar.texto(tarjetaId, "tarjetaId", 36)).id(), limite);
    }

    private Transaccion procesar(Transaccion.Tipo tipo, Solicitud s) {
        return unidad.ejecutar(() -> {
            Transaccion previa = transacciones.buscarPorIdempotencia(s.canal(), s.claveIdempotencia()).orElse(null);
            if (previa != null) {
                if (!previa.mismaSolicitud(tipo, s.tarjetaId(), s.monto(), s.comercio())) {
                    throw new ReglaDeNegocioException("IDEMPOTENCIA_REUTILIZADA", "La clave ya se usó con otros datos");
                }
                return previa;
            }
            Tarjeta tarjeta = tarjeta(s.tarjetaId());
            Instant ahora = reloj.instant().truncatedTo(ChronoUnit.MILLIS);
            String motivo = null;
            try {
                aplicar(tipo, s.monto(), tarjeta, ahora);
            } catch (ReglaDeNegocioException e) {
                motivo = e.codigo(); // un rechazo es un resultado válido: se registra y se publica
            }
            Transaccion.Estado estado = motivo == null ? Transaccion.Estado.AUTORIZADA : Transaccion.Estado.RECHAZADA;
            Transaccion nueva = new Transaccion(UUID.randomUUID().toString(), s.canal(), s.claveIdempotencia(), tipo,
                    tarjeta.id(), tarjeta.contratoId(), s.monto(), s.comercio(), ahora, estado, motivo);
            transacciones.registrar(nueva);
            eventos.publicar(evento(nueva));
            return nueva;
        });
    }

    private void aplicar(Transaccion.Tipo tipo, Monto monto, Tarjeta tarjeta, Instant ahora) {
        if (tarjeta.contratoId() == null) {
            throw new ReglaDeNegocioException("TARJETA_NO_ACTIVA", "La tarjeta no tiene contrato");
        }
        Contrato contrato = contratos.buscar(tarjeta.contratoId()).orElseThrow(() -> new NoEncontradoException("El contrato"));
        if (tipo == Transaccion.Tipo.COMPRA) {
            tarjeta.validarCompra(monto, YearMonth.from(ahora.atZone(reloj.getZone())));
            contratos.guardar(contrato.cargar(monto));
        } else {
            contratos.guardar(contrato.abonar(monto)); // una tarjeta bloqueada igual puede pagar su deuda
        }
    }

    private Tarjeta tarjeta(String id) {
        return tarjetas.buscar(id).orElseThrow(() -> new NoEncontradoException("La tarjeta"));
    }

    private static Evento evento(Transaccion t) {
        Map<String, String> datos = new LinkedHashMap<>();
        datos.put("transaccionId", t.id());
        datos.put("tipo", t.tipo().name());
        datos.put("tarjetaId", t.tarjetaId());
        datos.put("monto", t.monto().toString());
        datos.put("moneda", t.monto().moneda().name());
        if (t.motivo() != null) {
            datos.put("motivo", t.motivo());
        }
        Evento.Tipo tipo = t.estado() == Transaccion.Estado.AUTORIZADA
                ? Evento.Tipo.TRANSACCION_AUTORIZADA : Evento.Tipo.TRANSACCION_RECHAZADA;
        return new Evento(UUID.randomUUID().toString(), tipo, t.fecha(), t.tarjetaId(), datos);
    }
}
