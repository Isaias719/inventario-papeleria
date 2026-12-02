import os
import sys
import tempfile

# Base de datos temporal, antes de importar la app
_dir = tempfile.mkdtemp()
os.environ["DATABASE_URL"] = f"sqlite:///{_dir}/test.db"
os.environ["SECRET_KEY"] = "clave-de-pruebas-" + "x" * 40
sys.path.insert(0, os.path.dirname(os.path.dirname(__file__)))

from datetime import datetime, timedelta, timezone  # noqa: E402

import jwt  # noqa: E402
import pytest  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

from app.main import app  # noqa: E402

client = TestClient(app)  # con sesión de administrador (se configura en la fixture)
anonimo = TestClient(app)  # sin sesión

ADMIN = {"nombre": "Dueña", "email": "Admin@Papeleria.com", "password": "contraseña-segura"}


def con_token(token: str) -> dict:
    return {"Authorization": f"Bearer {token}"}


@pytest.fixture(scope="module", autouse=True)
def sesion_admin():
    # Base vacía: la app debe ofrecer crear el primer administrador
    assert anonimo.get("/auth/estado").json() == {"hay_usuarios": False}
    r = anonimo.post("/auth/registro-inicial", json=ADMIN)
    assert r.status_code == 201, r.text
    assert r.json()["usuario"]["rol"] == "admin"
    assert r.json()["usuario"]["email"] == "admin@papeleria.com"  # se normaliza a minúsculas
    client.headers.update(con_token(r.json()["access_token"]))


def crear(**extra):
    datos = {"nombre": "Cuaderno profesional rayado", "alias": "libreta", "categoria": "Cuadernos",
             "precio": 45.5, "stock": 10, "stock_minimo": 3, "unidad": "pieza"}
    datos.update(extra)
    r = client.post("/productos", json=datos)
    assert r.status_code == 201, r.text
    return r.json()


def test_crear_genera_sku_sin_codigo_de_barras():
    p = crear()
    assert p["sku"] == f"PAP-{p['id']:04d}"
    assert p["codigo_barras"] is None
    assert p["foto_url"] is None


def test_busqueda_por_nombre_alias_y_errores_de_escritura():
    crear(nombre="Lápiz del 2", alias="lapicero grafito", categoria="Escritura")
    assert client.get("/productos", params={"q": "lapicero"}).json()  # por alias
    assert client.get("/productos", params={"q": "cuaderno rayado"}).json()  # varias palabras
    assert client.get("/productos", params={"q": "cuadrnos"}).json()  # error de escritura (difusa)
    assert client.get("/productos", params={"q": "zzzzzz"}).json() == []


def test_codigo_de_barras_y_sku():
    p = crear(nombre="Pegamento", codigo_barras="7501234567890", categoria="Adhesivos")
    r = client.get("/productos/codigo/7501234567890")
    assert r.status_code == 200 and r.json()["id"] == p["id"]
    r = client.get(f"/productos/codigo/{p['sku'].lower()}")  # el QR trae el SKU
    assert r.status_code == 200 and r.json()["id"] == p["id"]
    assert client.get("/productos/codigo/000").status_code == 404
    dup = client.post("/productos", json={"nombre": "Otro", "codigo_barras": "7501234567890"})
    assert dup.status_code == 409


def test_movimientos():
    p = crear(nombre="Regla 30 cm", stock=5)
    pid = p["id"]
    assert client.post(f"/productos/{pid}/movimientos", json={"tipo": "salida", "cantidad": 2}).json()["stock"] == 3
    assert client.post(f"/productos/{pid}/movimientos", json={"tipo": "entrada", "cantidad": 10}).json()["stock"] == 13
    assert client.post(f"/productos/{pid}/movimientos", json={"tipo": "ajuste", "cantidad": 7}).json()["stock"] == 7
    r = client.post(f"/productos/{pid}/movimientos", json={"tipo": "salida", "cantidad": 99})
    assert r.status_code == 400
    historial = client.get(f"/productos/{pid}/movimientos").json()
    assert [m["tipo"] for m in historial] == ["ajuste", "entrada", "salida", "entrada"]


