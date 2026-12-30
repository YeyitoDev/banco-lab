#!/usr/bin/env python3
"""Cliente del banco. Usa jwcrypto (librería estándar JOSE) para probar que nuestro JWE interopera.

  python3 scripts/demo.py init    crea claves de los canales y la clave maestra en .local/
  python3 scripts/demo.py         recorre el flujo completo contra http://localhost:8080
"""
import json, os, secrets, sys, time, urllib.error, urllib.request, uuid, base64
from pathlib import Path
from jwcrypto import jwe, jwk, jws

URL = os.environ.get("BANCO_URL", "http://localhost:8080")
LOCAL = Path(__file__).resolve().parent.parent / ".local"


def guardar(ruta, texto):
    ruta.parent.mkdir(parents=True, exist_ok=True)
    with os.fdopen(os.open(ruta, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w") as f:
        f.write(texto)


def init():
    if (LOCAL / "env").exists():
        sys.exit("Ya existe .local/env; no se sobrescribe porque dejaría ilegibles los datos guardados.")
    for canal, admin in (("app", False), ("operaciones", True)):
        firma = jwk.JWK.generate(kty="EC", crv="P-256", kid=canal, use="sig")
        cifrado = jwk.JWK.generate(kty="EC", crv="P-256", kid=f"{canal}-1", use="enc", alg="ECDH-ES+A256KW")
        publica = cifrado.export_public(as_dict=True) | {"enc": "A256GCM"}
        guardar(LOCAL / "canales" / f"{canal}.json", json.dumps({"id": canal, "administrador": admin,
                "firma": firma.export_public(as_dict=True), "cifrado": publica}, indent=2))
        guardar(LOCAL / "privadas" / f"{canal}.json", json.dumps({"firma": firma.export(as_dict=True),
                "cifrado": cifrado.export(as_dict=True)}))
    guardar(LOCAL / "env", f"export BANCO_KMS_CLAVE_MAESTRA='{base64.b64encode(secrets.token_bytes(32)).decode()}'\n")
    print("Listo. Ejecuta: source .local/env")


class Banco:
    def __init__(self, canal):
        self.canal = canal
        privadas = json.loads((LOCAL / "privadas" / f"{canal}.json").read_text())
        self.firma, self.cifrado = jwk.JWK(**privadas["firma"]), jwk.JWK(**privadas["cifrado"])

    def __call__(self, op, **datos):
        with urllib.request.urlopen(f"{URL}/.well-known/jwks.json") as r:
            claves = json.load(r)["keys"]
        destino = next(k for k in claves if k["use"] == "enc")
        jti = str(uuid.uuid4())
        firmado = jws.JWS(json.dumps({"iss": self.canal, "aud": "banco-lab", "op": f"/v1/{op}",
                                      "iat": int(time.time()), "jti": jti, "datos": datos}).encode())
        firmado.add_signature(self.firma, None, json.dumps({"alg": "ES256", "kid": self.canal}))
        sobre = jwe.JWE(firmado.serialize(compact=True).encode(),
                        json.dumps({"alg": destino["alg"], "enc": destino["enc"], "kid": destino["kid"], "cty": "JWT"}))
        sobre.add_recipient(jwk.JWK(**{k: v for k, v in destino.items() if k != "enc"}))
        peticion = urllib.request.Request(f"{URL}/v1/{op}", sobre.serialize(compact=True).encode(),
                                          {"Content-Type": "application/jose"})
        try:
            with urllib.request.urlopen(peticion) as r:
                cuerpo = r.read()
        except urllib.error.HTTPError as e:
            cuerpo = e.read()
            if not cuerpo or e.headers.get_content_type() != "application/jose":
                sys.exit(f"{op}: HTTP {e.code} sin respuesta cifrada")
        abierto = jwe.JWE()
        abierto.deserialize(cuerpo.decode(), self.cifrado)
        respuesta = jws.JWS()
        respuesta.deserialize(abierto.payload.decode())
        kid = respuesta.jose_header["kid"]
        respuesta.verify(jwk.JWK(**next(k for k in claves if k["kid"] == kid and k["use"] == "sig")))
        claims = json.loads(respuesta.payload)
        assert claims["en_respuesta_a"] == jti and claims["aud"] == self.canal
        resultado = claims.get("datos", claims.get("error"))
        print(f"\n{claims['estado']} {op}  [{destino['alg']}/{destino['enc']}]\n{json.dumps(resultado, ensure_ascii=False)}")
        return resultado


def demo():
    app, operaciones = Banco("app"), Banco("operaciones")
    dni = lambda: str(secrets.randbelow(90_000_000) + 10_000_000)
    persona = dict(tipoDocumento="DNI", email="demo@example.com", telefono="999999999", direccion="Lima")
    ana = app("clientes/crear", numeroDocumento=dni(), nombres="Ana", apellidos="Pérez", **persona)["clienteId"]
    luis = app("clientes/crear", numeroDocumento=dni(), nombres="Luis", apellidos="Pérez", **persona)["clienteId"]
    app("clientes/actualizar", clienteId=ana, direccion="Surquillo, Lima")
    contrato = app("contratos/crear", clienteId=ana, lineaCredito="1000.00", moneda="PEN")["contratoId"]
    titular = app("tarjetas/crear", clienteId=ana)["tarjetaId"]
    app("tarjetas/asociar-contrato", tarjetaId=titular, contratoId=contrato)
    adicional = app("tarjetas/crear-adicional", tarjetaTitularId=titular, clienteId=luis, topePorCompra="200.00")["tarjetaId"]

    def comprar(tarjeta, monto):
        return app("transacciones/comprar", claveIdempotencia=str(uuid.uuid4()), tarjetaId=tarjeta, monto=monto,
                   moneda="PEN", comercio="Bodega Demo")

    comprar(titular, "150.90")
    assert comprar(adicional, "200.01")["motivo"] == "SUPERA_TOPE"
    app("transacciones/pagar", claveIdempotencia=str(uuid.uuid4()), tarjetaId=titular, monto="50.90", moneda="PEN")
    assert app("contratos/consultar", contratoId=contrato)["utilizado"] == "100.00"

    print("\n--- Rotación: cambia la clave y también el algoritmo ---")
    operaciones("kms/rotar", uso="TRANSPORTE")
    operaciones("kms/rotar", uso="DATOS")
    app("clientes/consultar", clienteId=ana)

    print("\n--- Fraude: tres compras en un minuto; el consumidor de Kafka bloquea ---")
    comprar(titular, "1.00")
    comprar(titular, "1.00")
    for _ in range(20):
        estado = app("tarjetas/consultar", tarjetaId=titular)
        if estado["estado"] == "BLOQUEADA":
            break
        time.sleep(1)
    assert estado["estado"] == "BLOQUEADA", "El evento no llegó: revisa Kafka"
    assert comprar(titular, "1.00")["motivo"] == "TARJETA_NO_ACTIVA"
    app("transacciones/listar", tarjetaId=titular)
    print("\nFlujo completo OK")


if __name__ == "__main__":
    init() if sys.argv[1:] == ["init"] else demo()
