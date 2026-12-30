# Arquitectura de banco-lab

Este documento explica cómo está construido banco-lab: el flujo completo de una operación, los patrones de diseño,
la capa de seguridad (cómo se cifra y descifra cada cosa), los riesgos que tiene hoy, los próximos pasos en
seguridad y cómo se vería la misma arquitectura en AWS, Google Cloud y Azure.

Cada afirmación apunta al archivo donde se puede comprobar. Las rutas son relativas a
`src/main/java/com/bancolab/`, salvo que se indique otra cosa.

> Laboratorio con datos ficticios. Los PAN empiezan con el BIN `999900`, que no pertenece a ninguna marca real.

---

## 1. Visión general

| Pieza | Tecnología | Rol |
|---|---|---|
| API | Java 21, Spring Boot 3.5 (solo web y actuator) | Recibe sobres JWE en `POST /v1/{recurso}/{accion}` |
| Persistencia | MongoDB 8+ en replica set, driver síncrono (sin Spring Data) | Datos de negocio, outbox, claves del KMS, anti-replay |
| Mensajería | Apache Kafka (spring-kafka) | Eventos de transacciones hacia el consumidor de fraude |
| Criptografía | JDK (JCA): RSA-OAEP, ECDH, AES-GCM, AES-CBC + HMAC, ECDSA | JWE/JWS propios sobre primitivas estándar |
| Contrato | `contracts/openapi.yaml` (OpenAPI 3.1) | API First: un test exige que las rutas coincidan con el código |
| Cliente de prueba | `scripts/demo.py` con `jwcrypto` | Demuestra que nuestro JWE es interoperable con una librería JOSE estándar |

Operaciones del negocio: alta y actualización de clientes, contratos con línea de crédito, tarjetas titulares y
adicionales (con tope por compra), compras, pagos, listado de movimientos, bloqueo de tarjetas y rotación de claves.

---

## 2. Arquitectura hexagonal (puertos y adaptadores)

```mermaid
flowchart LR
    subgraph Entrada["Adaptadores de entrada"]
        API["ApiController<br/>HTTP application/jose"]
        GW["PasarelaJwe<br/>descifra, verifica, anti-replay"]
        OPS["Operaciones<br/>ruta → caso de uso"]
        KL["FraudeListener<br/>consumidor Kafka"]
    end
    subgraph Nucleo["Núcleo (sin Spring)"]
        APP["application/<br/>ServicioClientes, Contratos,<br/>Tarjetas, Transacciones, Fraude"]
        DOM["domain/<br/>Cliente, Contrato, Tarjeta,<br/>Transaccion, Monto, PoliticaVelocidad"]
        PORT["application/puerto/<br/>Repositorios, UnidadDeTrabajo,<br/>PublicadorEventos, CifradorDatos"]
    end
    subgraph Salida["Adaptadores de salida"]
        MONGO["infrastructure/mongo/<br/>repositorios, SesionMongo, OutboxMongo"]
        KMS["infrastructure/kms/<br/>Kms, Jwe, Jws, Jwk"]
        RELAY["RelevoOutbox<br/>outbox → Kafka"]
    end
    API --> GW --> OPS --> APP
    KL --> APP
    APP --> DOM
    APP --> PORT
    PORT -.implementa.-> MONGO
    PORT -.implementa.-> KMS
    MONGO --> RELAY
```

**Regla de dependencias:** `domain` no depende de nada; `application` depende de `domain` y de sus propios puertos;
`infrastructure` implementa los puertos y es la única capa que conoce Spring, MongoDB, Kafka y la criptografía.
La única clase que conecta todo es `infrastructure/config/AplicacionConfig.java` (*composition root*).

Por eso los 19 tests de `mvn verify` corren sin MongoDB ni Kafka: `src/test/java/com/bancolab/Mundo.java` implementa los
mismos puertos en memoria. La contracara es que esos tests **no prueban los adaptadores reales**; eso lo cubre la
demo de punta a punta (ver el README).

| Puerto (`application/puerto/`) | Adaptador real | Adaptador de test |
|---|---|---|
| `ClienteRepository`, `TarjetaRepository`, `ContratoRepository`, `TransaccionRepository` | `*RepositoryMongo` | mapas en `Mundo` |
| `UnidadDeTrabajo` | `SesionMongo` (transacción multi-documento) | ejecución directa |
| `PublicadorEventos` | `OutboxMongo` (+ `RelevoOutbox` a Kafka) | lista en memoria |
| `EventosProcesados` | `EventosProcesadosMongo` | conjunto en memoria |
| `CifradorDatos` | `Kms` | `Kms` con almacén en memoria |

