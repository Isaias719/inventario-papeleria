import {
  ApiClient,
  DEFAULT_CLOUD_URL,
  detectInitialApiUrl,
  setSavedApiUrl,
} from "/web/js/api.js";
import { ScannerManager } from "/web/js/scanner.js";

const api = new ApiClient();

const state = {
  activeTab: "pos",
  productos: [],
  categorias: [],
  cart: [], // [{ producto, cantidad }]
  ventas: [],
  usuarios: [],
};

// ── DOM Helpers ───────────────────────────────────────────────────────────────
const $ = (id) => document.getElementById(id);

function escapeHtml(str) {
  return String(str ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function money(val) {
  return `$${Number(val || 0).toFixed(2)}`;
}

function formatDate(iso) {
  if (!iso) return "—";
  try {
    return new Date(iso).toLocaleString("es-MX", {
      dateStyle: "short",
      timeStyle: "short",
    });
  } catch {
    return iso;
  }
}

function toast(message, type = "ok", action = null) {
  const container = $("toast-container");
  const el = document.createElement("div");
  el.className = `toast toast-${type}`;

  const msgSpan = document.createElement("span");
  msgSpan.textContent = message;
  el.appendChild(msgSpan);

  if (action) {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = "btn btn-primary btn-sm";
    btn.textContent = action.label;
    btn.addEventListener("click", () => {
      el.remove();
      action.onClick();
    });
    el.appendChild(btn);
  }

  container.appendChild(el);
  setTimeout(() => {
    el.remove();
  }, action ? 6500 : 3800);
}

// ── Escáner Externo ───────────────────────────────────────────────────────────
const scanner = new ScannerManager({
  onScan: handleExternalScan,
  onSerialStatusChange: ({ connected, label }) => {
    const btn = $("serial-connect-btn");
    const pill = $("scanner-status-pill");
    if (connected) {
      btn.textContent = "Desconectar Serial";
      pill.textContent = label;
      pill.className = "pill pill-ok";
      toast("Lector Serial conectado", "ok");
    } else {
      btn.textContent = "Conectar Serial";
      pill.textContent = "HID USB/BT listo";
      pill.className = "pill pill-info";
    }
  },
});

async function handleExternalScan(code, source) {
  const clean = code.trim();
  if (!clean) return;

  const lastBadge = $("last-scan-badge");
  lastBadge.textContent = `Último (${source.toUpperCase()}): ${clean}`;
  lastBadge.classList.remove("hidden");

  try {
    const producto = await api.buscarPorCodigo(clean);

    if (state.activeTab === "pos") {
      const added = addToCart(producto, 1);
      if (added) {
        scanner.beep("ok");
        toast(`+1 ${producto.nombre}`, "ok");
      } else {
        scanner.beep("warn");
      }
    } else if (state.activeTab === "inventory") {
      scanner.beep("ok");
      $("inv-search").value = clean;
      await loadInventory();
      openMovementModal(producto);
    } else {
      // Desde Ventas o Usuarios cambiamos a POS y agregamos el producto
      switchTab("pos");
      const added = addToCart(producto, 1);
      scanner.beep(added ? "ok" : "warn");
    }
  } catch (err) {
    if (err.status === 404) {
      scanner.beep("warn");
      toast(`Código "${clean}" no registrado`, "warn", {
        label: "Registrar producto",
        onClick: () => openProductModal(null, clean),
      });
    } else {
      scanner.beep("error");
      toast(err.message || "Error al consultar código", "error");
    }
  } finally {
    if (state.activeTab === "pos") {
      scanner.focusInputIfAllowed();
    }
  }
}

// ── Inicialización ────────────────────────────────────────────────────────────
async function init() {
  const detectedUrl = await detectInitialApiUrl();
  api.setBaseUrl(detectedUrl);
  $("api-url-input").value = detectedUrl;

  api.onUnauthorized = (msg) => {
    scanner.stop();
    showAuthView(msg);
  };

  bindEvents();
  setupScannerUI();
  setupInstallAndDownloadUI();

  if (api.token) {
    try {
      const user = await api.me();
      api.setSession(api.token, user);
      await enterApp();
      return;
    } catch {
      api.clearSession();
    }
  }

  await showAuthView();
}

function setupScannerUI() {
  scanner.attachInput($("scanner-input"));

  $("scanner-autofocus-toggle").checked = scanner.autoFocusEnabled;
  $("scanner-sound-toggle").checked = scanner.soundEnabled;

  if (scanner.isSerialSupported()) {
    $("serial-connect-btn").classList.remove("hidden");
  }
}

function setupInstallAndDownloadUI() {
  const isFileMode = window.location.protocol === "file:";
  if (isFileMode) {
    $("auth-download-link")?.classList.add("hidden");
    $("topbar-download-link")?.classList.add("hidden");
    return;
  }

  if ("serviceWorker" in navigator) {
    navigator.serviceWorker.register("/sw.js").catch(() => {});
  }

  let deferredPrompt = null;
  const installBtn = $("pwa-install-btn");

  window.addEventListener("beforeinstallprompt", (e) => {
    e.preventDefault();
    deferredPrompt = e;
    installBtn?.classList.remove("hidden");
  });

  installBtn?.addEventListener("click", async () => {
    if (!deferredPrompt) return;
    deferredPrompt.prompt();
    const { outcome } = await deferredPrompt.userChoice;
    deferredPrompt = null;
    if (outcome === "accepted") {
      installBtn.classList.add("hidden");
      toast("Libretita DB instalada en Windows", "ok");
    }
  });

  window.addEventListener("appinstalled", () => {
    installBtn?.classList.add("hidden");
    deferredPrompt = null;
  });
}

// ── Auth View ─────────────────────────────────────────────────────────────────
async function showAuthView(alertMsg = "") {
  $("app-shell").classList.add("hidden");
  $("auth-view").classList.remove("hidden");

  const alertBox = $("auth-alert");
  if (alertMsg) {
    alertBox.textContent = alertMsg;
    alertBox.classList.remove("hidden");
  } else {
    alertBox.classList.add("hidden");
  }

  $("api-status-text").textContent = "Conectando con el servidor...";
  try {
    const estado = await api.estadoAuth();
    $("api-status-text").textContent = `Servidor activo: ${api.baseUrl}`;
    if (estado.hay_usuarios) {
      $("login-form").classList.remove("hidden");
      $("register-form").classList.add("hidden");
    } else {
      $("login-form").classList.add("hidden");
      $("register-form").classList.remove("hidden");
    }
  } catch (err) {
    $("login-form").classList.remove("hidden");
    $("register-form").classList.add("hidden");
    $("api-status-text").textContent = `Sin respuesta de ${api.baseUrl} (${err.message})`;
  }
}

async function enterApp() {
  $("auth-view").classList.add("hidden");
  $("app-shell").classList.remove("hidden");

  const user = api.usuario;
  $("user-name-label").textContent = user?.nombre || "";
  $("user-role-badge").textContent = user?.rol || "empleado";
  $("tab-users-btn").classList.toggle("hidden", user?.rol !== "admin");
  $("server-pill").textContent = api.baseUrl.includes("localhost") || api.baseUrl.includes("127.0.0.1")
    ? "Local"
    : "Nube conectada";

  scanner.start();
  await refreshAll();
  switchTab("pos");
}

// ── Carga de datos ────────────────────────────────────────────────────────────
async function refreshAll() {
  await Promise.all([loadSummary(), loadCategories(), loadProducts()]);
}

async function loadSummary() {
  try {
    const res = await api.resumen();
    $("kpi-total-productos").textContent = res.total_productos;
    $("kpi-unidades").textContent = res.unidades_en_stock;
    $("kpi-valor").textContent = money(res.valor_inventario);
    $("kpi-bajo-stock").textContent = res.productos_bajo_stock;
  } catch (err) {
    toast(err.message, "error");
  }
}

async function loadCategories() {
  try {
    const cats = await api.categorias();
    state.categorias = cats;

    const optionsHtml =
      '<option value="">Todas las categorías</option>' +
      cats.map((c) => `<option value="${escapeHtml(c)}">${escapeHtml(c)}</option>`).join("");

    const posVal = $("pos-category").value;
    const invVal = $("inv-category").value;

    $("pos-category").innerHTML = optionsHtml;
    $("inv-category").innerHTML = optionsHtml;
    $("pos-category").value = posVal;
    $("inv-category").value = invVal;

    $("category-suggestions").innerHTML = cats
      .map((c) => `<option value="${escapeHtml(c)}"></option>`)
      .join("");
  } catch {
    // Silencioso si no hay categorías
  }
}

async function loadProducts() {
  const q = $("pos-search").value;
  const categoria = $("pos-category").value;
  try {
    state.productos = await api.listarProductos({ q, categoria });
    renderPosGrid();
  } catch (err) {
    toast(err.message, "error");
  }
}

async function loadInventory() {
  const q = $("inv-search").value;
  const categoria = $("inv-category").value;
  const bajoStock = $("inv-low-stock").checked;
  try {
    const list = await api.listarProductos({ q, categoria, bajoStock });
    renderInventoryTable(list);
  } catch (err) {
    toast(err.message, "error");
  }
}

async function loadSales() {
  try {
    state.ventas = await api.listarVentas();
    renderSalesTable();
  } catch (err) {
    toast(err.message, "error");
  }
}

async function loadUsers() {
  if (api.usuario?.rol !== "admin") return;
  try {
    state.usuarios = await api.listarUsuarios();
    renderUsersTable();
  } catch (err) {
    toast(err.message, "error");
  }
}

// ── Fotos autenticadas ────────────────────────────────────────────────────────
function hydrateThumbnails(container) {
  const imgs = container.querySelectorAll("img[data-foto-url]");
  imgs.forEach(async (img) => {
    const url = img.dataset.fotoUrl;
    if (!url) return;
    const blobUrl = await api.loadPhotoUrl(url);
    if (blobUrl) {
      img.src = blobUrl;
    }
  });
}

function renderThumb(p) {
  if (p.foto_url) {
    return `<img class="thumb" data-foto-url="${escapeHtml(p.foto_url)}" alt="${escapeHtml(p.nombre)}" />`;
  }
  const inicial = (p.nombre || "?").trim().charAt(0).toUpperCase();
  return `<div class="thumb">${escapeHtml(inicial)}</div>`;
}

// ── Render POS y Carrito ──────────────────────────────────────────────────────
function renderPosGrid() {
  const grid = $("pos-products-grid");
  if (!state.productos.length) {
    grid.innerHTML = `<div class="cart-empty" style="grid-column: 1 / -1;">No se encontraron productos</div>`;
    return;
  }

  grid.innerHTML = state.productos
    .map((p) => {
      const sinStock = p.stock <= 0;
      const stockClass = sinStock ? "pill-danger" : p.bajo_stock ? "pill-warn" : "pill-ok";
      return `
        <button type="button" class="pos-card" data-pos-id="${p.id}" ${sinStock ? "disabled" : ""}>
          <div class="pos-card-top">
            ${renderThumb(p)}
            <div class="pos-card-title">${escapeHtml(p.nombre)}</div>
          </div>
          <div class="pos-card-meta">
            <span class="pos-card-price">${money(p.precio)}</span>
            <span class="pill ${stockClass}">${p.stock} ${escapeHtml(p.unidad)}</span>
          </div>
          <div class="muted small">${escapeHtml(p.sku || "")}${p.codigo_barras ? " • " + escapeHtml(p.codigo_barras) : ""}</div>
        </button>
      `;
    })
    .join("");

  hydrateThumbnails(grid);
}

function addToCart(producto, qty = 1) {
  if (producto.stock <= 0) {
    toast(`"${producto.nombre}" no tiene stock disponible`, "warn");
    return false;
  }

  const existing = state.cart.find((item) => item.producto.id === producto.id);
  const currentQty = existing ? existing.cantidad : 0;
  if (currentQty + qty > producto.stock) {
    toast(`Stock máximo alcanzado para "${producto.nombre}" (${producto.stock})`, "warn");
    return false;
  }

  if (existing) {
    existing.cantidad += qty;
    existing.producto = producto;
  } else {
    state.cart.push({ producto, cantidad: qty });
  }
  renderCart();
  return true;
}

function renderCart() {
  const container = $("cart-items");
  if (!state.cart.length) {
    container.innerHTML = `
      <div class="cart-empty">
        Escanea un código de barras o haz clic en un producto del catálogo para agregarlo.
      </div>
    `;
    $("cart-count").textContent = "0";
    $("cart-total").textContent = "$0.00";
    $("cart-checkout-btn").disabled = true;
    updateCashChange();
    return;
  }

  container.innerHTML = state.cart
    .map((item, idx) => {
      const subtotal = item.producto.precio * item.cantidad;
      return `
        <div class="cart-row" data-cart-idx="${idx}">
          <div class="cart-row-head">
            <div>
              <strong>${escapeHtml(item.producto.nombre)}</strong>
              <div class="muted small">${money(item.producto.precio)} c/u · Disp: ${item.producto.stock}</div>
            </div>
            <button type="button" class="btn btn-ghost btn-sm" data-cart-action="remove" title="Quitar">✕</button>
          </div>
          <div class="cart-row-controls">
            <div class="qty-stepper">
              <button type="button" class="btn btn-secondary btn-sm" data-cart-action="dec">-</button>
              <input type="number" min="1" max="${item.producto.stock}" value="${item.cantidad}" data-cart-action="input" />
              <button type="button" class="btn btn-secondary btn-sm" data-cart-action="inc">+</button>
            </div>
            <strong>${money(subtotal)}</strong>
          </div>
        </div>
      `;
    })
    .join("");

  const totalItems = state.cart.reduce((acc, i) => acc + i.cantidad, 0);
  const totalAmount = state.cart.reduce((acc, i) => acc + i.producto.precio * i.cantidad, 0);

  $("cart-count").textContent = String(totalItems);
  $("cart-total").textContent = money(totalAmount);
  $("cart-checkout-btn").disabled = false;
  updateCashChange();
}

function updateCashChange() {
  const total = state.cart.reduce((acc, i) => acc + i.producto.precio * i.cantidad, 0);
  const cash = parseFloat($("cart-cash-input").value || "0");
  const change = cash > 0 ? Math.max(0, cash - total) : 0;
  $("cart-change").textContent = money(change);
}

async function checkoutCart() {
  if (!state.cart.length) return;
  const btn = $("cart-checkout-btn");
  btn.disabled = true;
  btn.textContent = "Procesando...";

  try {
    const items = state.cart.map((i) => ({
      producto_id: i.producto.id,
      cantidad: i.cantidad,
    }));
    const venta = await api.registrarVenta(items);

    scanner.beep("sale");
    state.cart = [];
    $("cart-cash-input").value = "";
    renderCart();

    await Promise.all([loadSummary(), loadProducts()]);
    toast(`Venta #${venta.id} registrada (${money(venta.total)})`, "ok");
    showTicketModal(venta);
  } catch (err) {
    scanner.beep("error");
    toast(err.message, "error");
  } finally {
    btn.textContent = "Finalizar venta";
    btn.disabled = state.cart.length === 0;
  }
}

// ── Render Inventario ─────────────────────────────────────────────────────────
function renderInventoryTable(list) {
  const tbody = $("inv-table-body");
  const isAdmin = api.usuario?.rol === "admin";

  if (!list.length) {
    tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center; padding: 1.5rem;">Sin resultados</td></tr>`;
    return;
  }

  tbody.innerHTML = list
    .map((p) => {
      const stockClass = p.stock <= 0 ? "pill-danger" : p.bajo_stock ? "pill-warn" : "pill-ok";
      return `
        <tr data-prod-id="${p.id}">
          <td>
            <div class="prod-cell">
              ${renderThumb(p)}
              <div>
                <strong>${escapeHtml(p.nombre)}</strong>
                ${p.alias ? `<div class="muted small">${escapeHtml(p.alias)}</div>` : ""}
              </div>
            </div>
          </td>
          <td>
            <div class="code-stack">
              <span>${escapeHtml(p.sku || "")}</span>
              ${p.codigo_barras ? `<span class="muted">${escapeHtml(p.codigo_barras)}</span>` : ""}
            </div>
          </td>
          <td>${escapeHtml(p.categoria)}</td>
          <td><strong>${money(p.precio)}</strong></td>
          <td>
            <span class="pill ${stockClass}">${p.stock} ${escapeHtml(p.unidad)}</span>
            <div class="muted small">Mín: ${p.stock_minimo}</div>
          </td>
          <td class="text-right">
            <div class="row-gap" style="justify-content:flex-end;">
              <button type="button" class="btn btn-secondary btn-sm" data-inv-action="mov">Movimientos</button>
              <button type="button" class="btn btn-secondary btn-sm" data-inv-action="edit">Editar</button>
              ${isAdmin ? `<button type="button" class="btn btn-danger btn-sm" data-inv-action="del">Eliminar</button>` : ""}
            </div>
          </td>
        </tr>
      `;
    })
    .join("");

  hydrateThumbnails(tbody);
}

// ── Render Ventas y Ticket ────────────────────────────────────────────────────
function renderSalesTable() {
  const tbody = $("sales-table-body");
  if (!state.ventas.length) {
    tbody.innerHTML = `<tr><td colspan="6" class="muted" style="text-align:center; padding: 1.5rem;">Aún no hay ventas registradas</td></tr>`;
    return;
  }

  tbody.innerHTML = state.ventas
    .map((v) => {
      const count = v.detalles.reduce((acc, d) => acc + d.cantidad, 0);
      return `
        <tr>
          <td><strong>#${v.id}</strong></td>
          <td>${escapeHtml(formatDate(v.fecha))}</td>
          <td>${escapeHtml(v.usuario_nombre || "—")}</td>
          <td>${count} pzas (${v.detalles.length} prod.)</td>
          <td><strong>${money(v.total)}</strong></td>
          <td class="text-right">
            <button type="button" class="btn btn-secondary btn-sm" data-sale-id="${v.id}">Ver ticket</button>
          </td>
        </tr>
      `;
    })
    .join("");
}

function showTicketModal(venta) {
  const lines = venta.detalles
    .map(
      (d) => `
      <div class="ticket-line">
        <span>${d.cantidad}x ${escapeHtml(d.nombre_producto)}</span>
        <span>${money(d.subtotal)}</span>
      </div>
    `
    )
    .join("");

  $("ticket-content").innerHTML = `
    <h4>LIBRETITA DB</h4>
    <div style="text-align:center;" class="muted small">Ticket de venta #${venta.id}</div>
    <div style="text-align:center;" class="muted small">${escapeHtml(formatDate(venta.fecha))}</div>
    <div style="text-align:center;" class="muted small">Atendió: ${escapeHtml(venta.usuario_nombre || "Caja")}</div>
    <div class="ticket-divider"></div>
    ${lines}
    <div class="ticket-divider"></div>
    <div class="ticket-line" style="font-size:1.05rem;">
      <strong>TOTAL</strong>
      <strong>${money(venta.total)}</strong>
    </div>
    <div style="text-align:center; margin-top:0.8rem;" class="muted small">¡Gracias por su compra!</div>
  `;

  openModal("ticket-modal");
}

// ── Render Usuarios ───────────────────────────────────────────────────────────
function renderUsersTable() {
  const tbody = $("users-table-body");
  const meId = api.usuario?.id;

  tbody.innerHTML = state.usuarios
    .map((u) => {
      const isSelf = u.id === meId;
      return `
        <tr>
          <td><strong>${escapeHtml(u.nombre)}</strong></td>
          <td>${escapeHtml(u.email)}</td>
          <td><span class="badge">${escapeHtml(u.rol)}</span></td>
          <td>
            <span class="pill ${u.activo ? "pill-ok" : "pill-danger"}">
              ${u.activo ? "Activo" : "Inactivo"}
            </span>
          </td>
          <td class="text-right">
            <button
              type="button"
              class="btn ${u.activo ? "btn-danger" : "btn-success"} btn-sm"
              data-user-toggle="${u.id}"
              data-user-next="${!u.activo}"
              ${isSelf ? "disabled title='No puedes desactivar tu propia cuenta'" : ""}
            >
              ${u.activo ? "Desactivar" : "Activar"}
            </button>
          </td>
        </tr>
      `;
    })
    .join("");
}

// ── Modales ───────────────────────────────────────────────────────────────────
function openModal(id) {
  $(id).classList.remove("hidden");
}

function closeModal(id) {
  $(id).classList.add("hidden");
  if (state.activeTab === "pos") {
    scanner.focusInputIfAllowed();
  }
}

function openProductModal(producto = null, prefilledBarcode = "") {
  const isEdit = Boolean(producto);
  $("product-modal-title").textContent = isEdit ? `Editar: ${producto.nombre}` : "Nuevo producto";
  $("prod-id").value = isEdit ? producto.id : "";
  $("prod-nombre").value = isEdit ? producto.nombre : "";
  $("prod-codigo").value = isEdit ? producto.codigo_barras || "" : prefilledBarcode;
  $("prod-categoria").value = isEdit ? producto.categoria : "General";
  $("prod-alias").value = isEdit ? producto.alias || "" : "";
  $("prod-precio").value = isEdit ? producto.precio : "0";
  $("prod-stock").value = isEdit ? producto.stock : "0";
  $("prod-stock-min").value = isEdit ? producto.stock_minimo : "0";
  $("prod-unidad").value = isEdit ? producto.unidad : "pieza";
  $("prod-foto").value = "";

  $("prod-stock-wrap").classList.toggle("hidden", isEdit);
  $("prod-stock").required = !isEdit;

  openModal("product-modal");
  $("prod-nombre").focus();
}

async function openMovementModal(producto) {
  $("mov-prod-id").value = producto.id;
  $("mov-modal-title").textContent = `Movimientos: ${producto.nombre}`;
  $("mov-modal-subtitle").textContent = `SKU: ${producto.sku} · Stock actual: ${producto.stock} ${producto.unidad}`;
  $("mov-cantidad").value = "1";
  $("mov-nota").value = "";
  openModal("movement-modal");
  await loadMovementHistory(producto.id);
}

async function loadMovementHistory(productoId) {
  const tbody = $("mov-history-body");
  tbody.innerHTML = `<tr><td colspan="4" class="muted">Cargando...</td></tr>`;
  try {
    const movs = await api.listarMovimientos(productoId);
    if (!movs.length) {
      tbody.innerHTML = `<tr><td colspan="4" class="muted">Sin movimientos</td></tr>`;
      return;
    }
    tbody.innerHTML = movs
      .map((m) => {
        const cls = m.tipo === "entrada" ? "pill-ok" : m.tipo === "salida" ? "pill-danger" : "pill-info";
        return `
          <tr>
            <td>${escapeHtml(formatDate(m.fecha))}</td>
            <td><span class="pill ${cls}">${escapeHtml(m.tipo)}</span></td>
            <td><strong>${m.cantidad}</strong></td>
            <td>${escapeHtml(m.nota || "—")}</td>
          </tr>
        `;
      })
      .join("");
  } catch (err) {
    tbody.innerHTML = `<tr><td colspan="4" class="muted">${escapeHtml(err.message)}</td></tr>`;
  }
}

// ── Navegación entre pestañas ─────────────────────────────────────────────────
function switchTab(tabName) {
  state.activeTab = tabName;
  document.querySelectorAll(".tab").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.tab === tabName);
  });

  $("view-pos").classList.toggle("hidden", tabName !== "pos");
  $("view-inventory").classList.toggle("hidden", tabName !== "inventory");
  $("view-sales").classList.toggle("hidden", tabName !== "sales");
  $("view-users").classList.toggle("hidden", tabName !== "users");

  if (tabName === "pos") {
    loadProducts();
    scanner.focusInputIfAllowed();
  } else if (tabName === "inventory") {
    loadInventory();
  } else if (tabName === "sales") {
    loadSales();
  } else if (tabName === "users") {
    loadUsers();
  }
}

