# Inventario Papelería

Sistema de inventario para una papelería: **app Android (Kotlin)** + **backend en Python (FastAPI)** + **base de datos PostgreSQL en la nube**.

La app usa la **cámara** para dos cosas: escanear códigos (de barras o QR) y fotografiar los productos. Pide el permiso en el momento en que se necesita.

```
inventario-papeleria/
├── backend/     API REST (FastAPI + SQLAlchemy + PostgreSQL)
├── android/     App Android (Kotlin + Jetpack Compose + CameraX + ML Kit)
└── render.yaml  Despliegue en la nube con un clic (API + base de datos)
```

## ¿Cómo se manejan los productos sin código de barras?

Cada producto recibe un **SKU interno** automático (`PAP-0001`, `PAP-0002`…), tenga o no código de fabricante.

- La pantalla del producto muestra un **QR con su SKU** y el botón **Imprimir etiqueta**. Se pega una vez y desde entonces se escanea como cualquier otro.
- El escáner entiende ambas cosas: código de barras del fabricante y QR de las etiquetas propias.
- Si se escanea algo que no existe, la app ofrece **Registrar producto** (con el código ya capturado) o **Buscar por nombre**.
- La búsqueda por texto revisa nombre, alias, categoría y códigos; acepta varias palabras y **tolera errores de escritura** ("cuadrnos" encuentra "Cuadernos"). El campo *alias* sirve para nombres alternos ("libreta", "colores").
- Cada producto puede tener **foto** (tomada con la cámara y comprimida en el teléfono antes de subirla).

Otras funciones: categorías y filtros, alerta de **stock bajo**, **entradas, salidas y ajustes** con historial, y un resumen del inventario (`GET /resumen`).

## Inicio de sesión (JWT)

- La primera vez que se abre la app contra un servidor vacío, pide crear la **cuenta del administrador**. Ese registro solo funciona una vez; después ya no existe esa puerta.
- Después, todos entran con **correo y contraseña** (`POST /auth/login`) y reciben un **JWT** firmado (HS256) que dura 12 horas (`TOKEN_EXPIRE_MINUTES`). La app lo guarda cifrado en el teléfono y lo envía en cada petición como `Authorization: Bearer <token>`.
- Contraseñas guardadas con **bcrypt**. El login responde igual si el correo no existe o la contraseña es incorrecta.
- **Dos roles:** el *empleado* consulta, escanea, registra y edita productos y mueve stock; el *administrador* además **borra productos y gestiona usuarios** (pantalla *Más → Usuarios*: crear cuentas y activar/desactivar acceso). Desactivar a alguien invalida su sesión al instante.
- Si el token expira o el usuario es desactivado, la app regresa sola al login.

## 1. Backend

### Probarlo en tu computadora

```bash
cd backend
pip install -r requirements.txt
uvicorn app.main:app --reload
```

Abre http://localhost:8000/docs para ver y probar todos los endpoints. Sin `DATABASE_URL` usa un archivo SQLite local. Para correr las pruebas: `python -m pytest`.

### Subirlo a la nube (gratis para empezar)

**Opción A: Render (la más corta).** Sube esta carpeta a un repositorio de GitHub, en Render elige *New → Blueprint* y selecciona el repositorio. `render.yaml` crea el servidor y la base de datos PostgreSQL, los conecta y genera una `SECRET_KEY` aleatoria para firmar los JWT. Al terminar tendrás una URL como `https://inventario-papeleria-api.onrender.com`.

**Opción B: base de datos aparte.** Crea una base PostgreSQL en Neon o Supabase, copia su cadena de conexión y úsala como variable `DATABASE_URL` al desplegar `backend/` (con el `Dockerfile`) en Render, Railway o Fly.io. Define también `SECRET_KEY` con una cadena larga y aleatoria (por ejemplo, `python -c "import secrets; print(secrets.token_urlsafe(48))"`). **Sin `SECRET_KEY` el servidor usa una clave temporal y todas las sesiones se cierran en cada reinicio.**

Notas: el plan gratuito de Render se duerme tras unos minutos sin uso, así que la primera petición puede tardar ~30-60 s (la app espera hasta 60 s). Las tablas se crean solas al arrancar.

## 2. App Android

1. Abre la carpeta `android/` con **Android Studio** y espera la sincronización de Gradle (descargará las dependencias).
2. En `android/gradle.properties` cambia:
   ```
   API_BASE_URL=https://tu-servidor.onrender.com/
   ```
   (Para probar con el emulador contra tu PC deja `http://10.0.2.2:8000/`.)
3. Ejecuta en un celular real (para usar la cámara) o en el emulador. Al abrir la app, crea la cuenta del administrador.

## Dónde está cada cosa

| Pieza | Archivo |
|---|---|
| Endpoints, búsqueda, stock, fotos | `backend/app/main.py` |
| Login, JWT, roles, usuarios | `backend/app/auth.py` |
| Sesión y token en la app | `android/.../Sesion.kt`, `LoginScreen.kt`, `Api.kt` |
| Tablas | `backend/app/models.py` |
| Cliente de red | `android/.../Api.kt` |
| Escáner (CameraX + ML Kit) | `android/.../EscanerScreen.kt` |
| Foto del producto (cámara + permiso) | `android/.../FormScreen.kt` |
| QR / etiqueta imprimible | `android/.../Util.kt`, `DetalleScreen.kt` |

## Límites conocidos

- El JWT es de **un solo token con vencimiento** (12 h); no hay *refresh token*, así que al vencer se pide iniciar sesión otra vez. Tampoco hay límite de intentos de login ni recuperación de contraseña: si un empleado la olvida, el administrador debe crearle una cuenta nueva.
- Usa siempre **HTTPS** en producción (Render lo da por defecto); el JWT viaja en cada petición.
- Las fotos se guardan en la propia base de datos (la app las reduce a ~1024 px y ~100-200 KB). Si el catálogo crece a miles de fotos, conviene moverlas a un almacenamiento de archivos.
- La app **no se ha compilado en un dispositivo** en este entorno; el backend sí tiene 14 pruebas automáticas que pasan. Si Android Studio marca algún ajuste de versión de dependencias al sincronizar, acepta sus sugerencias.
