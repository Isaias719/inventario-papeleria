package mx.papeleria.inventario

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/**
 * Alta y edición de productos. [id] = -1 crea uno nuevo. Si se llega desde el escáner,
 * [codigoInicial] trae el código de barras leído.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormScreen(
    id: Int,
    codigoInicial: String?,
    categorias: List<String>,
    onVolver: () -> Unit,
    onGuardado: (Int) -> Unit,
) {
    val contexto = LocalContext.current
    val scope = rememberCoroutineScope()
    val esNuevo = id < 0

    var nombre by remember { mutableStateOf("") }
    var alias by remember { mutableStateOf("") }
    var categoria by remember { mutableStateOf("General") }
    var precio by remember { mutableStateOf("") }
    var stock by remember { mutableStateOf("0") }
    var stockMinimo by remember { mutableStateOf("0") }
    var unidad by remember { mutableStateOf("pieza") }
    var codigo by remember { mutableStateOf(codigoInicial.orEmpty()) }
    var fotoActual by remember { mutableStateOf<String?>(null) }
    var fotoNueva by remember { mutableStateOf<ByteArray?>(null) }
    var guardando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // Al editar, se cargan los datos actuales del producto.
    LaunchedEffect(id) {
        if (esNuevo) return@LaunchedEffect
        safe { Net.api.obtener(id) }
            .onSuccess { p ->
                nombre = p.nombre
                alias = p.alias
                categoria = p.categoria
                precio = p.precio.toString()
                stock = p.stock.toString()
                stockMinimo = p.stockMinimo.toString()
                unidad = p.unidad
                codigo = p.codigoBarras.orEmpty()
                fotoActual = p.fotoUrl
            }
            .onFailure { error = mensaje(it) }
    }

    // --- Cámara para la foto del producto ---
    val archivoFoto = remember {
        File(File(contexto.cacheDir, "fotos").apply { mkdirs() }, "captura.jpg")
    }
    val uriFoto = remember {
        FileProvider.getUriForFile(contexto, "${contexto.packageName}.fileprovider", archivoFoto)
    }
    val tomarFoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) {
            scope.launch {
                runCatching { withContext(Dispatchers.Default) { comprimirFoto(archivoFoto) } }
                    .onSuccess { fotoNueva = it }
                    .onFailure { error = mensaje(it) }
            }
        }
    }
    val pedirPermisoCamara = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) tomarFoto.launch(uriFoto) else error = "Sin permiso de cámara no se puede tomar la foto"
    }
    fun abrirCamara() {
        val concedido = ContextCompat.checkSelfPermission(contexto, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (concedido) tomarFoto.launch(uriFoto) else pedirPermisoCamara.launch(Manifest.permission.CAMERA)
    }

    fun guardar() {
        val precioNum = precio.replace(',', '.').toDoubleOrNull()
        val stockNum = stock.toIntOrNull()
        val minimoNum = stockMinimo.toIntOrNull()
        error = when {
            nombre.isBlank() -> "Escribe el nombre del producto"
            precioNum == null || precioNum < 0 -> "El precio no es válido"
            stockNum == null || stockNum < 0 -> "El stock no es válido"
            minimoNum == null || minimoNum < 0 -> "El stock mínimo no es válido"
            else -> null
        }
        if (error != null) return

        val datos = ProductoIn(
            codigoBarras = codigo.trim().ifEmpty { null },
            nombre = nombre.trim(),
            alias = alias.trim(),
            categoria = categoria.trim().ifEmpty { "General" },
            precio = precioNum!!,
            stock = stockNum!!,
            stockMinimo = minimoNum!!,
            unidad = unidad.trim().ifEmpty { "pieza" },
        )
        scope.launch {
            guardando = true
            safe {
                val producto = if (esNuevo) Net.api.crear(datos) else Net.api.actualizar(id, datos)
                fotoNueva?.let { bytes ->
                    val cuerpo = bytes.toRequestBody("image/jpeg".toMediaType())
                    Net.api.subirFoto(producto.id, MultipartBody.Part.createFormData("foto", "foto.jpg", cuerpo))
                }
                producto
            }
                .onSuccess { onGuardado(it.id) }
                .onFailure { error = mensaje(it) }
            guardando = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (esNuevo) "Nuevo producto" else "Editar producto") },
                navigationIcon = {
                    IconButton(onClick = onVolver) { Icon(Icons.Default.ArrowBack, "Volver") }
                },
            )
        },
    ) { margen ->
        Column(
            Modifier.padding(margen).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Foto: la nueva (si se acaba de tomar) o la que ya tiene guardada
            val bytes = fotoNueva
            if (bytes != null) {
                val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap() }
                Image(
                    bitmap = bitmap,
                    contentDescription = "Foto nueva",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(200.dp),
                )
            } else if (fotoActual != null) {
                AsyncImage(
                    model = Net.urlFoto(fotoActual!!),
                    contentDescription = "Foto actual",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(200.dp),
                )
            }
            OutlinedButton(onClick = { abrirCamara() }, modifier = Modifier.fillMaxWidth()) {
                Text(if (bytes != null || fotoActual != null) "Cambiar foto" else "Tomar foto del producto")
            }

            OutlinedTextField(
                value = nombre,
                onValueChange = { nombre = it },
                label = { Text("Nombre *") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = alias,
                onValueChange = { alias = it },
                label = { Text("Otros nombres para buscarlo (ej. libreta, colores)") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = categoria,
                onValueChange = { categoria = it },
                label = { Text("Categoría") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (categorias.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    categorias.forEach { c ->
                        AssistChip(onClick = { categoria = c }, label = { Text(c) })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = precio,
                    onValueChange = { precio = it },
                    label = { Text("Precio *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = unidad,
                    onValueChange = { unidad = it },
                    label = { Text("Unidad") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (esNuevo) {
                    OutlinedTextField(
                        value = stock,
                        onValueChange = { stock = it.filter(Char::isDigit).take(6) },
                        label = { Text("Stock inicial") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = stockMinimo,
                    onValueChange = { stockMinimo = it.filter(Char::isDigit).take(6) },
                    label = { Text("Stock mínimo (alerta)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                value = codigo,
                onValueChange = { codigo = it },
                label = { Text("Código de barras (déjalo vacío si no trae)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!esNuevo) {
                Text(
                    "El stock se cambia con Entrada, Salida o Ajustar en la pantalla del producto.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = { guardar() },
                enabled = !guardando,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (guardando) "Guardando…" else "Guardar") }
        }
    }
}
