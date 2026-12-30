package com.bancolab;

import com.bancolab.application.ServicioTransacciones.Solicitud;
import com.bancolab.domain.cliente.*;
import com.bancolab.domain.comun.*;
import com.bancolab.domain.contrato.Contrato;
import com.bancolab.domain.evento.Evento;
import com.bancolab.domain.tarjeta.Tarjeta;
import com.bancolab.domain.transaccion.Transaccion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NegocioTest {
    private final Mundo m = new Mundo();
    private Cliente ana;
    private Cliente luis;
    private Contrato contrato;
    private Tarjeta titular;
    private int secuencia;

    @BeforeEach
    void preparar() {
        ana = cliente("11111111");
        luis = cliente("22222222");
        contrato = m.contratos.crear(ana.id(), soles("1000"));
        titular = m.tarjetas.asociar(m.tarjetas.crear(ana.id()).id(), contrato.id());
    }

    private Cliente cliente(String dni) {
        return m.clientes.crear(new Documento(Documento.Tipo.DNI, dni),
                new DatosPersonales("Ana", "Pérez", "ana@example.com", "+51999999999", "Lima"));
    }

    private static Monto soles(String valor) {
        return Monto.de(valor, Moneda.PEN);
    }

    private Transaccion comprar(Tarjeta t, String monto) {
        return m.transacciones.comprar(new Solicitud("app", "k" + secuencia++, t.id(), soles(monto), "Bodega"));
    }

    private String utilizado() {
        return m.contratos.consultar(contrato.id()).utilizado().toString();
    }

    private static void falla(String codigo, Runnable accion) {
        assertEquals(codigo, assertThrows(ReglaDeNegocioException.class, accion::run).codigo());
    }

    @Test
    void titularYAdicionalCompartenLaLinea() {
        Tarjeta adicional = m.tarjetas.crearAdicional(titular.id(), luis.id(), "300.00");
        assertEquals(Transaccion.Estado.AUTORIZADA, comprar(titular, "800").estado());
        assertEquals("SUPERA_TOPE", comprar(adicional, "300.01").motivo());
        assertEquals("LINEA_INSUFICIENTE", comprar(adicional, "200.01").motivo());
        assertEquals(Transaccion.Estado.AUTORIZADA, comprar(adicional, "200").estado());
        assertEquals("1000.00", utilizado());
        m.transacciones.pagar(new Solicitud("app", "pago", titular.id(), soles("250.50"), null));
        assertEquals("749.50", utilizado());
    }

    @Test
    void reintentoNoCobraDosVeces() {
        Solicitud s = new Solicitud("app", "misma", titular.id(), soles("10"), "Bodega");
        assertEquals(m.transacciones.comprar(s), m.transacciones.comprar(s));
        assertEquals("10.00", utilizado());
        falla("IDEMPOTENCIA_REUTILIZADA", () -> m.transacciones.comprar(
                new Solicitud("app", "misma", titular.id(), soles("11"), "Bodega")));
    }

    @Test
    void tresComprasEnUnMinutoBloqueanLaTarjeta() {
        comprar(titular, "1");
        comprar(titular, "1");
        m.entregarEventos();
        assertEquals(Tarjeta.Estado.ACTIVA, m.tarjetas.consultar(titular.id()).estado());
        comprar(titular, "1");
        m.entregarEventos();
        assertEquals("FRAUDE_VELOCIDAD", m.tarjetas.consultar(titular.id()).motivoBloqueo());
        assertEquals(List.of(Evento.Tipo.TARJETA_BLOQUEADA), m.entregarEventos().stream().map(Evento::tipo).toList());
        assertEquals("TARJETA_NO_ACTIVA", comprar(titular, "1").motivo());
    }

    @Test
    void comprasEspaciadasNoBloquean() {
        for (int i = 0; i < 5; i++) {
            comprar(titular, "1");
            m.entregarEventos();
            m.reloj.avanzar(Duration.ofSeconds(31));
        }
        assertEquals(Tarjeta.Estado.ACTIVA, m.tarjetas.consultar(titular.id()).estado());
    }

    @Test
    void reglasDeAsociacion() {
        Tarjeta deLuis = m.tarjetas.crear(luis.id());
        Contrato libre = m.contratos.crear(ana.id(), soles("500"));
        falla("CLIENTE_DISTINTO", () -> m.tarjetas.asociar(deLuis.id(), libre.id()));
        falla("TARJETA_NO_ASOCIABLE", () -> m.tarjetas.asociar(titular.id(), libre.id()));
        Tarjeta otra = m.tarjetas.crear(ana.id());
        falla("CONTRATO_CON_TITULAR", () -> m.tarjetas.asociar(otra.id(), contrato.id()));
        falla("TITULAR_NO_ACTIVA", () -> m.tarjetas.crearAdicional(otra.id(), luis.id(), null));
        assertEquals("TARJETA_NO_ACTIVA", comprar(otra, "1").motivo());
    }

    @Test
    void clientesUnicosYActualizacionParcial() {
        falla("CLIENTE_DUPLICADO", () -> cliente("11111111"));
        Cliente nuevo = m.clientes.actualizar(ana.id(), null, null, "nueva@example.com", null, null);
        assertEquals("nueva@example.com", nuevo.datos().email());
        assertEquals("Pérez", nuevo.datos().apellidos());
    }

    @Test
    void montosInvalidos() {
        for (String malo : new String[]{"-1", "1.001", "1e5", "", "1,5"}) {
            assertThrows(ReglaDeNegocioException.class, () -> soles(malo), malo);
        }
        falla("MONTO_INVALIDO", () -> comprar(titular, "0"));
        assertEquals("MONEDA_DISTINTA", m.transacciones.comprar(
                new Solicitud("app", "usd", titular.id(), Monto.de("1", Moneda.USD), "Bodega")).motivo());
        assertEquals("PAGO_EXCEDE_DEUDA", m.transacciones.pagar(
                new Solicitud("app", "de-mas", titular.id(), soles("1"), null)).motivo());
    }

    @Test
    void elPanNuncaQuedaEnClaro() {
        String pan = m.kms.descifrar(titular.panCifrado(), "tarjeta:" + titular.id());
        assertTrue(pan.matches("9999\\d{12}"));
        assertTrue(pan.endsWith(titular.ultimos4()));
        assertFalse(m.datos.toString().contains(pan));
        comprar(titular, "123.45");
        m.entregarEventos();
        assertFalse(m.cola.toString().contains("123.45"));
    }
}
