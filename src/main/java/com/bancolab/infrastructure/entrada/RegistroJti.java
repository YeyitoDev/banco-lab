package com.bancolab.infrastructure.entrada;

import java.time.Instant;

/** Anti-replay: cada mensaje se acepta una sola vez. */
public interface RegistroJti {
    /** @return false si ya se había visto. */
    boolean registrar(String canal, String jti, Instant expira);
}
