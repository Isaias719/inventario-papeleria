from datetime import datetime, timezone
from typing import Optional

from sqlalchemy import DateTime, ForeignKey, Float, Integer, LargeBinary, String
from sqlalchemy.orm import Mapped, mapped_column, relationship

from .database import Base


def ahora() -> datetime:
    return datetime.now(timezone.utc)


class Usuario(Base):
    __tablename__ = "usuarios"

    id: Mapped[int] = mapped_column(primary_key=True)
    email: Mapped[str] = mapped_column(String(120), unique=True, index=True)
    nombre: Mapped[str] = mapped_column(String(80))
    password_hash: Mapped[str] = mapped_column(String(100))
    rol: Mapped[str] = mapped_column(String(10), default="empleado")  # admin | empleado
    activo: Mapped[bool] = mapped_column(default=True)
    creado: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=ahora)


class Producto(Base):
    __tablename__ = "productos"

    id: Mapped[int] = mapped_column(primary_key=True)
    # Código interno generado por el sistema (PAP-0001). Siempre existe.
    sku: Mapped[Optional[str]] = mapped_column(String(20), unique=True, index=True)
    # Código de barras del fabricante. Opcional: muchos productos no lo traen.
    codigo_barras: Mapped[Optional[str]] = mapped_column(String(64), unique=True, index=True)
    nombre: Mapped[str] = mapped_column(String(120), index=True)
    alias: Mapped[str] = mapped_column(String(255), default="")
    categoria: Mapped[str] = mapped_column(String(60), default="General", index=True)
    precio: Mapped[float] = mapped_column(Float, default=0)
    stock: Mapped[int] = mapped_column(Integer, default=0)
    stock_minimo: Mapped[int] = mapped_column(Integer, default=0)
    unidad: Mapped[str] = mapped_column(String(30), default="pieza")
    # La foto se guarda en la misma base de datos en la nube (la app la comprime antes).
    foto: Mapped[Optional[bytes]] = mapped_column(LargeBinary, deferred=True)
    foto_tipo: Mapped[Optional[str]] = mapped_column(String(50))
    tiene_foto: Mapped[bool] = mapped_column(default=False)
    creado: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=ahora)
    actualizado: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=ahora, onupdate=ahora)

    movimientos: Mapped[list["Movimiento"]] = relationship(
        back_populates="producto", cascade="all, delete-orphan", order_by="Movimiento.id.desc()"
    )

    @property
    def bajo_stock(self) -> bool:
        return self.stock <= self.stock_minimo


class Movimiento(Base):
    __tablename__ = "movimientos"

    id: Mapped[int] = mapped_column(primary_key=True)
    producto_id: Mapped[int] = mapped_column(ForeignKey("productos.id", ondelete="CASCADE"), index=True)
    tipo: Mapped[str] = mapped_column(String(10))  # entrada | salida | ajuste
    cantidad: Mapped[int] = mapped_column(Integer)
    nota: Mapped[str] = mapped_column(String(255), default="")
    fecha: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=ahora)

    producto: Mapped[Producto] = relationship(back_populates="movimientos")


class Venta(Base):
    __tablename__ = "ventas"

    id: Mapped[int] = mapped_column(primary_key=True)
    usuario_id: Mapped[Optional[int]] = mapped_column(ForeignKey("usuarios.id", ondelete="SET NULL"), index=True)
    total: Mapped[float] = mapped_column(Float, default=0.0)
    fecha: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=ahora)

    usuario: Mapped[Optional[Usuario]] = relationship()
    detalles: Mapped[list["VentaDetalle"]] = relationship(
        back_populates="venta", cascade="all, delete-orphan", order_by="VentaDetalle.id.asc()"
    )


class VentaDetalle(Base):
    __tablename__ = "venta_detalles"

    id: Mapped[int] = mapped_column(primary_key=True)
    venta_id: Mapped[int] = mapped_column(ForeignKey("ventas.id", ondelete="CASCADE"), index=True)
    producto_id: Mapped[Optional[int]] = mapped_column(ForeignKey("productos.id", ondelete="SET NULL"), index=True)
    nombre_producto: Mapped[str] = mapped_column(String(120))  # copia histórica
    cantidad: Mapped[int] = mapped_column(Integer)
    precio_unitario: Mapped[float] = mapped_column(Float)
    subtotal: Mapped[float] = mapped_column(Float)

    venta: Mapped[Venta] = relationship(back_populates="detalles")
    producto: Mapped[Optional[Producto]] = relationship()