---

## 3. Patrones de diseño

| Patrón | Dónde | Qué problema resuelve |
|---|---|---|
| **Hexagonal / Ports & Adapters** | `application/puerto/`, `infrastructure/` | El negocio no conoce Mongo, Kafka ni HTTP; se puede cambiar un adaptador sin tocar reglas |
| **DDD: agregados y value objects** | `domain/` (`Contrato`, `Tarjeta`, `Monto`, `Documento`) | Las reglas viven en el objeto: `Contrato.cargar()` rechaza si no alcanza la línea, `Tarjeta.validarCompra()` revisa estado, vencimiento y tope |
| **Objetos inmutables** | records de `domain/` | Cada cambio devuelve una instancia nueva (`contrato.cargar(monto)`), sin estado compartido mutable |
| **Repository** | `*Repository` + `*RepositoryMongo` | El caso de uso pide y guarda agregados; no arma consultas |
| **Unit of Work** | `UnidadDeTrabajo` → `SesionMongo` | Saldo, transacción y evento se guardan todos o ninguno |
| **Optimistic locking** | `SesionMongo.guardarVersionado()` | Dos compras simultáneas sobre la misma línea: una gana y la otra se reintenta o recibe 409; nunca se pierde una escritura |
| **Idempotency key** | `ServicioTransacciones.procesar()` + índice único `(canal, claveIdempotencia)` | Si el canal reintenta una compra, no se cobra dos veces; si reutiliza la clave con otros datos, se rechaza |
| **Transactional Outbox** | `OutboxMongo` + `RelevoOutbox` | Evita el *dual write*: el evento se guarda en la misma transacción que el negocio y se publica después |
| **Idempotent Consumer** | `ServicioFraude` + `EventosProcesadosMongo` | Kafka entrega *at-least-once*; el id del evento se registra en la misma transacción que el bloqueo |
| **Dead Letter Topic** | `KafkaConfig.manejadorErrores()` | 3 reintentos y luego `tarjetas.eventos.dlt`; un mensaje malo no frena la partición. Los errores criptográficos no se reintentan |
| **Partition key = agregado** | `RelevoOutbox` publica con `clave = tarjetaId` | Orden garantizado por tarjeta dentro de la partición |
| **Gateway / Facade de seguridad** | `PasarelaJwe` | Un solo punto donde se descifra, autentica y valida; los casos de uso reciben datos ya confiables |
| **Command map** | `Operaciones` (mapa ruta → función) | Cada ruta del contrato es una entrada; el test compara el mapa con `openapi.yaml` |
| **View model** | `Operaciones.vista(...)` | Nunca se exponen agregados; el PAN sale enmascarado (`**** **** **** 1234`) |
| **Envelope encryption** | `Kms` | Las claves de trabajo se guardan cifradas con una clave maestra |
| **Blind index** | `docHuella`, `panHuella` (HMAC-SHA256) | Buscar o exigir unicidad sobre datos cifrados sin descifrarlos |
| **Nonce anti-replay con TTL** | `RegistroJtiMongo` + índice TTL | Cada mensaje se acepta una sola vez; MongoDB borra los jti vencidos |
| **Composition root** | `AplicacionConfig`, `KafkaConfig` | Toda la inyección de dependencias en un único lugar; el núcleo no tiene anotaciones de Spring |

---

## 4. Flujo completo de una compra

