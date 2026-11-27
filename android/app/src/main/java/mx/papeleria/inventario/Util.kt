package mx.papeleria.inventario

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max

/** Ejecuta una llamada de red y devuelve Result en vez de lanzar excepciones. */
suspend fun <T> safe(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

/** Convierte un error técnico en un mensaje comprensible para el usuario. */
fun mensaje(e: Throwable): String = when (e) {
    is HttpException -> {
        val cuerpo = runCatching { e.response()?.errorBody()?.string() }.getOrNull().orEmpty()
        Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"").find(cuerpo)?.groupValues?.get(1)
            ?: "Error del servidor (${e.code()})"
    }
    is IOException -> "No se pudo conectar con el servidor. Revisa tu conexión a internet."
    else -> e.message ?: "Ocurrió un error inesperado"
}

/** Etiqueta imprimible: QR con el SKU interno, el SKU y el nombre del producto. */
fun etiquetaBitmap(nombre: String, sku: String): Bitmap {
    val lado = 400
    val matriz = QRCodeWriter().encode(sku, BarcodeFormat.QR_CODE, lado, lado)
    val pixeles = IntArray(lado * lado) { i ->
        if (matriz[i % lado, i / lado]) Color.BLACK else Color.WHITE
    }
    val bmp = Bitmap.createBitmap(lado + 80, lado + 150, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawColor(Color.WHITE)
    canvas.drawBitmap(pixeles, 0, lado, 40f, 20f, lado, lado, false, null)
    val pincel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textAlign = Paint.Align.CENTER
        textSize = 36f
    }
    canvas.drawText(sku, bmp.width / 2f, lado + 70f, pincel)
    pincel.textSize = 26f
    canvas.drawText(nombre.take(30), bmp.width / 2f, lado + 115f, pincel)
    return bmp
}

/**
 * Reduce la foto tomada con la cámara (máx. 1024 px por lado), corrige su rotación
 * y la comprime en JPEG para que pese poco al subirla a la nube.
 */
fun comprimirFoto(archivo: File, ladoMax: Int = 1024): ByteArray {
    val limites = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(archivo.path, limites)
    var muestreo = 1
    while (max(limites.outWidth, limites.outHeight) / (muestreo * 2) >= ladoMax) muestreo *= 2

    val original = BitmapFactory.decodeFile(
        archivo.path,
        BitmapFactory.Options().apply { inSampleSize = muestreo },
    ) ?: throw IOException("No se pudo leer la foto")

    val rotacion = when (
        ExifInterface(archivo.path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    ) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    val escala = ladoMax.toFloat() / max(original.width, original.height)
    val matriz = Matrix().apply {
        if (escala < 1f) postScale(escala, escala)
        if (rotacion != 0f) postRotate(rotacion)
    }
    val final = Bitmap.createBitmap(original, 0, 0, original.width, original.height, matriz, true)
    return ByteArrayOutputStream().use { salida ->
        final.compress(Bitmap.CompressFormat.JPEG, 80, salida)
        salida.toByteArray()
    }
}
