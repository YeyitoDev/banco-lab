package com.bancolab.infrastructure.kms;

import java.util.List;

public interface AlmacenClaves {
    List<ClaveKms> todas();

    /** Atómico: inserta la nueva activa y retira la anterior (null si es la primera). Lanza ConflictoException si otro ganó. */
    void activar(ClaveKms nueva, ClaveKms anterior);
}