```mermaid
sequenceDiagram
    autonumber
    participant C as Canal (app)
    participant API as ApiController
    participant GW as PasarelaJwe
    participant K as Kms
    participant S as ServicioTransacciones
    participant M as MongoDB (transacción)
    participant R as RelevoOutbox
    participant KF as Kafka
    participant F as FraudeListener / ServicioFraude

    C->>API: GET /.well-known/jwks.json
    API-->>C: clave pública de transporte + claves de firma
    Note over C: firma claims con ES256 (JWS)<br/>cifra el JWS con la clave del banco (JWE)
    C->>API: POST /v1/transacciones/comprar (application/jose)
    API->>GW: atender(ruta, jwe)
    GW->>K: abrirTransporte(jwe) — ubica la clave por kid
    K-->>GW: JWS en claro
    GW->>GW: verifica firma del canal, iss, aud, op = ruta, iat ±60 s
    GW->>M: registra jti (único por canal)
    GW->>S: comprar(solicitud)
    S->>M: ¿existe la clave de idempotencia?
    S->>M: valida tarjeta y línea, guarda contrato (versión)
    S->>M: inserta transacción
    S->>K: cifra el evento (clave EVENTOS, ctx = tópico)
    S->>M: inserta en outbox
    M-->>S: commit (todo o nada)
    GW->>K: firma la respuesta (clave FIRMA)
    GW-->>API: JWE para la clave pública del canal
    API-->>C: 200 application/jose
    loop cada 500 ms
        R->>M: pendientes del outbox (orden de creación)
        R->>KF: send(tópico, tarjetaId, jwe) y espera ack
        R->>M: marca publicadoEn
    end
    KF->>F: mensaje (at-least-once)
    F->>K: descifra (EVENTOS, ctx = tópico)
    F->>M: transacción: registra evento procesado + cuenta compras en 60 s
    F->>M: si son ≥ 3, bloquea la tarjeta y publica TARJETA_BLOQUEADA en el outbox
```

### Paso a paso

1. **Descubrimiento de claves.** El canal descarga `/.well-known/jwks.json`. Solo contiene la clave pública de
   transporte **activa** (con su `alg` y `enc`) y todas las claves públicas de firma del banco (`Kms.jwks()`).
2. **El canal arma la petición.** Claims `{iss: canal, aud: "banco-lab", op: "/v1/transacciones/comprar", iat, jti, datos}`.
   Los firma con su clave privada ES256 (`kid` = id del canal) y cifra el JWS resultante con la clave pública del banco.
3. **Entrada HTTP.** `ApiController.operar()` lee como máximo 64 KiB y se lo pasa a la pasarela. Solo acepta
   `application/jose`; usa POST incluso para consultas, así ningún dato viaja en la URL.
4. **Descifrado y autenticación** (`PasarelaJwe.atender()`), detallado en la sección 5.2. Cualquier fallo devuelve
   **401 sin cuerpo** y un único mensaje en el log.
5. **Caso de uso** (`ServicioTransacciones.procesar()`), dentro de `UnidadDeTrabajo`:
   - si la clave de idempotencia ya existe con los mismos datos, devuelve la transacción anterior sin volver a cobrar;
   - si la tarjeta no tiene contrato, está bloqueada o vencida, o la compra supera el tope o la línea, la
     transacción se registra como **RECHAZADA** con su motivo (un rechazo también es un resultado de negocio y se publica);
   - si procede, guarda el contrato con su nueva deuda (con control de versión), la transacción y el evento en el outbox.
6. **Commit.** `SesionMongo` usa `withTransaction` con `readConcern: snapshot` y `writeConcern: majority`. Si dos
   peticiones chocan en un índice único, se reintenta una vez; en el reintento el caso de uso encuentra lo que insertó la otra.
7. **Respuesta.** Claims `{iss: "banco-lab", aud: canal, op, iat, jti nuevo, en_respuesta_a: jti de la petición, estado, datos | error}`,
   firmados con la clave FIRMA del banco y cifrados con la clave pública **del canal**. Incluso los errores de negocio
   (404, 409, 422, 500) salen cifrados y firmados.
8. **Relevo.** `RelevoOutbox` corre cada 500 ms, toma hasta 100 pendientes en orden y espera el *ack* de Kafka
   (`acks=all`, productor idempotente) antes de marcar cada uno. Si Kafka falla, se detiene ahí y conserva el orden.
9. **Fraude.** `FraudeListener` descifra el evento y `ServicioFraude` actúa solo ante compras autorizadas. En una
   transacción registra el id del evento (si ya estaba, no hace nada), cuenta las compras autorizadas de esa tarjeta
   en los últimos 60 s y, si son 3 o más, la bloquea con motivo `FRAUDE_VELOCIDAD`. El offset de Kafka se confirma
   después de procesar cada mensaje (`ack-mode: record`).

---

## 5. Capa de seguridad

### 5.1 Inventario de claves (`infrastructure/kms/ClaveKms.java`)