// ── Event Listeners ───────────────────────────────────────────────────────────
function bindEvents() {
  // Login
  $("login-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const btn = $("login-submit");
    btn.disabled = true;
    btn.textContent = "Entrando...";
    $("auth-alert").classList.add("hidden");
    try {
      const data = await api.login($("login-email").value, $("login-password").value);
      api.setSession(data.access_token, data.usuario);
      await enterApp();
    } catch (err) {
      $("auth-alert").textContent = err.message;
      $("auth-alert").classList.remove("hidden");
    } finally {
      btn.disabled = false;
      btn.textContent = "Entrar";
    }
  });

  // Registro inicial
  $("register-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const btn = $("reg-submit");
    btn.disabled = true;
    $("auth-alert").classList.add("hidden");
    try {
      const data = await api.registroInicial({
        nombre: $("reg-name").value,
        email: $("reg-email").value,
        password: $("reg-password").value,
        rol: "admin",
      });
      api.setSession(data.access_token, data.usuario);
      await enterApp();
    } catch (err) {
      $("auth-alert").textContent = err.message;
      $("auth-alert").classList.remove("hidden");
    } finally {
      btn.disabled = false;
    }
  });

  // Config servidor API
  $("api-url-save").addEventListener("click", async () => {
    const clean = setSavedApiUrl($("api-url-input").value);
    api.setBaseUrl(clean || DEFAULT_CLOUD_URL);
    await showAuthView();
  });

  $("api-url-reset").addEventListener("click", async () => {
    setSavedApiUrl("");
    api.setBaseUrl(DEFAULT_CLOUD_URL);
    $("api-url-input").value = DEFAULT_CLOUD_URL;
    await showAuthView();
  });

  // Logout
  $("logout-btn").addEventListener("click", () => {
    scanner.stop();
    api.clearSession();
    state.cart = [];
    renderCart();
    showAuthView();
  });

  // Pestañas
  document.querySelectorAll(".tab").forEach((btn) => {
    btn.addEventListener("click", () => switchTab(btn.dataset.tab));
  });

  // KPI Bajo stock → abre Inventario filtrado
  $("kpi-bajo-card").addEventListener("click", () => {
    $("inv-low-stock").checked = true;
    switchTab("inventory");
  });

  // Escáner controles
  $("scanner-submit-btn").addEventListener("click", () => {
    const code = $("scanner-input").value.trim();
    if (code) {
      $("scanner-input").value = "";
      handleExternalScan(code, "manual");
    }
  });

  $("scanner-autofocus-toggle").addEventListener("change", (e) => {
    scanner.setAutoFocusEnabled(e.target.checked);
    if (e.target.checked && state.activeTab === "pos") {
      scanner.forceFocusInput();
    }
  });

  $("scanner-sound-toggle").addEventListener("change", (e) => {
    scanner.setSoundEnabled(e.target.checked);
    if (e.target.checked) scanner.beep("ok");
  });

  $("serial-connect-btn").addEventListener("click", async () => {
    try {
      await scanner.toggleSerial(9600);
    } catch (err) {
      toast(err.message, "error");
    }
  });

  // POS búsqueda y clic en catálogo
  let posTimer = null;
  $("pos-search").addEventListener("input", () => {
    clearTimeout(posTimer);
    posTimer = setTimeout(loadProducts, 250);
  });
  $("pos-category").addEventListener("change", loadProducts);

  $("pos-products-grid").addEventListener("click", (e) => {
    const card = e.target.closest("[data-pos-id]");
    if (!card) return;
    const id = Number(card.dataset.posId);
    const prod = state.productos.find((p) => p.id === id);
    if (prod && addToCart(prod, 1)) {
      scanner.beep("ok");
      scanner.focusInputIfAllowed();
    }
  });

  // Carrito eventos
  $("cart-clear-btn").addEventListener("click", () => {
    state.cart = [];
    $("cart-cash-input").value = "";
    renderCart();
    scanner.focusInputIfAllowed();
  });

  $("cart-items").addEventListener("click", (e) => {
    const btn = e.target.closest("[data-cart-action]");
    if (!btn) return;
    const row = btn.closest("[data-cart-idx]");
    if (!row) return;
    const idx = Number(row.dataset.cartIdx);
    const item = state.cart[idx];
    if (!item) return;

    const action = btn.dataset.cartAction;
    if (action === "inc") {
      if (item.cantidad < item.producto.stock) item.cantidad++;
      else toast("Stock máximo alcanzado", "warn");
    } else if (action === "dec") {
      item.cantidad--;
      if (item.cantidad <= 0) state.cart.splice(idx, 1);
    } else if (action === "remove") {
      state.cart.splice(idx, 1);
    }
    renderCart();
  });

  $("cart-items").addEventListener("change", (e) => {
    if (e.target.dataset.cartAction !== "input") return;
    const row = e.target.closest("[data-cart-idx]");
    const idx = Number(row.dataset.cartIdx);
    const item = state.cart[idx];
    if (!item) return;
    let val = parseInt(e.target.value, 10);
    if (isNaN(val) || val < 1) val = 1;
    if (val > item.producto.stock) {
      val = item.producto.stock;
      toast(`Máximo disponible: ${item.producto.stock}`, "warn");
    }
    item.cantidad = val;
    renderCart();
  });

  $("cart-cash-input").addEventListener("input", updateCashChange);
  $("cart-checkout-btn").addEventListener("click", checkoutCart);

  // Inventario filtros y acciones
  let invTimer = null;
  $("inv-search").addEventListener("input", () => {
    clearTimeout(invTimer);
    invTimer = setTimeout(loadInventory, 250);
  });
  $("inv-category").addEventListener("change", loadInventory);
  $("inv-low-stock").addEventListener("change", loadInventory);
  $("inv-refresh-btn").addEventListener("click", () => {
    refreshAll();
    loadInventory();
  });
  $("inv-new-btn").addEventListener("click", () => openProductModal());

  $("inv-table-body").addEventListener("click", async (e) => {
    const btn = e.target.closest("[data-inv-action]");
    if (!btn) return;
    const tr = btn.closest("tr[data-prod-id]");
    const id = Number(tr.dataset.prodId);
    const action = btn.dataset.invAction;

    try {
      if (action === "del") {
        if (!confirm("¿Eliminar este producto permanentemente?")) return;
        await api.eliminarProducto(id);
        toast("Producto eliminado", "ok");
        await Promise.all([loadSummary(), loadCategories(), loadInventory(), loadProducts()]);
      } else {
        const prod = await api.obtenerProducto(id);
        if (action === "edit") openProductModal(prod);
        else if (action === "mov") openMovementModal(prod);
      }
    } catch (err) {
      toast(err.message, "error");
    }
  });

  // Guardar producto (crear o editar + foto)
  $("product-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const btn = $("prod-submit-btn");
    btn.disabled = true;

    const id = $("prod-id").value;
    const payload = {
      nombre: $("prod-nombre").value.trim(),
      codigo_barras: $("prod-codigo").value.trim() || null,
      categoria: $("prod-categoria").value.trim() || "General",
      alias: $("prod-alias").value.trim(),
      precio: parseFloat($("prod-precio").value || "0"),
      stock_minimo: parseInt($("prod-stock-min").value || "0", 10),
      unidad: $("prod-unidad").value.trim() || "pieza",
    };

    try {
      let saved;
      if (id) {
        saved = await api.actualizarProducto(Number(id), payload);
      } else {
        payload.stock = parseInt($("prod-stock").value || "0", 10);
        saved = await api.crearProducto(payload);
      }

      const file = $("prod-foto").files[0];
      if (file) {
        await api.subirFoto(saved.id, file);
      }

      closeModal("product-modal");
      toast(id ? "Producto actualizado" : `Producto ${saved.sku} creado`, "ok");
      await Promise.all([loadSummary(), loadCategories(), loadProducts(), loadInventory()]);
    } catch (err) {
      toast(err.message, "error");
    } finally {
      btn.disabled = false;
    }
  });

  // Registrar movimiento
  $("movement-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const id = Number($("mov-prod-id").value);
    const datos = {
      tipo: $("mov-tipo").value,
      cantidad: parseInt($("mov-cantidad").value || "0", 10),
      nota: $("mov-nota").value.trim(),
    };
    try {
      const updated = await api.registrarMovimiento(id, datos);
      $("mov-modal-subtitle").textContent = `SKU: ${updated.sku} · Stock actual: ${updated.stock} ${updated.unidad}`;
      $("mov-nota").value = "";
      toast("Movimiento registrado", "ok");
      await Promise.all([loadMovementHistory(id), loadSummary(), loadInventory(), loadProducts()]);
    } catch (err) {
      toast(err.message, "error");
    }
  });

  // Ventas
  $("sales-refresh-btn").addEventListener("click", loadSales);
  $("sales-table-body").addEventListener("click", async (e) => {
    const btn = e.target.closest("[data-sale-id]");
    if (!btn) return;
    try {
      const venta = await api.obtenerVenta(Number(btn.dataset.saleId));
      showTicketModal(venta);
    } catch (err) {
      toast(err.message, "error");
    }
  });

  $("ticket-print-btn").addEventListener("click", () => window.print());

  // Usuarios
  $("user-new-btn").addEventListener("click", () => {
    $("user-form").reset();
    openModal("user-modal");
  });

  $("user-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    try {
      await api.crearUsuario({
        nombre: $("usr-nombre").value.trim(),
        email: $("usr-email").value.trim(),
        password: $("usr-password").value,
        rol: $("usr-rol").value,
      });
      closeModal("user-modal");
      toast("Usuario creado", "ok");
      await loadUsers();
    } catch (err) {
      toast(err.message, "error");
    }
  });

  $("users-table-body").addEventListener("click", async (e) => {
    const btn = e.target.closest("[data-user-toggle]");
    if (!btn) return;
    const id = Number(btn.dataset.userToggle);
    const next = btn.dataset.userNext === "true";
    try {
      await api.activarUsuario(id, next);
      toast(next ? "Usuario activado" : "Usuario desactivado", "ok");
      await loadUsers();
    } catch (err) {
      toast(err.message, "error");
    }
  });

  // Cerrar modales
  document.querySelectorAll(".modal-close").forEach((btn) => {
    btn.addEventListener("click", () => closeModal(btn.dataset.close));
  });
  document.querySelectorAll(".modal-backdrop").forEach((backdrop) => {
    backdrop.addEventListener("click", (e) => {
      if (e.target === backdrop) closeModal(backdrop.id);
    });
  });
}

init();
