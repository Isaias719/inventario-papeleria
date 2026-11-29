package mx.papeleria.inventario

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Item en el carrito de venta actual */
data class ItemCarrito(
    val producto: Producto,
    val cantidad: Int,
) {
    val subtotal: Double get() = producto.precio * cantidad
}

/** Estado de la pantalla principal: texto de búsqueda, filtros y resultados. */
class InventarioViewModel : ViewModel() {
    var productos by mutableStateOf<List<Producto>>(emptyList())
        private set
    var categorias by mutableStateOf<List<String>>(emptyList())
        private set
    var cargando by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    var query by mutableStateOf("")
    var categoriaSel by mutableStateOf<String?>(null)
    var soloBajoStock by mutableStateOf(false)

    // ---- Carrito de compra / Nueva venta ----
    var carrito by mutableStateOf<List<ItemCarrito>>(emptyList())
        private set

    val totalCarrito: Double
        get() = carrito.sumOf { it.subtotal }

    val totalArticulosCarrito: Int
        get() = carrito.sumOf { it.cantidad }

    fun agregarAlCarrito(producto: Producto, cantidad: Int = 1): String? {
        if (producto.stock <= 0) {
            return "El producto '${producto.nombre}' no tiene existencias disponibles"
        }
        val existente = carrito.find { it.producto.id == producto.id }
        val nuevaCantidad = (existente?.cantidad ?: 0) + cantidad
        if (nuevaCantidad > producto.stock) {
            return "Solo hay ${producto.stock} piezas disponibles de '${producto.nombre}'"
        }
        carrito = if (existente != null) {
            carrito.map {
                if (it.producto.id == producto.id) it.copy(cantidad = nuevaCantidad) else it
            }
        } else {
            carrito + ItemCarrito(producto, cantidad)
        }
        return null
    }

    fun cambiarCantidad(productoId: Int, delta: Int): String? {
        val item = carrito.find { it.producto.id == productoId } ?: return null
        val nuevaCantidad = item.cantidad + delta
        if (nuevaCantidad <= 0) {
            removerDelCarrito(productoId)
            return null
        }
        if (nuevaCantidad > item.producto.stock) {
            return "Solo hay ${item.producto.stock} piezas disponibles"
        }
        carrito = carrito.map {
            if (it.producto.id == productoId) it.copy(cantidad = nuevaCantidad) else it
        }
        return null
    }

    fun removerDelCarrito(productoId: Int) {
        carrito = carrito.filterNot { it.producto.id == productoId }
    }

    fun vaciarCarrito() {
        carrito = emptyList()
    }

    suspend fun finalizarVenta(): Result<VentaOut> {
        if (carrito.isEmpty()) {
            return Result.failure(IllegalStateException("El carrito está vacío"))
        }
        val payload = VentaIn(
            items = carrito.map { ItemVentaIn(productoId = it.producto.id, cantidad = it.cantidad) }
        )
        val resultado = safe { Net.api.registrarVenta(payload) }
        resultado.onSuccess {
            vaciarCarrito()
            buscar() // Refresca existencias en tiempo real
        }
        return resultado
    }

    private var trabajo: Job? = null

    /** [retraso] sirve para no consultar el servidor con cada letra que se escribe. */
    fun buscar(retraso: Long = 0) {
        trabajo?.cancel()
        trabajo = viewModelScope.launch {
            if (retraso > 0) delay(retraso)
            cargando = true
            val resultado = safe {
                Net.api.listar(
                    q = query.trim().ifEmpty { null },
                    categoria = categoriaSel,
                    bajoStock = if (soloBajoStock) true else null,
                )
            }
            resultado
                .onSuccess {
                    productos = it
                    error = null
                }
                .onFailure { error = mensaje(it) }
            safe { Net.api.categorias() }.onSuccess { categorias = it }
            cargando = false
        }
    }
}