| Uso | Tipo | Algoritmo | Para qué | ¿Rota? |
|---|---|---|---|---|
| `TRANSPORTE` | asimétrica (privada en el banco) | Avanza en la lista `banco.kms.transporte`: `RSA-OAEP-256/A256GCM` → `ECDH-ES+A256KW/A256GCM` → `ECDH-ES+A256KW/A256CBC-HS512` | Descifrar peticiones de los canales | Sí, y cambia de algoritmo |
| `FIRMA` | EC P-256 | ES256 | Firmar las respuestas del banco | Sí |
| `EVENTOS` | simétrica 256 bits | `A256KW/A256GCM` | Cifrar eventos en el outbox y en Kafka | Sí (misma familia de algoritmo) |
| `DATOS` | simétrica 256 bits | `A256KW/A256GCM` | Cifrar PAN y datos personales en MongoDB | Sí (misma familia de algoritmo) |
| `HUELLA` | HMAC 256 bits | HS256 | Índices ciegos para buscar por documento o PAN | **No**: rotarla invalidaría los índices únicos |
| Clave maestra | AES-256 | AES-GCM | Envolver el material de todas las anteriores | **No** (variable de entorno `BANCO_KMS_CLAVE_MAESTRA`) |

Cada canal tiene, además, **dos claves propias** cuyas privadas nunca llegan al banco: una de firma (ES256) y otra de
cifrado (EC P-256 o RSA). El banco solo guarda sus públicas en `.local/canales/*.json`.

### 5.2 Petición: cifrado en el canal y descifrado en el banco

El formato es **anidado**: `JWE( JWS( claims ) )`. La firma dice **quién** lo envió y que nadie lo alteró; el cifrado
oculta el contenido.

**En el canal (`scripts/demo.py`, con jwcrypto):**

1. Arma los claims y los firma con ES256: `base64url(cabecera) . base64url(claims) . firma`.
2. Genera una **CEK** (clave de contenido) aleatoria: 32 bytes para A256GCM, 64 para A256CBC-HS512.
3. Protege la CEK según el `alg` de la clave del banco:
   - `RSA-OAEP-256`: cifra la CEK con la pública RSA-3072 del banco (OAEP con SHA-256 y MGF1-SHA256);
   - `ECDH-ES+A256KW`: genera un par EC **efímero**, hace ECDH contra la pública del banco, deriva una clave de
     256 bits con Concat KDF (RFC 7518 §4.6.2) y envuelve la CEK con AES Key Wrap. La pública efímera viaja en la cabecera `epk`.
4. Cifra el JWS con la CEK. La cabecera protegida, en base64url, es el **AAD**: alterar `alg`, `kid` o `epk` invalida el tag.
   - `A256GCM`: IV de 12 bytes, tag de 16 bytes;
   - `A256CBC-HS512`: la CEK se parte en 32 bytes para HMAC-SHA512 y 32 para AES-CBC; tag = HMAC truncado a 32 bytes (*encrypt-then-MAC*).
5. Resultado compacto: `cabecera . CEK cifrada . IV . texto cifrado . tag`.

**En el banco (`PasarelaJwe.atender()` → `Kms.abrirTransporte()` → `Jwe.descifrar()`):**

1. Rechaza si el cuerpo está vacío o supera 64 KiB.
2. Lee el `kid` de la cabecera **sin confiar en ella**: solo sirve para ubicar la clave. Si el kid no existe o no
   es de transporte, rechaza. Una clave **retirada** sigue sirviendo para descifrar (ver riesgos).
3. **El algoritmo lo impone la clave, no el mensaje**: si la cabecera declara otro `alg` o `enc`, se rechaza. Así se
   evita la *algorithm confusion* (por ejemplo, forzar un algoritmo más débil).
4. Rechaza cabeceras desconocidas, incluidas `zip` (compresión, vector de ataques tipo CRIME) y `crit`.
5. Si es ECDH, valida que el punto `epk` esté **en la curva** P-256 antes de usarlo (`Jwk.exigirEnCurva`); sin esa
   validación, un *invalid curve attack* podría extraer la clave privada.
6. Recupera la CEK, verifica longitudes de CEK, IV y tag, y descifra:
   - GCM: el JDK verifica el tag;
   - CBC-HMAC: compara el tag en **tiempo constante** (`MessageDigest.isEqual`) **antes** de descifrar, así no hay *padding oracle*.
7. Del JWS interno toma el `kid` y busca el canal; verifica la firma ES256 con la pública de ese canal y rechaza
   cualquier `alg` distinto de ES256 o una cabecera `crit`.
