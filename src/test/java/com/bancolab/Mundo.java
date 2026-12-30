package com.bancolab;

import com.bancolab.application.*;
import com.bancolab.application.puerto.*;
import com.bancolab.domain.cliente.*;
import com.bancolab.domain.contrato.Contrato;
import com.bancolab.domain.evento.Evento;
import com.bancolab.domain.fraude.PoliticaVelocidad;
import com.bancolab.domain.tarjeta.Tarjeta;
import com.bancolab.domain.transaccion.Transaccion;
import com.bancolab.infrastructure.entrada.*;
import com.bancolab.infrastructure.kms.*;
import com.bancolab.infrastructure.mensajeria.CodificadorEventos;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;

/** Todos los puertos en memoria: el mismo núcleo funciona sin Spring, Mongo ni Kafka. */
class Mundo implements UnidadDeTrabajo {
    static class Reloj extends Clock {
        Instant ahora = Instant.now();
        boolean real;

        @Override public ZoneId getZone() { return ZoneId.of("America/Lima"); }
        @Override public Clock withZone(ZoneId zona) { return this; }
        @Override public Instant instant() { return real ? Instant.now() : ahora; }
        void avanzar(Duration d) { ahora = ahora.plus(d); }
    }

    static final String TOPICO = "tarjetas.eventos";
    final Reloj reloj = new Reloj();
    final Map<String, Object> datos = new LinkedHashMap<>();
    final Map<String, ClaveKms> claves = new LinkedHashMap<>();
    final Set<String> jtis = new HashSet<>();
    private boolean enTransaccion;

    final AlmacenClaves almacen = new AlmacenClaves() {
        @Override public List<ClaveKms> todas() { return List.copyOf(claves.values()); }

        @Override public void activar(ClaveKms nueva, ClaveKms anterior) {
            if (anterior != null) {
                claves.put(anterior.kid(), anterior.retirada());
            }
            claves.put(nueva.kid(), nueva);
        }
    };
    final Kms kms = new Kms(almacen, new byte[32], List.of(Algoritmo.de("RSA-OAEP-256/A256GCM"),
            Algoritmo.de("ECDH-ES+A256KW/A256GCM"), Algoritmo.de("ECDH-ES+A256KW/A256CBC-HS512")), reloj);
    final CodificadorEventos codificador = new CodificadorEventos(kms);
    final List<String> cola = new ArrayList<>();

    final ServicioClientes clientes;
    final ServicioContratos contratos;
    final ServicioTarjetas tarjetas;
    final ServicioTransacciones transacciones;
    final ServicioFraude fraude;
    final Operaciones operaciones;

