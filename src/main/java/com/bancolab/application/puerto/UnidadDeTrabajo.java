package com.bancolab.application.puerto;

import java.util.function.Supplier;

/** Todo o nada. El trabajo puede ejecutarse más de una vez, así que no debe tener efectos externos. */
public interface UnidadDeTrabajo {
    <T> T ejecutar(Supplier<T> trabajo);
}
