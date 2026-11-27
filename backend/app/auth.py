"""Autenticación con JWT: usuarios, contraseñas con bcrypt y roles (admin / empleado)."""
import logging
import os
import secrets
from datetime import datetime, timedelta, timezone

import bcrypt
import jwt
from fastapi import APIRouter, Depends, HTTPException
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from . import models, schemas
from .database import get_db

SECRET_KEY = os.getenv("SECRET_KEY")
if not SECRET_KEY:
    # Solo para desarrollo: en producción define SECRET_KEY (una cadena larga y aleatoria).
    # Con una clave temporal, las sesiones se cierran cada vez que el servidor se reinicia.
    SECRET_KEY = secrets.token_urlsafe(48)
    logging.warning("SECRET_KEY no está definida; se usa una clave temporal.")

ALGORITMO = "HS256"
EXPIRA_MINUTOS = int(os.getenv("TOKEN_EXPIRE_MINUTES", "720"))  # 12 horas por defecto

esquema = HTTPBearer(auto_error=False)
router = APIRouter()


# ---------- contraseñas y tokens ----------

def hashear(password: str) -> str:
    return bcrypt.hashpw(password.encode(), bcrypt.gensalt()).decode()


def verificar(password: str, hash_guardado: str) -> bool:
    try:
        return bcrypt.checkpw(password.encode(), hash_guardado.encode())
    except ValueError:
        return False


_HASH_FALSO = hashear("contraseña-de-relleno")  # para que el login tarde igual si el correo no existe


def crear_token(usuario: models.Usuario) -> str:
    ahora = datetime.now(timezone.utc)
    carga = {
        "sub": str(usuario.id),
        "rol": usuario.rol,
        "iat": ahora,
        "exp": ahora + timedelta(minutes=EXPIRA_MINUTOS),
    }
    return jwt.encode(carga, SECRET_KEY, algorithm=ALGORITMO)


def _no_autorizado(detalle: str) -> HTTPException:
    return HTTPException(status_code=401, detail=detalle, headers={"WWW-Authenticate": "Bearer"})


def usuario_actual(
    credenciales: HTTPAuthorizationCredentials | None = Depends(esquema),
    db: Session = Depends(get_db),
) -> models.Usuario:
    if credenciales is None:
        raise _no_autorizado("Debes iniciar sesión")
    try:
        datos = jwt.decode(credenciales.credentials, SECRET_KEY, algorithms=[ALGORITMO])
        usuario_id = int(datos["sub"])
    except jwt.ExpiredSignatureError:
        raise _no_autorizado("Tu sesión expiró, inicia sesión de nuevo")
    except (jwt.InvalidTokenError, KeyError, ValueError):
        raise _no_autorizado("Sesión no válida")
    usuario = db.get(models.Usuario, usuario_id)
    if usuario is None or not usuario.activo:
        raise _no_autorizado("Usuario no disponible")
    return usuario


def solo_admin(usuario: models.Usuario = Depends(usuario_actual)) -> models.Usuario:
    if usuario.rol != "admin":
        raise HTTPException(status_code=403, detail="Solo el administrador puede hacer esto")
    return usuario


def _respuesta_token(usuario: models.Usuario) -> schemas.TokenSalida:
    return schemas.TokenSalida(
        access_token=crear_token(usuario),
        usuario=schemas.UsuarioSalida.model_validate(usuario),
    )


def _crear_usuario(db: Session, datos: schemas.UsuarioCrear, rol: str) -> models.Usuario:
    if db.scalar(select(models.Usuario.id).where(models.Usuario.email == datos.email)):
        raise HTTPException(status_code=409, detail="Ya existe un usuario con ese correo")
    usuario = models.Usuario(
        email=datos.email, nombre=datos.nombre, password_hash=hashear(datos.password), rol=rol
    )
    db.add(usuario)
    db.commit()
    db.refresh(usuario)
    return usuario


# ---------- rutas públicas ----------

@router.get("/auth/estado")
def estado(db: Session = Depends(get_db)):
    """La app lo usa para saber si debe mostrar el login o la creación del primer administrador."""
    total = db.scalar(select(func.count(models.Usuario.id)))
    return {"hay_usuarios": bool(total)}


@router.post("/auth/registro-inicial", response_model=schemas.TokenSalida, status_code=201)
def registro_inicial(datos: schemas.UsuarioCrear, db: Session = Depends(get_db)):
    """Crea el primer administrador. Deja de funcionar en cuanto existe algún usuario."""
    if db.scalar(select(func.count(models.Usuario.id))):
        raise HTTPException(status_code=409, detail="Ya hay usuarios registrados; inicia sesión")
    return _respuesta_token(_crear_usuario(db, datos, rol="admin"))


@router.post("/auth/login", response_model=schemas.TokenSalida)
def login(datos: schemas.LoginEntrada, db: Session = Depends(get_db)):
    email = datos.email.strip().lower()
    usuario = db.scalar(select(models.Usuario).where(models.Usuario.email == email))
    correcto = verificar(datos.password, usuario.password_hash if usuario else _HASH_FALSO)
    if usuario is None or not correcto or not usuario.activo:
        raise _no_autorizado("Correo o contraseña incorrectos")
    return _respuesta_token(usuario)


# ---------- rutas con sesión ----------

@router.get("/auth/me", response_model=schemas.UsuarioSalida)
def yo(usuario: models.Usuario = Depends(usuario_actual)):
    return usuario


@router.get("/usuarios", response_model=list[schemas.UsuarioSalida])
def listar_usuarios(_: models.Usuario = Depends(solo_admin), db: Session = Depends(get_db)):
    return db.scalars(select(models.Usuario).order_by(models.Usuario.nombre)).all()


@router.post("/usuarios", response_model=schemas.UsuarioSalida, status_code=201)
def crear_usuario(
    datos: schemas.UsuarioCrear,
    _: models.Usuario = Depends(solo_admin),
    db: Session = Depends(get_db),
):
    return _crear_usuario(db, datos, rol=datos.rol)


@router.put("/usuarios/{usuario_id}/activo", response_model=schemas.UsuarioSalida)
def activar_usuario(
    usuario_id: int,
    datos: schemas.ActivoEntrada,
    admin: models.Usuario = Depends(solo_admin),
    db: Session = Depends(get_db),
):
    usuario = db.get(models.Usuario, usuario_id)
    if usuario is None:
        raise HTTPException(status_code=404, detail="Usuario no encontrado")
    if usuario.id == admin.id and not datos.activo:
        raise HTTPException(status_code=400, detail="No puedes desactivar tu propia cuenta")
    usuario.activo = datos.activo
    db.commit()
    db.refresh(usuario)
    return usuario
