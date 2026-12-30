package com.bancolab.application;

import com.bancolab.application.puerto.EventosProcesados;
import com.bancolab.application.puerto.TransaccionRepository;
import com.bancolab.application.puerto.UnidadDeTrabajo;
import com.bancolab.domain.evento.Evento;
import com.bancolab.domain.fraude.PoliticaVelocidad;
import java.time.Instant;

/** Reacciona a transacciones autorizadas. Kafka puede entregar dos veces el mismo evento. */
public class ServicioFraude {
    private final TransaccionRepository transacciones;
    private final ServicioTarjetas tarjetas;
    private final EventosProcesados procesados;
    private final UnidadDeTrabajo unidad;
    private final PoliticaVelocidad politica;

    public ServicioFraude(TransaccionRepository transacciones, ServicioTarjetas tarjetas, EventosProcesados procesados,
                          UnidadDeTrabajo unidad, PoliticaVelocidad politica) {
        this.transacciones = transacciones;
        this.tarjetas = tarjetas;
        this.procesados = procesados;
        this.unidad = unidad;
        this.politica = politica;
    }

    public void procesar(Evento evento) {
        if (evento.tipo() != Evento.Tipo.TRANSACCION_AUTORIZADA || !"COMPRA".equals(evento.datos().get("tipo"))) {
            return;
        }
        unidad.ejecutar(() -> {
            if (procesados.registrar(evento.id())) {
                String tarjetaId = evento.datos().get("tarjetaId");
                Instant hasta = evento.ocurridoEn();
                if (politica.sospechosa(transacciones.contarCompras(tarjetaId, hasta.minus(politica.ventana()), hasta))) {
                    tarjetas.bloquear(tarjetaId, "FRAUDE_VELOCIDAD");
                }
            }
            return null;
        });
    }
}
