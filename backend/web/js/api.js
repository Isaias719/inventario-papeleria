/**
 * Cliente HTTP para la API de Libretita DB (FastAPI + Supabase PostgreSQL).
 * Gestiona JWT, detección automática de servidor, carga autenticada de fotos y compresión.
 */

export const DEFAULT_CLOUD_URL = "https://inventario-papeleria-api.onrender.com";
const STORAGE_TOKEN = "libretita_token";
const STORAGE_USER = "libretita_user";
const STORAGE_API_URL = "libretita_api_url";

const photoCache = new Map();

export function getSavedApiUrl() {
  return localStorage.getItem(STORAGE_API_URL) || "";
}

export function setSavedApiUrl(url) {
  const clean = (url || "").trim().replace(/\/+$/, "");
  if (clean) {
    localStorage.setItem(STORAGE_API_URL, clean);
  } else {
    localStorage.removeItem(STORAGE_API_URL);
  }
  clearPhotoCache();
  return clean;
}

export async function detectInitialApiUrl() {
  const saved = getSavedApiUrl();
  if (saved) return saved;

  if (window.location.protocol.startsWith("http")) {
    const sameOrigin = window.location.origin.replace(/\/+$/, "");
    try {
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), 2200);
      const res = await fetch(`${sameOrigin}/health`, { signal: ctrl.signal });
      clearTimeout(timer);
      if (res.ok) {
        const data = await res.json().catch(() => null);
        if (data && data.ok === true) {
          return sameOrigin;
        }
      }
    } catch {
      // No está corriendo FastAPI en el mismo origen; usamos la nube Render por defecto.
    }
  }
  return DEFAULT_CLOUD_URL;
}

export class ApiClient {
  constructor() {
    this.baseUrl = getSavedApiUrl() || DEFAULT_CLOUD_URL;
    this.token = localStorage.getItem(STORAGE_TOKEN) || null;
    try {
      this.usuario = JSON.parse(localStorage.getItem(STORAGE_USER) || "null");
    } catch {
      this.usuario = null;
    }
    this.onUnauthorized = null;
  }

  setBaseUrl(url) {
    this.baseUrl = (url || DEFAULT_CLOUD_URL).trim().replace(/\/+$/, "");
  }

  setSession(token, usuario) {
    this.token = token;
    this.usuario = usuario;
    if (token) {
      localStorage.setItem(STORAGE_TOKEN, token);
    } else {
      localStorage.removeItem(STORAGE_TOKEN);
    }
    if (usuario) {
      localStorage.setItem(STORAGE_USER, JSON.stringify(usuario));
    } else {
      localStorage.removeItem(STORAGE_USER);
    }
  }

  clearSession() {
    this.setSession(null, null);
    clearPhotoCache();
  }

