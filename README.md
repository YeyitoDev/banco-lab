# banco-lab

Backend de tarjetas de crédito para practicar DDD, arquitectura hexagonal, API First y eventos.
Java 21 · Spring Boot 3.5 · Kafka · MongoDB · JWE en todas las operaciones de negocio.

> Laboratorio con datos ficticios. No usar con tarjetas ni clientes reales.

**Documentación detallada:** [docs/ARQUITECTURA.md](docs/ARQUITECTURA.md) explica el flujo completo, los patrones de diseño,
la capa de seguridad (cifrado y descifrado paso a paso), los riesgos conocidos, los próximos pasos en seguridad
y la equivalencia de esta arquitectura en AWS, Google Cloud y Azure.

## Correr

Requisitos (Mac, sin Docker):

```bash
brew install openjdk@21 maven kafka
brew tap mongodb/brew
brew trust --formula mongodb/brew/mongodb-community mongodb/brew/mongodb-database-tools  # Homebrew exige confiar en taps de terceros
brew install mongodb-community
export JAVA_HOME="$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home"
python3 -m venv .local/venv && .local/venv/bin/pip install -r scripts/requirements.txt
.local/venv/bin/python scripts/demo.py init    # claves de canales y clave maestra
```

Infraestructura:

```bash
brew services start kafka
mkdir -p .local/mongo && mongod --replSet rs0 --dbpath .local/mongo --bind_ip localhost   # terminal aparte
mongosh --eval 'rs.initiate({_id:"rs0",members:[{_id:0,host:"localhost:27017"}]})'         # solo la primera vez
```

MongoDB necesita replica set porque sin él no hay transacciones. Con Docker: `docker compose up -d --wait`.

Backend y demo:

```bash
mvn verify
source .local/env && mvn spring-boot:run
.local/venv/bin/python scripts/demo.py         # otra terminal
```

Solo el API, sin Mongo ni Kafka:

```bash
mvn test-compile exec:java -Dexec.classpathScope=test -Dexec.mainClass=com.bancolab.ServidorEnMemoria
```

## Verificado de punta a punta

Probado el 30 de diciembre de 2026 en una Mac (Apple Silicon, macOS 26), sin Docker, con servicios reales:

| Componente | Versión |
|---|---|
| Java | OpenJDK 21.0.13 (Homebrew) |
| Maven | 3.10.3 |
| MongoDB | 9.0.9, replica set `rs0` de un nodo |
| Kafka | 4.4.0 en modo KRaft (Homebrew) |
| Python (demo) | 3.13 con jwcrypto |

Resultados:

- `mvn verify`: 19 tests en verde. Usan adaptadores en memoria; **no** prueban MongoDB ni Kafka.
- `scripts/demo.py` contra el backend con MongoDB y Kafka reales: **"Flujo completo OK"**. Recorre clientes, contrato,
  titular y adicional, compra, rechazo por tope, pago, rotación de claves de transporte y datos, y bloqueo por fraude
  (la tercera compra en 60 s bloquea la tarjeta a través de Kafka).
- La demo se repitió después de **reiniciar el backend**, con claves ya rotadas: los datos de la primera corrida, cifrados con
  claves retiradas, se siguen descifrando.
- Revisado directamente en MongoDB: el PAN, los datos personales y el outbox se guardan como JWE.
- Revisado directamente en Kafka: el tópico `tarjetas.eventos` tiene 3 particiones, los mensajes van cifrados con la tarjeta como key
  y el grupo `fraude` queda sin retraso (lag 0).

Lo que estas pruebas **no** cubren: varias instancias del backend, fallos de red o de Kafka a mitad del flujo y
carga concurrente. Faltan pruebas de integración automatizadas (por ejemplo, con Testcontainers).

## Estructura

```
contracts/openapi.yaml      el contrato; un test exige que coincida con el código
domain/                     Cliente, Contrato, Tarjeta, Transaccion, Evento. Java puro
application/                casos de uso
application/puerto/         interfaces que el núcleo necesita
infrastructure/entrada/     HTTP y pasarela JWE
infrastructure/mensajeria/  relevo a Kafka y consumidor de fraude
infrastructure/mongo/       repositorios, transacciones y outbox
infrastructure/kms/         KMS local, JWE, JWS
```

## Recorrido de una compra

1. El canal firma la petición (JWS) y la cifra con la clave pública del banco (JWE).
2. `PasarelaJwe` descifra, verifica firma, ruta, vigencia y que no sea repetida.
3. `ServicioTransacciones` guarda, en una sola transacción de MongoDB: saldo, transacción y evento (outbox).
4. `RelevoOutbox` publica el evento cifrado en `tarjetas.eventos`, con la tarjeta como key.
5. `FraudeListener` lo consume. A la tercera compra en 60 s bloquea la tarjeta. Si el evento llega dos veces, lo ignora.

## Cifrado

| Qué | Cómo |
|---|---|
| Peticiones y respuestas | JWE + firma ES256 |
| Mensajes de Kafka y outbox | JWE amarrado al tópico |
| PAN y datos personales en MongoDB | JWE amarrado a su registro |
| Claves del KMS | AES-256-GCM con la clave maestra |

**Dinámico:** cada clave define su algoritmo. `/v1/kms/rotar` pasa al siguiente de `banco.kms.transporte`
y las claves retiradas siguen descifrando lo antiguo.

**El formato JWE es propio; los algoritmos no.** Se usan RSA-OAEP, ECDH-ES, AES-GCM y AES-CBC-HMAC del JDK.
Inventar un cifrado sería el punto más débil del sistema. En producción: un KMS/HSM real y Nimbus JOSE.

Viajan en claro solo `/.well-known/jwks.json` (claves públicas), `/actuator/health` y los errores del propio
servidor HTTP, como un 415. Un sobre que no se puede autenticar recibe 401 sin cuerpo.

En MongoDB quedan sin cifrar ids, montos, estados y comercio, porque se consultan y se operan.

## Límites conocidos

- Corre una sola instancia: con varias, el relevo del outbox puede publicar repetido o desordenado.
- La clave maestra está en una variable de entorno y no rota. Si se pierde, los datos no se recuperan.
- Falta TLS, que en producción va además del JWE.
- Los eventos que fallan van a `tarjetas.eventos.dlt`; no hay reproceso automático.
