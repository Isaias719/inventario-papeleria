package mx.papeleria.inventario

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

/**
 * Escanea códigos de barras del fabricante y los QR de las etiquetas propias (SKU).
 * Si el código no existe en el inventario, ofrece registrar el producto o buscarlo por nombre.
 */
@Composable
fun EscanerScreen(
    onVolver: () -> Unit,
    onEncontrado: (Int) -> Unit,
    onNuevo: (String) -> Unit,
    onProducto: ((Producto) -> Unit)? = null,
) {
    val contexto = LocalContext.current
    var permiso by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(contexto, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val pedirPermiso = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permiso = it
    }
    LaunchedEffect(Unit) {
        if (!permiso) pedirPermiso.launch(Manifest.permission.CAMERA)
    }

    var codigo by remember { mutableStateOf<String?>(null) }
    var noRegistrado by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    // Cuando la cámara lee un código, se consulta en el servidor.
    LaunchedEffect(codigo) {
        val leido = codigo ?: return@LaunchedEffect
        safe { Net.api.porCodigo(leido) }
            .onSuccess { respuesta ->
                val producto = respuesta.body()
                when {
                    respuesta.isSuccessful && producto != null -> {
                        if (onProducto != null) {
                            onProducto(producto)
                        } else {
                            onEncontrado(producto.id)
                        }
                    }
                    respuesta.code() == 404 -> noRegistrado = leido
                    else -> {
                        error = "Error del servidor (${respuesta.code()})"
                        codigo = null
                    }
                }
            }
            .onFailure {
                error = mensaje(it)
                codigo = null
            }
    }

    Box(Modifier.fillMaxSize()) {
        if (permiso) {
            CamaraEscaner(activo = codigo == null) { codigo = it }
            Text(
                error ?: "Apunta al código de barras o al QR de la etiqueta",
                color = if (error != null) MaterialTheme.colorScheme.errorContainer else Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(12.dp),
            )
        } else {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Para escanear productos la app necesita usar la cámara.")
                Button(
                    onClick = { pedirPermiso.launch(Manifest.permission.CAMERA) },
                    modifier = Modifier.padding(top = 16.dp),
                ) { Text("Dar permiso de cámara") }
            }
        }
        Button(
            onClick = onVolver,
            modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
        ) { Text("Volver") }
    }

    noRegistrado?.let { leido ->
        AlertDialog(
            onDismissRequest = {
                noRegistrado = null
                codigo = null
            },
            title = { Text("Código no registrado") },
            text = { Text("El código $leido todavía no está en el inventario.") },
            confirmButton = { TextButton(onClick = { onNuevo(leido) }) { Text("Registrar producto") } },
            dismissButton = { TextButton(onClick = onVolver) { Text("Buscar por nombre") } },
        )
    }
}

@Composable
private fun CamaraEscaner(activo: Boolean, onCodigo: (String) -> Unit) {
    val contexto = LocalContext.current
    val dueno = LocalLifecycleOwner.current
    val activoActual = rememberUpdatedState(activo)
    val onCodigoActual = rememberUpdatedState(onCodigo)
    val lector = remember { BarcodeScanning.getClient() }
    val ejecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            lector.close()
            ejecutor.shutdown()
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val vista = PreviewView(ctx)
            val futuro = ProcessCameraProvider.getInstance(ctx)
            futuro.addListener({
                val proveedor = futuro.get()
                val vistaPrevia = Preview.Builder().build().also {
                    it.setSurfaceProvider(vista.surfaceProvider)
                }
                val analisis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analisis.setAnalyzer(ejecutor) { imagen ->
                    analizar(imagen, lector, activoActual, onCodigoActual)
                }
                proveedor.unbindAll()
                proveedor.bindToLifecycle(dueno, CameraSelector.DEFAULT_BACK_CAMERA, vistaPrevia, analisis)
            }, ContextCompat.getMainExecutor(contexto))
            vista
        },
    )
}

@OptIn(ExperimentalGetImage::class)
private fun analizar(
    imagen: ImageProxy,
    lector: BarcodeScanner,
    activo: State<Boolean>,
    onCodigo: State<(String) -> Unit>,
) {
    val medio = imagen.image
    if (medio == null || !activo.value) {
        imagen.close()
        return
    }
    val entrada = InputImage.fromMediaImage(medio, imagen.imageInfo.rotationDegrees)
    lector.process(entrada)
        .addOnSuccessListener { codigos ->
            val valor = codigos.firstNotNullOfOrNull { it.rawValue }
            if (valor != null && activo.value) onCodigo.value(valor)
        }
        .addOnCompleteListener { imagen.close() }
}