8. Valida los claims (`PasarelaJwe.validar()`):
   - `iss` = id del canal que firmó; `aud` = `banco-lab`;
   - `op` = **la ruta HTTP real**: un mensaje capturado no sirve para otra operación;
   - `iat` dentro de ±60 s;
   - `jti` de 16 a 64 caracteres, **registrado una sola vez por canal** (índice único en MongoDB, con TTL de 2 minutos).
9. El JSON se parsea en modo estricto: claves duplicadas o contenido sobrante después del objeto se rechazan
   (evita que dos parsers interpreten distinto el mismo mensaje).
10. Cualquier fallo de los pasos 1 a 8 produce `CriptoException`, con un **mensaje único a propósito**, y una respuesta 401 sin
    cuerpo: el atacante no puede saber en qué paso falló.

### 5.3 Respuesta: del banco al canal

`PasarelaJwe.responder()` firma los claims con la clave `FIRMA` activa (ES256) y los cifra con la clave pública del
canal, usando el algoritmo que declara su archivo de configuración. El canal:

1. descifra con su privada;
2. verifica la firma del banco con la clave del JWKS que indica el `kid` (las de firma retiradas siguen publicadas
   para validar respuestas anteriores);
3. comprueba `aud` = él mismo y `en_respuesta_a` = el `jti` que envió, para que no le cuelen la respuesta a otra petición.

### 5.4 Eventos en el outbox y en Kafka

`CodificadorEventos` cifra cada evento con la clave `EVENTOS` (A256KW + A256GCM) y pone en la cabecera protegida
`ctx = "topico:tarjetas.eventos"`. Al descifrar se exige el mismo contexto: un mensaje copiado a otro tópico no se
acepta. En claro quedan solo la key de Kafka (`tarjetaId`, un UUID) y los metadatos del outbox (tópico, fechas).

### 5.5 Datos en MongoDB

| Colección | Cifrado | En claro (y por qué) |
|---|---|---|
| `clientes` | `sobre`: JWE con documento, nombres, email, teléfono y dirección; `ctx = "cliente:{id}"` | `_id`, `docHuella` (HMAC del documento para unicidad y búsqueda), `version` |
| `tarjetas` | `panCifrado`: JWE del PAN; `ctx = "tarjeta:{id}"` | `panHuella`, `ultimos4`, vencimiento, estado, ids, tope |
| `transacciones`, `contratos` | — | Montos, estados, comercio e ids: se consultan y se operan |
| `outbox` | `jwe` del evento | tópico, clave, fechas |
| `kms_claves` | `material`: privada o secreta envuelta con la clave maestra | kid, uso, estado, algoritmo, JWK pública |

El **contexto amarrado** (`ctx`) impide un ataque de *cortar y pegar*: alguien con acceso de escritura a la base no
puede copiar el `sobre` de un cliente en el registro de otro, porque el contexto autenticado no coincide.

El PAN nunca sale del backend en claro: se genera, se cifra y el API devuelve solo `**** **** **** 1234` (hay un test
que lo comprueba: `NegocioTest.elPanNuncaQuedaEnClaro`).

### 5.6 KMS local (`infrastructure/kms/Kms.java`)

- **Envelope encryption.** El material de cada clave se cifra con AES-256-GCM usando la clave maestra y un IV
  aleatorio. El AAD es `kid|uso|algoritmo`, así que no se puede cambiar el uso o el algoritmo de una clave guardada
  ni intercambiar material entre registros.
- **Rotación** (`POST /v1/kms/rotar`, solo para canales con `administrador: true`). En una transacción retira la
  activa e inserta la nueva. Un índice único parcial (`uso` donde `estado = ACTIVA`) garantiza **una sola clave
  activa por uso**, aunque dos instancias roten a la vez.
- **Las claves retiradas descifran lo antiguo**: cada JWE lleva su `kid`, así que no hace falta re-cifrar nada para rotar.
- **Caché** de 30 s en memoria. Si llega un `kid` desconocido, relee como máximo una vez por segundo (pudo rotar otra instancia).
- **Algoritmos dinámicos.** La política de transporte es configuración: agregar un algoritmo a la lista no requiere cambiar código.

---

## 6. Riesgos y problemas conocidos