def test_bajo_stock_y_resumen():
    p = crear(nombre="Marcador negro", stock=2, stock_minimo=5, categoria="Escritura")
    assert p["bajo_stock"] is True
    ids = [x["id"] for x in client.get("/productos", params={"bajo_stock": True}).json()]
    assert p["id"] in ids
    res = client.get("/resumen").json()
    assert res["total_productos"] >= 1 and res["productos_bajo_stock"] >= 1 and res["valor_inventario"] > 0
    assert "Escritura" in client.get("/categorias").json()


def test_actualizar_y_limpiar_codigo():
    p = crear(nombre="Tijeras", codigo_barras="123")
    r = client.put(f"/productos/{p['id']}", json={"nombre": "Tijeras escolares", "codigo_barras": None, "precio": 20})
    assert r.status_code == 200
    assert r.json()["nombre"] == "Tijeras escolares" and r.json()["codigo_barras"] is None
    assert r.json()["stock"] == p["stock"]


def test_foto():
    p = crear(nombre="Folder carta")
    pid = p["id"]
    assert client.get(f"/productos/{pid}/foto").status_code == 404
    jpeg = b"\xff\xd8\xff\xe0" + b"0" * 200
    r = client.put(f"/productos/{pid}/foto", files={"foto": ("f.jpg", jpeg, "image/jpeg")})
    assert r.status_code == 200 and r.json()["foto_url"].startswith(f"/productos/{pid}/foto?v=")
    r = client.get(f"/productos/{pid}/foto")
    assert r.status_code == 200 and r.content == jpeg and r.headers["content-type"] == "image/jpeg"
    r = client.put(f"/productos/{pid}/foto", files={"foto": ("f.txt", b"hola", "text/plain")})
    assert r.status_code == 400
    # la lista no debe cargar los bytes de la foto pero sí la URL
    lista = client.get("/productos", params={"q": "folder"}).json()
    assert lista[0]["foto_url"]


def test_eliminar():
    p = crear(nombre="Borrar")
    assert client.delete(f"/productos/{p['id']}").status_code == 204
    assert client.get(f"/productos/{p['id']}").status_code == 404


# ---------- autenticación JWT ----------

def test_rutas_protegidas_sin_token():
    assert anonimo.get("/productos").status_code == 401
    assert anonimo.get("/categorias").status_code == 401
    assert anonimo.post("/productos", json={"nombre": "x"}).status_code == 401
    assert anonimo.get("/productos/1/foto").status_code == 401
    assert anonimo.get("/health").status_code == 200


def test_registro_inicial_solo_una_vez():
    assert anonimo.get("/auth/estado").json() == {"hay_usuarios": True}
    r = anonimo.post("/auth/registro-inicial", json={**ADMIN, "email": "otro@x.com"})
    assert r.status_code == 409


def test_login_correcto_e_incorrecto():
    r = anonimo.post("/auth/login", json={"email": " ADMIN@papeleria.com ", "password": ADMIN["password"]})
    assert r.status_code == 200 and r.json()["token_type"] == "bearer"
    token = r.json()["access_token"]
    assert anonimo.get("/auth/me", headers=con_token(token)).json()["nombre"] == "Dueña"
    mala = anonimo.post("/auth/login", json={"email": ADMIN["email"], "password": "incorrecta"})
    assert mala.status_code == 401
    inexistente = anonimo.post("/auth/login", json={"email": "nadie@x.com", "password": "loquesea123"})
    assert inexistente.status_code == 401 and inexistente.json() == mala.json()  # no revela si el correo existe


def test_token_vencido_o_manipulado():
    import app.auth as a

    ahora = datetime.now(timezone.utc)
    vencido = jwt.encode({"sub": "1", "exp": ahora - timedelta(minutes=1)}, a.SECRET_KEY, algorithm="HS256")
    r = anonimo.get("/productos", headers=con_token(vencido))
    assert r.status_code == 401 and "expiró" in r.json()["detail"]
    ajeno = jwt.encode({"sub": "1", "exp": ahora + timedelta(hours=1)}, "otra-clave-" + "y" * 40, algorithm="HS256")
    assert anonimo.get("/productos", headers=con_token(ajeno)).status_code == 401
    assert anonimo.get("/productos", headers=con_token("no.es.un.jwt")).status_code == 401
    sin_firma = jwt.encode({"sub": "1"}, key=None, algorithm="none")
    assert anonimo.get("/productos", headers=con_token(sin_firma)).status_code == 401


