package com.bancolab.application.puerto;

import com.bancolab.domain.evento.Evento;

/** Transactional outbox: se escribe en la misma transacción que el cambio de negocio. */
public interface PublicadorEventos {
    void publicar(Evento evento);
}