Ordenados de mayor a menor impacto. Son decisiones de laboratorio o límites conscientes, no errores ocultos; aun así,
**ninguno es aceptable en producción**.

| # | Riesgo | Por qué importa | Dónde |
|---|---|---|---|
| 1 | **No existe identidad de usuario final.** Se autentica al *canal* (la app), no a la persona; cualquier canal válido puede consultar o bloquear cualquier `clienteId` o `tarjetaId` | Si un canal se compromete o tiene un bug, hay acceso horizontal a todos los clientes (BOLA/IDOR, el riesgo n.º 1 de OWASP API Top 10) | `Operaciones`: ninguna regla de propiedad |
| 2 | **Clave maestra en variable de entorno, sin rotación ni respaldo** | Quien lea el entorno del proceso o un volcado de memoria obtiene todas las claves; si se pierde, los datos son irrecuperables | `AplicacionConfig.kms()` |
| 3 | **Claves privadas en el heap de la JVM** | Un *heap dump* o una vulnerabilidad de lectura de memoria las expone; un KMS o HSM real nunca las entrega | `Kms.Foto` |
| 4 | **Las claves retiradas descifran para siempre** y no hay re-cifrado ni destrucción | Una clave de transporte o de datos filtrada sigue siendo útil indefinidamente | `Kms.porKid()` no mira el estado |
| 5 | **Sin *forward secrecy*** | La clave del banco es estática (RSA-OAEP o el lado receptor de ECDH-ES): si se filtra, se puede descifrar todo el tráfico grabado anteriormente | diseño JWE |
| 6 | **`HUELLA` no rota y el espacio de documentos es chico** | Un DNI tiene 10⁸ valores posibles: con la clave HMAC filtrada, se recuperan todos por fuerza bruta en minutos | `Kms.huella()` |
| 7 | **Infraestructura sin TLS ni autenticación**: MongoDB sin usuario, Kafka en PLAINTEXT, tópicos con réplica 1, HTTP sin TLS | Los payloads van cifrados, pero los metadatos (montos, comercios, ids) viajan y se guardan en claro, y cualquiera en la red puede escribir en Kafka o en Mongo | `application.yml`, `KafkaConfig` |
| 8 | **Costo de CPU antes de autenticar** | Cada petición, aunque sea basura, obliga a un descifrado RSA-3072 o ECDH más una verificación ECDSA; no hay rate limiting: es un vector de DoS | `PasarelaJwe.atender()` |
| 9 | **Canales en archivos estáticos** | Para agregar, revocar o rotar las claves de un canal hay que reiniciar; no existe revocación inmediata | `Canales.leer()` |
| 10 | **Formato JWE implementado a mano** | Los algoritmos son del JDK y hay pruebas de interoperabilidad con jwcrypto, pero el formato no tiene auditoría externa; en producción va una librería probada (Nimbus JOSE + JWT) | `Jwe`, `Jws` |
| 11 | **El fraude es detectivo, no preventivo** | El bloqueo es asíncrono: entre la tercera compra y el bloqueo pueden autorizarse más compras (en la demo tarda menos de 1 s, pero no hay garantía) | `ServicioFraude` |
| 12 | **Relevo del outbox para una sola instancia** | Con dos instancias, el mismo evento puede publicarse dos veces o fuera de orden; el consumidor tolera duplicados, pero no el desorden | `RelevoOutbox` |
| 13 | **Sin auditoría ni observabilidad de seguridad** | Los rechazos 401 solo dejan una línea `WARNING`; no hay registro de quién rotó qué clave ni alertas ante picos de rechazos | `PasarelaJwe`, `Operaciones` |
| 14 | **Reloj de confianza** | La ventana de ±60 s y el TTL de los jti dependen de que el banco y los canales tengan la hora sincronizada | `PasarelaJwe.validar()` |
| 15 | **Errores de Kafka sin reproceso** | Lo que cae en `tarjetas.eventos.dlt` se queda ahí; un evento de fraude perdido equivale a una tarjeta sin bloquear | `KafkaConfig` |

---

## 7. Próximos pasos en seguridad

**Prioridad 1: antes de cualquier dato real**

1. **KMS o HSM real.** Las claves privadas de transporte y firma, y la HMAC, pasan a ser no exportables. El banco llama a
   `Decrypt`, `Sign` o `GenerateMac` y nunca ve el material. Para datos se usa *envelope encryption* con data keys
   (`GenerateDataKey`) y la clave maestra desaparece del entorno.