def test_empleados_y_roles():
    nuevo = {"nombre": "Luis", "email": "luis@papeleria.com", "password": "otra-contraseña-1"}
    r = client.post("/usuarios", json=nuevo)
    assert r.status_code == 201 and r.json()["rol"] == "empleado"
    assert client.post("/usuarios", json=nuevo).status_code == 409  # correo repetido
    assert client.post("/usuarios", json={**nuevo, "email": "x@y.com", "password": "corta"}).status_code == 422

    login = anonimo.post("/auth/login", json={"email": nuevo["email"], "password": nuevo["password"]})
    emp = con_token(login.json()["access_token"])
    # El empleado puede trabajar con el inventario...
    p = anonimo.post("/productos", json={"nombre": "Goma"}, headers=emp)
    assert p.status_code == 201
    pid = p.json()["id"]
    assert anonimo.post(f"/productos/{pid}/movimientos", json={"tipo": "entrada", "cantidad": 3}, headers=emp).status_code == 200
    # ...pero no borrar productos ni administrar usuarios
    assert anonimo.delete(f"/productos/{pid}", headers=emp).status_code == 403
    assert anonimo.get("/usuarios", headers=emp).status_code == 403
    assert anonimo.post("/usuarios", json={**nuevo, "email": "z@z.com"}, headers=emp).status_code == 403
    assert client.delete(f"/productos/{pid}").status_code == 204  # el admin sí

    # Al desactivarlo, su token deja de servir y no puede iniciar sesión
    assert client.put(f"/usuarios/{r.json()['id']}/activo", json={"activo": False}).json()["activo"] is False
    assert anonimo.get("/productos", headers=emp).status_code == 401
    assert anonimo.post("/auth/login", json={"email": nuevo["email"], "password": nuevo["password"]}).status_code == 401


def test_admin_no_puede_desactivarse_a_si_mismo():
    yo = client.get("/auth/me").json()
    assert client.put(f"/usuarios/{yo['id']}/activo", json={"activo": False}).status_code == 400


def test_registrar_venta_carrito_y_descuento_de_stock():
    p1 = crear(nombre="Marcador negro", precio=20.0, stock=10)
    p2 = crear(nombre="Cartulina blanca", precio=8.5, stock=5)

    venta_data = {
        "items": [
            {"producto_id": p1["id"], "cantidad": 2},
            {"producto_id": p2["id"], "cantidad": 3},
        ]
    }
    r = client.post("/ventas", json=venta_data)
    assert r.status_code == 201, r.text
    venta = r.json()
    # total: 2 * 20.0 + 3 * 8.5 = 40.0 + 25.5 = 65.5
    assert venta["total"] == 65.5
    assert len(venta["detalles"]) == 2

    # Verificar que el stock de los productos se redujo
    assert client.get(f"/productos/{p1['id']}").json()["stock"] == 8
    assert client.get(f"/productos/{p2['id']}").json()["stock"] == 2

    # Verificar que se registraron los movimientos de salida
    movs = client.get(f"/productos/{p1['id']}/movimientos").json()
    assert any(m["tipo"] == "salida" and m["cantidad"] == 2 and f"Venta #{venta['id']}" in m["nota"] for m in movs)

    # Verificar consulta de ventas
    ventas = client.get("/ventas").json()
    assert any(v["id"] == venta["id"] for v in ventas)


def test_venta_falla_si_stock_insuficiente():
    p = crear(nombre="Tijeras", precio=35.0, stock=2)
    r = client.post("/ventas", json={"items": [{"producto_id": p["id"], "cantidad": 5}]})
    assert r.status_code == 400
    assert "Stock insuficiente" in r.json()["detail"]
    # El stock debe seguir intacto
    assert client.get(f"/productos/{p['id']}").json()["stock"] == 2


def test_web_app_y_cors():
    r = anonimo.get("/")
    assert r.status_code == 200
    assert "Libretita DB" in r.text
    assert anonimo.get("/web/js/scanner.js").status_code == 200
    preflight = anonimo.options(
        "/productos",
        headers={
            "Origin": "http://localhost:5173",
            "Access-Control-Request-Method": "GET",
            "Access-Control-Request-Headers": "Authorization",
        },
    )
    assert preflight.status_code == 200
    assert preflight.headers.get("access-control-allow-origin") == "*"

