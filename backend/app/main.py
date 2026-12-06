import difflib
from pathlib import Path
from typing import Optional

from fastapi import APIRouter, Depends, FastAPI, File, HTTPException, Query, Response, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from sqlalchemy import case, func, or_, select
from sqlalchemy.orm import Session

from . import auth, models, schemas
from .auth import solo_admin, usuario_actual
from .database import Base, engine, get_db
from .models import ahora

Base.metadata.create_all(bind=engine)

MAX_FOTO_BYTES = 3 * 1024 * 1024
WEB_DIR = Path(__file__).resolve().parent.parent / "web"

app = FastAPI(title="Inventario Papelería", version="2.0.0")
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)
# Todas las rutas de inventario exigen un JWT válido (encabezado Authorization: Bearer ...)
router = APIRouter(dependencies=[Depends(usuario_actual)])


# ---------- utilidades ----------

def a_salida(p: models.Producto) -> schemas.ProductoSalida:
    salida = schemas.ProductoSalida.model_validate(p)
    if p.tiene_foto:
        salida.foto_url = f"/productos/{p.id}/foto?v={int(p.actualizado.timestamp())}"
    return salida


def obtener_o_404(db: Session, producto_id: int) -> models.Producto:
    p = db.get(models.Producto, producto_id)
    if p is None:
        raise HTTPException(status_code=404, detail="Producto no encontrado")
    return p


def _filtros(stmt, categoria: Optional[str], bajo_stock: Optional[bool]):
    if categoria:
        stmt = stmt.where(models.Producto.categoria == categoria)
    if bajo_stock:
        stmt = stmt.where(models.Producto.stock <= models.Producto.stock_minimo)
    return stmt


def _busqueda_difusa(db: Session, q: str, categoria, bajo_stock) -> list[models.Producto]:
    """Respaldo cuando la búsqueda normal no encuentra nada: tolera errores de escritura."""
    palabras = q.lower().split()
    candidatos = db.scalars(_filtros(select(models.Producto), categoria, bajo_stock)).all()

    def puntaje(p: models.Producto) -> float:
        texto = f"{p.nombre} {p.alias} {p.categoria}".lower().split()
        if not texto:
            return 0
        return sum(
            max(difflib.SequenceMatcher(None, w, t).ratio() for t in texto) for w in palabras
        ) / len(palabras)

    ranking = sorted(((puntaje(p), p) for p in candidatos), key=lambda x: -x[0])
    return [p for s, p in ranking if s >= 0.7][:30]


# ---------- productos ----------

@router.get("/productos", response_model=list[schemas.ProductoSalida])
def listar(
    q: Optional[str] = Query(default=None, description="Texto a buscar en nombre, alias, categoría o códigos"),
    categoria: Optional[str] = None,
    bajo_stock: Optional[bool] = None,
    db: Session = Depends(get_db),
):
    stmt = _filtros(select(models.Producto), categoria, bajo_stock)
    palabras = (q or "").split()
    for palabra in palabras:
        like = f"%{palabra}%"
        stmt = stmt.where(
            or_(
                models.Producto.nombre.ilike(like),
                models.Producto.alias.ilike(like),
                models.Producto.categoria.ilike(like),
                models.Producto.sku.ilike(like),
                models.Producto.codigo_barras.ilike(like),
            )
        )
    productos = db.scalars(stmt.order_by(models.Producto.nombre).limit(200)).all()
    if not productos and palabras:
        productos = _busqueda_difusa(db, q, categoria, bajo_stock)
    return [a_salida(p) for p in productos]


@router.post("/productos", response_model=schemas.ProductoSalida, status_code=201)
def crear(datos: schemas.ProductoCrear, db: Session = Depends(get_db)):
    if datos.codigo_barras and db.scalar(
        select(models.Producto.id).where(models.Producto.codigo_barras == datos.codigo_barras)
    ):
        raise HTTPException(status_code=409, detail="Ya existe un producto con ese código de barras")
    campos = datos.model_dump(exclude={"stock"})
    p = models.Producto(**campos, stock=datos.stock)
    db.add(p)
    db.flush()
    p.sku = f"PAP-{p.id:04d}"
    if datos.stock > 0:
        db.add(models.Movimiento(producto_id=p.id, tipo="entrada", cantidad=datos.stock, nota="Stock inicial"))
    db.commit()
    db.refresh(p)
    return a_salida(p)


@router.get("/productos/codigo/{codigo}", response_model=schemas.ProductoSalida)
def por_codigo(codigo: str, db: Session = Depends(get_db)):
    """Busca por código de barras del fabricante o por SKU interno (el del QR de la etiqueta)."""
    codigo = codigo.strip()
    p = db.scalar(
        select(models.Producto).where(
            or_(models.Producto.codigo_barras == codigo, func.upper(models.Producto.sku) == codigo.upper())
        )
    )
    if p is None:
        raise HTTPException(status_code=404, detail="Código no registrado")
    return a_salida(p)


@router.get("/productos/{producto_id}", response_model=schemas.ProductoSalida)
def obtener(producto_id: int, db: Session = Depends(get_db)):
    return a_salida(obtener_o_404(db, producto_id))