2. **Identidad del usuario final.** OAuth 2.1 / OpenID Connect con tokens *sender-constrained* (DPoP o mTLS), más
   reglas de propiedad en cada caso de uso: un cliente solo ve sus tarjetas y contratos.
3. **TLS en todo**: TLS 1.3 o mTLS entre canal y API (además del JWE, no en su lugar), TLS + SCRAM o mTLS en Kafka,
   TLS + usuarios con mínimo privilegio en MongoDB, y ACLs por tópico.
4. **Reemplazar el JWE propio por Nimbus JOSE + JWT** y conservar los tests actuales como pruebas de regresión.

**Prioridad 2: endurecimiento**

5. **Ciclo de vida de claves**: estados `ACTIVA → RETIRADA → DESTRUIDA`, con fecha de expiración para descifrar;
   re-cifrado en segundo plano de los datos con claves viejas; rotación programada.
6. **Índice ciego más robusto**: HMAC con clave versionada, que permita re-indexar al rotarla, y normalización del documento.
7. **Rate limiting y WAF delante del API**, con límite por IP antes de descifrar y por canal después de autenticar.
8. **Registro de canales en una base o un servicio**, con revocación inmediata y rotación de las claves de canal sin reinicio.
9. **Auditoría inmutable**: quién rotó claves, bloqueos y rechazos criptográficos por canal, con alertas.
10. **Fraude preventivo**: evaluar la velocidad dentro de la misma transacción de la compra (o con un contador atómico),
    y conservar el consumidor asíncrono para reglas más costosas.

**Prioridad 3: operación**

11. **Relevo multi-instancia**: Change Streams de MongoDB o Debezium (CDC), o *leasing* de lotes del outbox.
12. **Reproceso de la DLT** con alertas y conservación del orden por tarjeta.
13. **Análisis en el pipeline**: SAST, análisis de dependencias, escaneo de secretos y DAST contra el contrato OpenAPI.
14. **Alcance PCI DSS**: tokenizar el PAN (que lo guarde una bóveda o un proveedor) para sacar el resto del sistema del alcance.

---

## 8. La misma arquitectura en AWS, Google Cloud y Azure

### 8.1 Equivalencias por componente

| Componente de banco-lab | AWS | Google Cloud | Azure |
|---|---|---|---|
| Backend Spring Boot | ECS Fargate o EKS | Cloud Run o GKE | Azure Container Apps o AKS |
| Entrada HTTP, WAF y rate limiting | API Gateway + AWS WAF (o ALB + WAF) | API Gateway o Apigee + Cloud Armor | API Management + Front Door con WAF |
| mTLS con los canales | API Gateway mTLS o ALB mTLS | Certificate Manager + balanceador con mTLS | API Management / Application Gateway con mTLS |
| KMS local (`Kms`) | AWS KMS; CloudHSM si se exige un HSM dedicado | Cloud KMS; Cloud HSM | Azure Key Vault; Managed HSM |
| Clave maestra (env var) | Desaparece: la protege KMS | Desaparece: la protege Cloud KMS | Desaparece: la protege Key Vault |
| Secretos (URIs, credenciales) | Secrets Manager | Secret Manager | Key Vault (secrets) |
| PAN / criptografía de pagos | AWS Payment Cryptography | — (HSM de terceros o Cloud HSM) | Azure Payment HSM |
| MongoDB en replica set | MongoDB Atlas en AWS; Amazon DocumentDB¹ | MongoDB Atlas en GCP | MongoDB Atlas en Azure; Azure Cosmos DB for MongoDB (vCore)¹ |
| Kafka | Amazon MSK | Google Cloud Managed Service for Apache Kafka | Azure Event Hubs (protocolo Kafka) |
| Relevo del outbox | Debezium en MSK Connect o change streams | Debezium en Kafka Connect o change streams | Debezium o change streams |
| Dead letter topic | Tópico `.dlt` en MSK | Tópico `.dlt` en el Kafka administrado | Event Hub `.dlt` |
| Identidad de los workloads (sin credenciales fijas) | IAM roles (task roles o IRSA) | Workload Identity | Managed Identity |
| Red privada | VPC con subredes privadas + PrivateLink | VPC + Private Service Connect | VNet + Private Endpoints |
| Logs, métricas y trazas | CloudWatch + X-Ray (u OpenTelemetry) | Cloud Logging, Cloud Monitoring y Cloud Trace | Azure Monitor + Application Insights |
| Auditoría de uso de claves | CloudTrail (registra cada llamada a KMS) | Cloud Audit Logs | Azure Monitor / registros de diagnóstico de Key Vault |
| Identidad del usuario final | Amazon Cognito | Identity Platform | Microsoft Entra External ID |

