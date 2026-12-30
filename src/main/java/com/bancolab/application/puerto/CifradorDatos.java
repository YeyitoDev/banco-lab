package com.bancolab.application.puerto;

/** Cifrado de campos en reposo. El contexto amarra el texto cifrado a su dueño: no sirve copiado en otro registro. */
public interface CifradorDatos {
    String cifrar(String claro, String contexto);

    String descifrar(String cifrado, String contexto);

    /** HMAC determinista, para buscar o exigir unicidad sin descifrar. */
    String huella(String claro);
}
