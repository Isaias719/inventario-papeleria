package mx.papeleria.inventario

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
