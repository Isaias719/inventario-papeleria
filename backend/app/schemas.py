from datetime import datetime
from typing import Literal, Optional

from pydantic import BaseModel, ConfigDict, Field, field_validator


import re


class LoginEntrada(BaseModel):
    email: str = Field(max_length=120)
    password: str = Field(max_length=200)


class UsuarioCrear(BaseModel):
    email: str = Field(max_length=120)
    nombre: str = Field(min_length=1, max_length=80)
    password: str = Field(min_length=8)
    rol: Literal["admin", "empleado"] = "empleado"

    @field_validator("email")
    @classmethod
    def _email(cls, v):
        v = v.strip().lower()
        if not re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", v):
            raise ValueError("Correo electrónico no válido")
        return v

    @field_validator("nombre")
    @classmethod
    def _nombre(cls, v):
        return v.strip()

    @field_validator("password")
    @classmethod
    def _password(cls, v):
        if len(v.encode()) > 72:  # límite de bcrypt
            raise ValueError("La contraseña es demasiado larga (máximo 72 bytes)")
        return v


class UsuarioSalida(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    email: str
    nombre: str
    rol: str
    activo: bool


class TokenSalida(BaseModel):
    access_token: str
    token_type: str = "bearer"
    usuario: UsuarioSalida


class ActivoEntrada(BaseModel):
    activo: bool


def _limpiar(valor: Optional[str]) -> Optional[str]:
    if valor is None:
        return None
    valor = valor.strip()
    return valor or None


class ProductoBase(BaseModel):
    codigo_barras: Optional[str] = Field(default=None, max_length=64)
    nombre: str = Field(min_length=1, max_length=120)
    alias: str = Field(default="", max_length=255)
    categoria: str = Field(default="General", min_length=1, max_length=60)
    precio: float = Field(default=0, ge=0)
    stock_minimo: int = Field(default=0, ge=0)
    unidad: str = Field(default="pieza", min_length=1, max_length=30)

    @field_validator("codigo_barras")
    @classmethod
    def _codigo(cls, v):
        return _limpiar(v)

    @field_validator("nombre", "categoria", "unidad", "alias")
    @classmethod
    def _texto(cls, v):
        return v.strip()


class ProductoCrear(ProductoBase):
    stock: int = Field(default=0, ge=0)


class ProductoActualizar(BaseModel):
    """Todos los campos son opcionales. El stock NO se cambia aquí, sino con movimientos."""

    codigo_barras: Optional[str] = Field(default=None, max_length=64)
    nombre: Optional[str] = Field(default=None, min_length=1, max_length=120)
    alias: Optional[str] = Field(default=None, max_length=255)
    categoria: Optional[str] = Field(default=None, min_length=1, max_length=60)
    precio: Optional[float] = Field(default=None, ge=0)
    stock_minimo: Optional[int] = Field(default=None, ge=0)
    unidad: Optional[str] = Field(default=None, min_length=1, max_length=30)

    @field_validator("codigo_barras")
    @classmethod
    def _codigo(cls, v):
        return _limpiar(v)


class ProductoSalida(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    sku: Optional[str]
    codigo_barras: Optional[str]
    nombre: str
    alias: str
    categoria: str
    precio: float
    stock: int
    stock_minimo: int
    unidad: str
    bajo_stock: bool
    foto_url: Optional[str] = None


class MovimientoCrear(BaseModel):
    # entrada: suma | salida: resta | ajuste: la cantidad es el nuevo stock total
    tipo: Literal["entrada", "salida", "ajuste"]
    cantidad: int = Field(ge=0)
    nota: str = Field(default="", max_length=255)


class MovimientoSalida(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    tipo: str
    cantidad: int
    nota: str
    fecha: datetime


class Resumen(BaseModel):
    total_productos: int
    unidades_en_stock: int
    valor_inventario: float
    productos_bajo_stock: int


# ---------- ventas / carrito de compra ----------

class ItemVentaCrear(BaseModel):
    producto_id: int
    cantidad: int = Field(gt=0)


class VentaCrear(BaseModel):
    items: list[ItemVentaCrear] = Field(min_length=1)


class ItemVentaSalida(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    producto_id: Optional[int]
    nombre_producto: str
    cantidad: int
    precio_unitario: float
    subtotal: float


class VentaSalida(BaseModel):
    model_config = ConfigDict(from_attributes=True)

    id: int
    fecha: datetime
    total: float
    usuario_id: Optional[int] = None
    usuario_nombre: Optional[str] = None
    detalles: list[ItemVentaSalida] = []

