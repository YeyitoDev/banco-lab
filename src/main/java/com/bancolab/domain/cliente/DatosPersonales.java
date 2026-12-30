package com.bancolab.domain.cliente;

import com.bancolab.domain.comun.ReglaDeNegocioException;
import com.bancolab.domain.comun.Validar;

public record DatosPersonales(String nombres, String apellidos, String email, String telefono, String direccion) {
    public DatosPersonales {
        nombres = Validar.texto(nombres, "nombres", 80);
        apellidos = Validar.texto(apellidos, "apellidos", 80);
        email = Validar.texto(email, "email", 120);
        telefono = Validar.texto(telefono, "telefono", 16);
        direccion = Validar.texto(direccion, "direccion", 200);
        if (!email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw new ReglaDeNegocioException("DATO_INVALIDO", "email inválido");
        }
        if (!telefono.matches("\\+?\\d{7,15}")) {
            throw new ReglaDeNegocioException("DATO_INVALIDO", "telefono inválido");
        }
    }

    /** Actualización parcial: null significa "sin cambio". */
    public DatosPersonales con(String nombres, String apellidos, String email, String telefono, String direccion) {
        return new DatosPersonales(
                nombres == null ? this.nombres : nombres,
                apellidos == null ? this.apellidos : apellidos,
                email == null ? this.email : email,
                telefono == null ? this.telefono : telefono,
                direccion == null ? this.direccion : direccion);
    }

    @Override
    public String toString() {
        return "DatosPersonales[***]";
    }
}
