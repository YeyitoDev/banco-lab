package com.bancolab.application;

public class NoEncontradoException extends RuntimeException {
    public NoEncontradoException(String recurso) {
        super(recurso + " no existe");
    }
}
