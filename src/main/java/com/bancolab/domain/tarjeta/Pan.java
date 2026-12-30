package com.bancolab.domain.tarjeta;

import java.security.SecureRandom;

/** Genera números ficticios: el prefijo 9999 no pertenece a ninguna marca real de tarjetas. */
public final class Pan {
    private static final String BIN = "999900";

    private Pan() {}

    public static String generar(SecureRandom azar) {
        StringBuilder pan = new StringBuilder(BIN);
        while (pan.length() < 15) {
            pan.append(azar.nextInt(10));
        }
        return pan.append(digitoLuhn(pan)).toString();
    }

    static int digitoLuhn(CharSequence sinDigito) {
        int suma = 0;
        for (int i = 0; i < sinDigito.length(); i++) {
            int n = sinDigito.charAt(sinDigito.length() - 1 - i) - '0';
            if (i % 2 == 0) {
                n *= 2;
                if (n > 9) {
                    n -= 9;
                }
            }
            suma += n;
        }
        return (10 - suma % 10) % 10;
    }
}