¹ DocumentDB y Cosmos DB for MongoDB son **compatibles** con la API de MongoDB, no son MongoDB. Antes de elegirlos
hay que probar las transacciones multi-documento, los índices TTL y los índices únicos parciales que usa
`EsquemaMongo`. MongoDB Atlas, disponible en los tres proveedores, es la opción sin sorpresas.

### 8.2 Cómo se traduce el KMS local a un KMS administrado

| Operación de `Kms.java` | Hoy (local) | Con un KMS administrado |
|---|---|---|
| `abrirTransporte` con RSA-OAEP-256 | Descifra con la privada RSA en memoria | Descifrado asimétrico RSA-OAEP-SHA256 dentro del KMS (`Decrypt` en AWS, `AsymmetricDecrypt` en GCP, `decrypt`/`unwrapKey` en Key Vault) |
| `abrirTransporte` con ECDH-ES | ECDH con la privada EC en memoria | AWS KMS lo ofrece (`DeriveSharedSecret`); en GCP y Azure no lo verifiqué. Si falta, la política de transporte puede quedarse en RSA-OAEP-256, que ya está soportado |
| `firmar` (ES256) | ECDSA P-256 en memoria | `Sign` con ECDSA P-256 / SHA-256. El KMS devuelve la firma en DER y JWS exige el formato R‖S (P1363), así que hay que convertirla |
| `cifrar` / `descifrar` (DATOS, EVENTOS) | A256KW con una clave secreta en memoria | *Envelope encryption*: `GenerateDataKey` por registro o por lote, se guarda la data key cifrada junto al dato y el contexto (`cliente:{id}`, `topico:...`) va como *encryption context* o AAD |
| `huella` (HMAC-SHA256) | HMAC en memoria | `GenerateMac` en AWS KMS; *MAC signing* en Cloud KMS; en Key Vault hay que verificar el soporte de HMAC (una alternativa es Managed HSM) |
| `rotar` | Nueva clave, la anterior queda retirada | Rotación automática o manual de versiones de clave; el `kid` pasa a ser el id de la versión (ARN o nombre de recurso) |
| Clave maestra | Variable de entorno | No existe: la jerarquía de claves vive en el HSM del proveedor |

### 8.3 Diagrama de referencia (ejemplo en AWS)

```mermaid
flowchart LR
    CANAL["Canal<br/>(app / web)"] -->|"HTTPS + mTLS<br/>JWE(JWS)"| WAF["AWS WAF<br/>+ API Gateway"]
    WAF --> ECS["ECS Fargate<br/>banco-lab<br/>(subred privada)"]
    ECS -->|"Decrypt / Sign /<br/>GenerateDataKey / GenerateMac"| KMS["AWS KMS<br/>(claves no exportables)"]
    ECS -->|"TLS + IAM"| DB["MongoDB Atlas<br/>(PrivateLink)"]
    DB -->|"change streams /<br/>Debezium"| MSK["Amazon MSK<br/>tarjetas.eventos + .dlt"]
    MSK --> FRAUDE["Consumidor de fraude<br/>(ECS)"]
    FRAUDE --> DB
    ECS --> CW["CloudWatch / X-Ray"]
    KMS --> CT["CloudTrail<br/>(auditoría de claves)"]
```

En Google Cloud el diagrama es el mismo cambiando WAF + API Gateway por Cloud Armor + API Gateway o Apigee, ECS por
Cloud Run, AWS KMS por Cloud KMS, MSK por Managed Service for Apache Kafka y CloudTrail por Cloud Audit Logs. En Azure:
Front Door + API Management, Container Apps, Key Vault o Managed HSM, Event Hubs (Kafka) y Azure Monitor.

**Qué no cambia al pasar a la nube:** el dominio, los casos de uso y los puertos. Solo se reemplazan adaptadores (`Kms`
por un cliente del KMS administrado, `RelevoOutbox` por CDC). Ese es el beneficio concreto de la arquitectura hexagonal.