@router.put("/productos/{producto_id}", response_model=schemas.ProductoSalida)
def actualizar(producto_id: int, datos: schemas.ProductoActualizar, db: Session = Depends(get_db)):
    p = obtener_o_404(db, producto_id)
    cambios = datos.model_dump(exclude_unset=True)
    for campo in ("nombre", "categoria", "unidad", "precio", "stock_minimo", "alias"):
        if campo in cambios and cambios[campo] is None:
            del cambios[campo]  # esos campos no aceptan nulos
    nuevo_codigo = cambios.get("codigo_barras")
    if nuevo_codigo:
        otro = db.scalar(
            select(models.Producto.id).where(
                models.Producto.codigo_barras == nuevo_codigo, models.Producto.id != p.id
            )
        )
        if otro:
            raise HTTPException(status_code=409, detail="Ya existe otro producto con ese código de barras")
    for campo, valor in cambios.items():
        setattr(p, campo, valor)
    db.commit()
    db.refresh(p)
    return a_salida(p)


@router.delete("/productos/{producto_id}", status_code=204, dependencies=[Depends(solo_admin)])
def eliminar(producto_id: int, db: Session = Depends(get_db)):
    db.delete(obtener_o_404(db, producto_id))
    db.commit()
    return Response(status_code=204)


# ---------- movimientos de inventario ----------

@router.post("/productos/{producto_id}/movimientos", response_model=schemas.ProductoSalida)
def registrar_movimiento(producto_id: int, mov: schemas.MovimientoCrear, db: Session = Depends(get_db)):
    p = obtener_o_404(db, producto_id)
    if mov.tipo == "entrada":
        p.stock += mov.cantidad
    elif mov.tipo == "salida":
        if mov.cantidad > p.stock:
            raise HTTPException(status_code=400, detail=f"Stock insuficiente: solo hay {p.stock}")
        p.stock -= mov.cantidad
    else:  # ajuste
        p.stock = mov.cantidad
    db.add(models.Movimiento(producto_id=p.id, tipo=mov.tipo, cantidad=mov.cantidad, nota=mov.nota.strip()))
    p.actualizado = ahora()
    db.commit()
    db.refresh(p)
    return a_salida(p)


@router.get("/productos/{producto_id}/movimientos", response_model=list[schemas.MovimientoSalida])
def historial(producto_id: int, db: Session = Depends(get_db)):
    obtener_o_404(db, producto_id)
    stmt = (
        select(models.Movimiento)
        .where(models.Movimiento.producto_id == producto_id)
        .order_by(models.Movimiento.id.desc())
        .limit(50)
    )
    return db.scalars(stmt).all()


# ---------- fotos ----------

@router.put("/productos/{producto_id}/foto", response_model=schemas.ProductoSalida)
async def subir_foto(producto_id: int, foto: UploadFile = File(...), db: Session = Depends(get_db)):
    p = obtener_o_404(db, producto_id)
    if not (foto.content_type or "").startswith("image/"):
        raise HTTPException(status_code=400, detail="El archivo debe ser una imagen")
    contenido = await foto.read(MAX_FOTO_BYTES + 1)
    if len(contenido) > MAX_FOTO_BYTES:
        raise HTTPException(status_code=413, detail="La foto pesa más de 3 MB")
    if not contenido:
        raise HTTPException(status_code=400, detail="La foto está vacía")
    p.foto = contenido
    p.foto_tipo = foto.content_type
    p.tiene_foto = True
    p.actualizado = ahora()
    db.commit()
    db.refresh(p)
    return a_salida(p)


@router.get("/productos/{producto_id}/foto")
def ver_foto(producto_id: int, db: Session = Depends(get_db)):
    p = obtener_o_404(db, producto_id)
    if not p.tiene_foto or p.foto is None:
        raise HTTPException(status_code=404, detail="Este producto no tiene foto")
    return Response(
        content=p.foto,
        media_type=p.foto_tipo or "image/jpeg",
        headers={"Cache-Control": "public, max-age=86400"},
    )


# ---------- catálogos y resumen ----------

@router.get("/categorias", response_model=list[str])
def categorias(db: Session = Depends(get_db)):
    return list(db.scalars(select(models.Producto.categoria).distinct().order_by(models.Producto.categoria)))


@router.get("/resumen", response_model=schemas.Resumen)
def resumen(db: Session = Depends(get_db)):
    total, unidades, valor, bajo = db.execute(
        select(
            func.count(models.Producto.id),
            func.coalesce(func.sum(models.Producto.stock), 0),
            func.coalesce(func.sum(models.Producto.stock * models.Producto.precio), 0.0),
            func.coalesce(
                func.sum(case((models.Producto.stock <= models.Producto.stock_minimo, 1), else_=0)), 0
            ),
        )
    ).one()
    return schemas.Resumen(
        total_productos=total,
        unidades_en_stock=int(unidades),
        valor_inventario=round(float(valor), 2),
        productos_bajo_stock=int(bajo),
    )


# ---------- ventas / carrito de compra ----------