    Mundo() {
        kms.inicializar();
        PublicadorEventos eventos = e -> datos.put("outbox:" + e.id(), codificador.cifrar(e, TOPICO));
        ContratoRepository repoContratos = new ContratoRepository() {
            @Override public Optional<Contrato> buscar(String id) { return leer("contrato:" + id); }

            @Override public void guardar(Contrato c) {
                versionar("contrato:" + c.id(), c.version(), Contrato::version,
                        new Contrato(c.id(), c.clienteId(), c.linea(), c.utilizado(), c.tarjetaTitularId(), c.version() + 1));
            }
        };
        TarjetaRepository repoTarjetas = new TarjetaRepository() {
            @Override public Optional<Tarjeta> buscar(String id) { return leer("tarjeta:" + id); }

            @Override public void guardar(Tarjeta t) {
                versionar("tarjeta:" + t.id(), t.version(), Tarjeta::version, new Tarjeta(t.id(), t.tipo(), t.estado(),
                        t.clienteId(), t.contratoId(), t.titularId(), t.panCifrado(), t.panHuella(), t.ultimos4(),
                        t.vencimiento(), t.topePorCompra(), t.motivoBloqueo(), t.version() + 1));
            }
        };
        TransaccionRepository repoTransacciones = new TransaccionRepository() {
            private List<Transaccion> todas() {
                return datos.values().stream().filter(Transaccion.class::isInstance).map(Transaccion.class::cast).toList();
            }

            @Override public Optional<Transaccion> buscarPorIdempotencia(String canal, String clave) {
                return todas().stream().filter(t -> t.canal().equals(canal) && t.claveIdempotencia().equals(clave)).findFirst();
            }

            @Override public void registrar(Transaccion t) { datos.put("transaccion:" + t.id(), t); }

            @Override public List<Transaccion> ultimas(String tarjetaId, int limite) {
                return todas().reversed().stream().filter(t -> t.tarjetaId().equals(tarjetaId)).limit(limite).toList();
            }

            @Override public long contarCompras(String tarjetaId, Instant desde, Instant hasta) {
                return todas().stream().filter(t -> t.tarjetaId().equals(tarjetaId) && t.tipo() == Transaccion.Tipo.COMPRA
                        && t.estado() == Transaccion.Estado.AUTORIZADA
                        && t.fecha().isAfter(desde) && !t.fecha().isAfter(hasta)).count();
            }
        };
        clientes = new ServicioClientes(new ClienteRepository() {
            @Override public Optional<Cliente> buscar(String id) { return leer("cliente:" + id); }

            @Override public boolean existe(Documento documento) {
                return datos.values().stream().anyMatch(v -> v instanceof Cliente c && c.documento().equals(documento));
            }

            @Override public void guardar(Cliente c) {
                versionar("cliente:" + c.id(), c.version(), Cliente::version,
                        new Cliente(c.id(), c.documento(), c.datos(), c.version() + 1));
            }
        }, this);
        contratos = new ServicioContratos(repoContratos, clientes);
        tarjetas = new ServicioTarjetas(repoTarjetas, repoContratos, clientes, kms, eventos, this, reloj);
        transacciones = new ServicioTransacciones(repoTransacciones, repoTarjetas, repoContratos, eventos, this, reloj);
        fraude = new ServicioFraude(repoTransacciones, tarjetas,
                id -> datos.putIfAbsent("procesado:" + id, true) == null, this, new PoliticaVelocidad(3, Duration.ofSeconds(60)));
        operaciones = new Operaciones(clientes, contratos, tarjetas, transacciones, kms);
    }

    PasarelaJwe pasarela(List<Canal> canales) {
        return new PasarelaJwe(kms, canales, (canal, jti, expira) -> jtis.add(canal + "|" + jti), operaciones, reloj);
    }

    /** Hace de relevo y consumidor: saca del outbox y entrega cada mensaje dos veces, como puede hacer Kafka. */
    synchronized List<Evento> entregarEventos() {
        List<Evento> entregados = new ArrayList<>();
        for (String id : datos.keySet().stream().filter(k -> k.startsWith("outbox:")).toList()) {
            String jwe = (String) datos.remove(id);
            cola.add(jwe);
            Evento evento = codificador.descifrar(jwe, TOPICO);
            fraude.procesar(evento);
            fraude.procesar(evento);
            entregados.add(evento);
        }
        return entregados;
    }

    @Override
    public synchronized <T> T ejecutar(Supplier<T> trabajo) {
        if (enTransaccion) {
            return trabajo.get();
        }
        Map<String, Object> copia = new LinkedHashMap<>(datos);
        enTransaccion = true;
        try {
            return trabajo.get();
        } catch (RuntimeException e) {
            datos.clear();
            datos.putAll(copia);
            throw e;
        } finally {
            enTransaccion = false;
        }
    }

    @SuppressWarnings("unchecked")
    private <T> Optional<T> leer(String clave) {
        return Optional.ofNullable((T) datos.get(clave));
    }

    @SuppressWarnings("unchecked")
    private <T> void versionar(String clave, long version, java.util.function.ToLongFunction<T> actual, T nuevo) {
        T previo = (T) datos.get(clave);
        if ((previo == null ? 0 : actual.applyAsLong(previo)) != version) {
            throw new ConflictoException("versión");
        }
        datos.put(clave, nuevo);
    }
}
