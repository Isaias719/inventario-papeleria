package mx.papeleria.inventario

import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

data class Producto(
    val id: Int,
    val sku: String,
    @SerializedName("codigo_barras") val codigoBarras: String?,
    val nombre: String,
    val alias: String,
    val categoria: String,
    val precio: Double,
    val stock: Int,
    @SerializedName("stock_minimo") val stockMinimo: Int,
    val unidad: String,
    @SerializedName("bajo_stock") val bajoStock: Boolean,
    @SerializedName("foto_url") val fotoUrl: String?,
)

data class ProductoIn(
    @SerializedName("codigo_barras") val codigoBarras: String?,
    val nombre: String,
    val alias: String,
    val categoria: String,
    val precio: Double,
    val stock: Int,
    @SerializedName("stock_minimo") val stockMinimo: Int,
    val unidad: String,
)

/** tipo: "entrada" suma, "salida" resta, "ajuste" fija el stock total. */
data class MovimientoIn(val tipo: String, val cantidad: Int, val nota: String)

data class Movimiento(
    val id: Int,
    val tipo: String,
    val cantidad: Int,
    val nota: String,
    val fecha: String,
)

// ---- Ventas / Carrito de compras ----
data class ItemVentaIn(
    @SerializedName("producto_id") val productoId: Int,
    val cantidad: Int,
)

data class VentaIn(val items: List<ItemVentaIn>)

data class ItemVentaOut(
    val id: Int,
    @SerializedName("producto_id") val productoId: Int?,
    @SerializedName("nombre_producto") val nombreProducto: String,
    val cantidad: Int,
    @SerializedName("precio_unitario") val precioUnitario: Double,
    val subtotal: Double,
)

data class VentaOut(
    val id: Int,
    val fecha: String,
    val total: Double,
    @SerializedName("usuario_id") val usuarioId: Int?,
    @SerializedName("usuario_nombre") val usuarioNombre: String?,
    val detalles: List<ItemVentaOut> = emptyList(),
)

data class Usuario(
    val id: Int,
    val email: String,
    val nombre: String,
    val rol: String, // "admin" | "empleado"
    val activo: Boolean,
)

data class LoginIn(val email: String, val password: String)

data class UsuarioIn(val nombre: String, val email: String, val password: String, val rol: String)

data class TokenOut(
    @SerializedName("access_token") val accessToken: String,
    val usuario: Usuario,
)

data class Estado(@SerializedName("hay_usuarios") val hayUsuarios: Boolean)

data class ActivoIn(val activo: Boolean)

interface InventarioApi {
    @GET("productos")
    suspend fun listar(
        @Query("q") q: String? = null,
        @Query("categoria") categoria: String? = null,
        @Query("bajo_stock") bajoStock: Boolean? = null,
    ): List<Producto>

    /** Acepta el código de barras del fabricante o el SKU interno (QR de la etiqueta). */
    @GET("productos/codigo/{codigo}")
    suspend fun porCodigo(@Path("codigo") codigo: String): Response<Producto>

    @GET("productos/{id}")
    suspend fun obtener(@Path("id") id: Int): Producto

    @POST("productos")
    suspend fun crear(@Body producto: ProductoIn): Producto

    @PUT("productos/{id}")
    suspend fun actualizar(@Path("id") id: Int, @Body producto: ProductoIn): Producto

    @DELETE("productos/{id}")
    suspend fun eliminar(@Path("id") id: Int): Response<Unit>

    @POST("productos/{id}/movimientos")
    suspend fun mover(@Path("id") id: Int, @Body movimiento: MovimientoIn): Producto

    @GET("productos/{id}/movimientos")
    suspend fun movimientos(@Path("id") id: Int): List<Movimiento>

    @Multipart
    @PUT("productos/{id}/foto")
    suspend fun subirFoto(@Path("id") id: Int, @Part foto: MultipartBody.Part): Producto

    @GET("categorias")
    suspend fun categorias(): List<String>

    // ---- Sesión y usuarios ----
    @GET("auth/estado")
    suspend fun estado(): Estado

    @POST("auth/registro-inicial")
    suspend fun registroInicial(@Body usuario: UsuarioIn): TokenOut

    @POST("auth/login")
    suspend fun login(@Body datos: LoginIn): TokenOut

    @GET("usuarios")
    suspend fun usuarios(): List<Usuario>

    @POST("usuarios")
    suspend fun crearUsuario(@Body usuario: UsuarioIn): Usuario

    @PUT("usuarios/{id}/activo")
    suspend fun activarUsuario(@Path("id") id: Int, @Body datos: ActivoIn): Usuario

    // ---- Ventas ----
    @POST("ventas")
    suspend fun registrarVenta(@Body venta: VentaIn): VentaOut

    @GET("ventas")
    suspend fun listarVentas(): List<VentaOut>

    @GET("ventas/{id}")
    suspend fun obtenerVenta(@Path("id") id: Int): VentaOut
}

object Net {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                // Cada petición lleva el JWT de la sesión: Authorization: Bearer <token>
                val token = Sesion.token
                val solicitud = chain.request().newBuilder().apply {
                    if (token != null) header("Authorization", "Bearer $token")
                }.build()
                val respuesta = chain.proceed(solicitud)
                // Si el servidor rechaza el token (expiró o el usuario fue desactivado), se cierra la sesión.
                if (respuesta.code == 401 && token != null) {
                    Sesion.cerrar("Tu sesión expiró. Inicia sesión de nuevo.")
                }
                respuesta
            }
            // Los servidores gratuitos tardan en "despertar" la primera vez.
            .connectTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    val api: InventarioApi by lazy {
        Retrofit.Builder()
            .baseUrl(BuildConfig.API_BASE_URL)
            .client(client)
            // serializeNulls: permite borrar el código de barras de un producto al editarlo
            .addConverterFactory(GsonConverterFactory.create(GsonBuilder().serializeNulls().create()))
            .build()
            .create(InventarioApi::class.java)
    }

    /** El backend devuelve rutas relativas como "/productos/3/foto?v=123". */
    fun urlFoto(ruta: String): String = BuildConfig.API_BASE_URL.trimEnd('/') + ruta
}