@router.post("/ventas", response_model=schemas.VentaSalida, status_code=201)
def registrar_venta(
    datos: schemas.VentaCrear,
    db: Session = Depends(get_db),
    usuario: models.Usuario = Depends(usuario_actual),
):
    if not datos.items:
        raise HTTPException(status_code=400, detail="La venta debe tener al menos un producto")

    cantidades_por_producto: dict[int, int] = {}
    for item in datos.items:
        cantidades_por_producto[item.producto_id] = (
            cantidades_por_producto.get(item.producto_id, 0) + item.cantidad
        )

    productos_db: dict[int, models.Producto] = {}
    for prod_id, cant in cantidades_por_producto.items():
        p = db.get(models.Producto, prod_id)
        if p is None:
            raise HTTPException(status_code=404, detail=f"Producto con id {prod_id} no encontrado")
        if cant > p.stock:
            raise HTTPException(
                status_code=400,
                detail=f"Stock insuficiente para '{p.nombre}': disponibles {p.stock}, solicitados {cant}",
            )
        productos_db[prod_id] = p

    venta = models.Venta(usuario_id=usuario.id, total=0.0)
    db.add(venta)
    db.flush()

    total_venta = 0.0
    detalles = []

    for prod_id, cant in cantidades_por_producto.items():
        p = productos_db[prod_id]
        p.stock -= cant
        p.actualizado = ahora()

        subtotal = round(float(p.precio * cant), 2)
        total_venta += subtotal

        db.add(
            models.Movimiento(
                producto_id=p.id,
                tipo="salida",
                cantidad=cant,
                nota=f"Venta #{venta.id}",
            )
        )

        detalle = models.VentaDetalle(
            venta_id=venta.id,
            producto_id=p.id,
            nombre_producto=p.nombre,
            cantidad=cant,
            precio_unitario=float(p.precio),
            subtotal=subtotal,
        )
        db.add(detalle)
        detalles.append(detalle)

    venta.total = round(total_venta, 2)
    db.commit()
    db.refresh(venta)

    return schemas.VentaSalida(
        id=venta.id,
        fecha=venta.fecha,
        total=venta.total,
        usuario_id=usuario.id,
        usuario_nombre=usuario.nombre,
        detalles=[
            schemas.ItemVentaSalida(
                id=d.id,
                producto_id=d.producto_id,
                nombre_producto=d.nombre_producto,
                cantidad=d.cantidad,
                precio_unitario=d.precio_unitario,
                subtotal=d.subtotal,
            )
            for d in venta.detalles
        ],
    )


@router.get("/ventas", response_model=list[schemas.VentaSalida])
def listar_ventas(db: Session = Depends(get_db)):
    ventas = db.scalars(
        select(models.Venta).order_by(models.Venta.id.desc()).limit(50)
    ).all()
    resultado = []
    for v in ventas:
        resultado.append(
            schemas.VentaSalida(
                id=v.id,
                fecha=v.fecha,
                total=v.total,
                usuario_id=v.usuario_id,
                usuario_nombre=v.usuario.nombre if v.usuario else None,
                detalles=[
                    schemas.ItemVentaSalida(
                        id=d.id,
                        producto_id=d.producto_id,
                        nombre_producto=d.nombre_producto,
                        cantidad=d.cantidad,
                        precio_unitario=d.precio_unitario,
                        subtotal=d.subtotal,
                    )
                    for d in v.detalles
                ],
            )
        )
    return resultado


@router.get("/ventas/{venta_id}", response_model=schemas.VentaSalida)
def obtener_venta(venta_id: int, db: Session = Depends(get_db)):
    v = db.get(models.Venta, venta_id)
    if v is None:
        raise HTTPException(status_code=404, detail="Venta no encontrada")
    return schemas.VentaSalida(
        id=v.id,
        fecha=v.fecha,
        total=v.total,
        usuario_id=v.usuario_id,
        usuario_nombre=v.usuario.nombre if v.usuario else None,
        detalles=[
            schemas.ItemVentaSalida(
                id=d.id,
                producto_id=d.producto_id,
                nombre_producto=d.nombre_producto,
                cantidad=d.cantidad,
                precio_unitario=d.precio_unitario,
                subtotal=d.subtotal,
            )
            for d in v.detalles
        ],
    )



@app.get("/health", include_in_schema=False)
def health():
    return {"ok": True}


app.include_router(auth.router)
app.include_router(router)

if WEB_DIR.is_dir():
    app.mount("/web", StaticFiles(directory=str(WEB_DIR)), name="web")

    @app.get("/", include_in_schema=False)
    def web_index():
        return FileResponse(WEB_DIR / "index.html")

    @app.get("/sw.js", include_in_schema=False)
    def web_sw():
        return FileResponse(WEB_DIR / "sw.js", media_type="application/javascript")

    @app.get("/descargar", include_in_schema=False)
    def descargar_web():
        archivo = WEB_DIR / "Libretita_DB_Web.html"
        if not archivo.is_file():
            raise HTTPException(status_code=404, detail="Versión descargable no disponible")
        return FileResponse(
            archivo,
            media_type="text/html",
            filename="Libretita_DB_Web.html",
        )