  async request(path, options = {}) {
    const {
      method = "GET",
      body = undefined,
      headers = {},
      auth = true,
      timeoutMs = 60000,
    } = options;

    const reqHeaders = { ...headers };
    let payload = body;

    if (body !== undefined && !(body instanceof FormData)) {
      reqHeaders["Content-Type"] = "application/json";
      payload = JSON.stringify(body);
    }

    if (auth && this.token) {
      reqHeaders["Authorization"] = `Bearer ${this.token}`;
    }

    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), timeoutMs);

    let res;
    try {
      res = await fetch(`${this.baseUrl}${path}`, {
        method,
        headers: reqHeaders,
        body: payload,
        signal: ctrl.signal,
      });
    } catch (err) {
      clearTimeout(timer);
      if (err.name === "AbortError") {
        throw new Error("El servidor tardó demasiado en responder (timeout).");
      }
      throw new Error("No se pudo conectar con el servidor. Verifica tu conexión o la URL de la API.");
    }
    clearTimeout(timer);

    if (res.status === 401 && auth && this.token) {
      const msg = await extractError(res, "Tu sesión expiró. Inicia sesión de nuevo.");
      this.clearSession();
      if (typeof this.onUnauthorized === "function") {
        this.onUnauthorized(msg);
      }
      const error = new Error(msg);
      error.status = 401;
      throw error;
    }

    if (!res.ok) {
      const msg = await extractError(res, `Error HTTP ${res.status}`);
      const error = new Error(msg);
      error.status = res.status;
      throw error;
    }

    if (res.status === 204) return null;
    const contentType = res.headers.get("content-type") || "";
    if (contentType.includes("application/json")) {
      return res.json();
    }
    return res.text();
  }

  // ---- Salud y Auth ----
  health() {
    return this.request("/health", { auth: false, timeoutMs: 15000 });
  }

  estadoAuth() {
    return this.request("/auth/estado", { auth: false });
  }

  registroInicial(datos) {
    return this.request("/auth/registro-inicial", { method: "POST", body: datos, auth: false });
  }

  login(email, password) {
    return this.request("/auth/login", { method: "POST", body: { email, password }, auth: false });
  }

  me() {
    return this.request("/auth/me");
  }

  // ---- Usuarios (admin) ----
  listarUsuarios() {
    return this.request("/usuarios");
  }

  crearUsuario(datos) {
    return this.request("/usuarios", { method: "POST", body: datos });
  }

  activarUsuario(id, activo) {
    return this.request(`/usuarios/${id}/activo`, { method: "PUT", body: { activo } });
  }

  // ---- Resumen y categorías ----
  resumen() {
    return this.request("/resumen");
  }

  categorias() {
    return this.request("/categorias");
  }

  // ---- Productos ----
  listarProductos({ q = "", categoria = "", bajoStock = false } = {}) {
    const params = new URLSearchParams();
    if (q.trim()) params.set("q", q.trim());
    if (categoria) params.set("categoria", categoria);
    if (bajoStock) params.set("bajo_stock", "true");
    const qs = params.toString();
    return this.request(`/productos${qs ? `?${qs}` : ""}`);
  }

  buscarPorCodigo(codigo) {
    return this.request(`/productos/codigo/${encodeURIComponent(codigo.trim())}`);
  }

  obtenerProducto(id) {
    return this.request(`/productos/${id}`);
  }

  crearProducto(datos) {
    return this.request("/productos", { method: "POST", body: datos });
  }

  actualizarProducto(id, datos) {
    return this.request(`/productos/${id}`, { method: "PUT", body: datos });
  }

  eliminarProducto(id) {
    return this.request(`/productos/${id}`, { method: "DELETE" });
  }

  // ---- Movimientos ----
  registrarMovimiento(id, datos) {
    return this.request(`/productos/${id}/movimientos`, { method: "POST", body: datos });
  }

  listarMovimientos(id) {
    return this.request(`/productos/${id}/movimientos`);
  }

  // ---- Fotos ----
  async subirFoto(id, file) {
    const compressed = await compressImage(file);
    const fd = new FormData();
    fd.append("foto", compressed, "producto.jpg");
    const res = await this.request(`/productos/${id}/foto`, { method: "PUT", body: fd });
    invalidatePhoto(id);
    return res;
  }

  async loadPhotoUrl(fotoUrl) {
    if (!fotoUrl || !this.token) return null;
    if (photoCache.has(fotoUrl)) return photoCache.get(fotoUrl);

    const res = await fetch(`${this.baseUrl}${fotoUrl}`, {
      headers: { Authorization: `Bearer ${this.token}` },
    });
    if (!res.ok) return null;
    const blob = await res.blob();
    const objUrl = URL.createObjectURL(blob);
    photoCache.set(fotoUrl, objUrl);
    return objUrl;
  }

  // ---- Ventas ----
  registrarVenta(items) {
    return this.request("/ventas", { method: "POST", body: { items } });
  }

  listarVentas() {
    return this.request("/ventas");
  }

  obtenerVenta(id) {
    return this.request(`/ventas/${id}`);
  }
}

async function extractError(res, fallback) {
  try {
    const data = await res.json();
    if (typeof data?.detail === "string") return data.detail;
    if (Array.isArray(data?.detail)) {
      return data.detail.map((d) => d.msg || JSON.stringify(d)).join(". ");
    }
  } catch {
    // Respuesta no JSON
  }
  return fallback;
}

export function invalidatePhoto(productoId) {
  const prefix = `/productos/${productoId}/foto`;
  for (const [key, objUrl] of photoCache.entries()) {
    if (key.startsWith(prefix)) {
      URL.revokeObjectURL(objUrl);
      photoCache.delete(key);
    }
  }
}

export function clearPhotoCache() {
  for (const objUrl of photoCache.values()) {
    URL.revokeObjectURL(objUrl);
  }
  photoCache.clear();
}

async function compressImage(file, maxDim = 1024, quality = 0.82) {
  if (!file.type.startsWith("image/")) {
    throw new Error("El archivo seleccionado no es una imagen.");
  }
  const img = await new Promise((resolve, reject) => {
    const el = new Image();
    const url = URL.createObjectURL(file);
    el.onload = () => {
      URL.revokeObjectURL(url);
      resolve(el);
    };
    el.onerror = () => {
      URL.revokeObjectURL(url);
      reject(new Error("No se pudo leer la imagen."));
    };
    el.src = url;
  });

  let { width, height } = img;
  if (width > maxDim || height > maxDim) {
    const scale = Math.min(maxDim / width, maxDim / height);
    width = Math.round(width * scale);
    height = Math.round(height * scale);
  }

  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext("2d");
  ctx.drawImage(img, 0, 0, width, height);

  return new Promise((resolve, reject) => {
    canvas.toBlob(
      (blob) => {
        if (blob) resolve(blob);
        else reject(new Error("No se pudo procesar la imagen."));
      },
      "image/jpeg",
      quality
    );
  });
}
