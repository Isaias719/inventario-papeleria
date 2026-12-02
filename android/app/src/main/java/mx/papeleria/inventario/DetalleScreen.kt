package mx.papeleria.inventario

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.print.PrintHelper
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetalleScreen(
    id: Int,
    onVolver: () -> Unit,
    onEditar: (Int) -> Unit,
    onAgregarAlCarrito: ((Producto) -> Unit)? = null,
) {
    val contexto = LocalContext.current
    val scope = rememberCoroutineScope()
    var agregadoMsg by remember { mutableStateOf<String?>(null) }

    var producto by remember { mutableStateOf<Producto?>(null) }
    var historial by remember { mutableStateOf<List<Movimiento>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var tipoMovimiento by remember { mutableStateOf<String?>(null) }
    var confirmarBorrado by remember { mutableStateOf(false) }

    suspend fun recargar() {
        safe { Net.api.obtener(id) }
            .onSuccess { producto = it; error = null }
            .onFailure { error = mensaje(it) }
        safe { Net.api.movimientos(id) }.onSuccess { historial = it }
    }
    LaunchedEffect(id) { recargar() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(producto?.nombre ?: "Producto", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onVolver) { Icon(Icons.Default.ArrowBack, "Volver") }
                },
                actions = {
                    IconButton(onClick = { onEditar(id) }) { Icon(Icons.Default.Edit, "Editar") }
                    // Solo el administrador puede borrar productos (el servidor también lo exige).
                    if (Sesion.esAdmin) {
                        IconButton(onClick = { confirmarBorrado = true }) { Icon(Icons.Default.Delete, "Eliminar") }
                    }
                },
            )
        },
    ) { margen ->
        val p = producto
        Column(
            Modifier.padding(margen).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (p == null) return@Column

            if (p.fotoUrl != null) {
                AsyncImage(
                    model = Net.urlFoto(p.fotoUrl),
                    contentDescription = p.nombre,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                )
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "${p.stock} ${p.unidad}",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (p.bajoStock) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface,
                    )
                    if (p.bajoStock) {
                        Text("Stock bajo (mínimo ${p.stockMinimo})", color = MaterialTheme.colorScheme.error)
                    }
                    Text("Precio: $${"%.2f".format(p.precio)}")
                    Text("Categoría: ${p.categoria}")
                    Text("SKU interno: ${p.sku}")
                    Text("Código de barras: ${p.codigoBarras ?: "sin código (usa la etiqueta QR)"}")
                    if (p.alias.isNotBlank()) Text("También se busca como: ${p.alias}")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onAgregarAlCarrito != null) {
                    FilledTonalButton(
                        onClick = {
                            onAgregarAlCarrito(p)
                            agregadoMsg = "¡'${p.nombre}' agregado a la venta!"
                        },
                        enabled = p.stock > 0,
                    ) { Text("🛒 Vender") }
                }
                Button(onClick = { tipoMovimiento = "entrada" }) { Text("Entrada") }
                Button(onClick = { tipoMovimiento = "salida" }) { Text("Salida") }
                OutlinedButton(onClick = { tipoMovimiento = "ajuste" }) { Text("Ajustar") }
            }
            agregadoMsg?.let {
                Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            }

            Text("Etiqueta QR", style = MaterialTheme.typography.titleMedium)
            val etiqueta = remember(p.sku, p.nombre) { etiquetaBitmap(p.nombre, p.sku) }
            Image(
                bitmap = etiqueta.asImageBitmap(),
                contentDescription = "Etiqueta QR de ${p.sku}",
                modifier = Modifier.size(200.dp).align(Alignment.CenterHorizontally),
            )
            OutlinedButton(
                onClick = {
                    PrintHelper(contexto).apply { scaleMode = PrintHelper.SCALE_MODE_FIT }
                        .printBitmap("Etiqueta ${p.sku}", etiqueta)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Imprimir etiqueta") }

            if (historial.isNotEmpty()) {
                Text("Últimos movimientos", style = MaterialTheme.typography.titleMedium)
                historial.take(10).forEach { m ->
                    val signo = when (m.tipo) {
                        "entrada" -> "+"
                        "salida" -> "-"
                        else -> "="
                    }
                    Text(
                        "$signo${m.cantidad}  ${m.tipo}  ·  ${m.fecha.take(10)}" +
                            if (m.nota.isNotBlank()) "  ·  ${m.nota}" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    tipoMovimiento?.let { tipo ->
        MovimientoDialog(
            tipo = tipo,
            onCancelar = { tipoMovimiento = null },
            onConfirmar = { cantidad, nota ->
                tipoMovimiento = null
                scope.launch {
                    safe { Net.api.mover(id, MovimientoIn(tipo, cantidad, nota)) }
                        .onSuccess { recargar() }
                        .onFailure { error = mensaje(it) }
                }
            },
        )
    }

    if (confirmarBorrado) {
        AlertDialog(
            onDismissRequest = { confirmarBorrado = false },
            title = { Text("¿Eliminar producto?") },
            text = { Text("Se borrará ${producto?.nombre} junto con su historial. No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmarBorrado = false
                    scope.launch {
                        safe { Net.api.eliminar(id) }
                            .onSuccess { onVolver() }
                            .onFailure { error = mensaje(it) }
                    }
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { confirmarBorrado = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun MovimientoDialog(
    tipo: String,
    onCancelar: () -> Unit,
    onConfirmar: (Int, String) -> Unit,
) {
    var cantidad by remember { mutableStateOf("") }
    var nota by remember { mutableStateOf("") }
    val titulo = when (tipo) {
        "entrada" -> "Entrada de mercancía"
        "salida" -> "Salida / venta"
        else -> "Ajustar stock"
    }
    val etiqueta = if (tipo == "ajuste") "Nuevo stock total" else "Cantidad"
    val valor = cantidad.toIntOrNull()

    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(titulo) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = cantidad,
                    onValueChange = { cantidad = it.filter(Char::isDigit).take(6) },
                    label = { Text(etiqueta) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = nota,
                    onValueChange = { nota = it },
                    label = { Text("Nota (opcional)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirmar(valor ?: 0, nota) },
                enabled = valor != null && (tipo == "ajuste" || valor > 0),
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onCancelar) { Text("Cancelar") } },
    )
}
