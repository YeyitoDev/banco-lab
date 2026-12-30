package com.bancolab.domain.cliente;

import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.domain.comun.Validar;
import java.util.Locale;

public record Documento(Tipo tipo, String numero) {
    public enum Tipo { DNI, CE, PASAPORTE }

    public Documento {
        Validar.presente(tipo, "tipoDocumento");
        numero = Validar.texto(numero, "numeroDocumento", 12).toUpperCase(Locale.ROOT);
        String patron = tipo == Tipo.DNI ? "\\d{8}" : "[A-Z0-9]{6,12}";
        if (!numero.matches(patron)) {
            throw new ReglaDeNegocioException("DOCUMENTO_INVALIDO", "Número de documento inválido");
        }
    }

    @Override
    public String toString() {
        return "Documento[" + tipo + "]"; // sin el número: evita filtrarlo en logs
    }
}
