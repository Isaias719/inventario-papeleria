package mx.papeleria.inventario

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.google.gson.Gson

/**
 * Sesión del usuario: guarda el JWT y los datos del usuario.
 * Se almacena cifrado (Android Keystore) para que siga activa al cerrar la app.
 * Las propiedades son estado de Compose: al borrar el token, la app vuelve sola al login.
 */
object Sesion {
    private var prefs: SharedPreferences? = null
    private val gson = Gson()

    var token by mutableStateOf<String?>(null)
        private set
    var usuario by mutableStateOf<Usuario?>(null)
        private set

    /** Mensaje que se muestra en el login (por ejemplo, "Tu sesión expiró"). */
    var aviso by mutableStateOf<String?>(null)

    val esAdmin: Boolean get() = usuario?.rol == "admin"

    fun iniciar(contexto: Context) {
        prefs = runCatching {
            EncryptedSharedPreferences.create(
                "sesion",
                MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
                contexto.applicationContext,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrNull() // si el dispositivo no puede cifrar, la sesión solo vive mientras la app esté abierta

        val guardado = prefs?.getString("token", null)
        val datos = prefs?.getString("usuario", null)
            ?.let { runCatching { gson.fromJson(it, Usuario::class.java) }.getOrNull() }
        if (guardado != null && datos != null) {
            token = guardado
            usuario = datos
        }
    }

    fun guardar(respuesta: TokenOut) {
        aviso = null
        usuario = respuesta.usuario
        token = respuesta.accessToken
        prefs?.edit()
            ?.putString("token", respuesta.accessToken)
            ?.putString("usuario", gson.toJson(respuesta.usuario))
            ?.apply()
    }

    fun cerrar(motivo: String? = null) {
        token = null
        usuario = null
        aviso = motivo
        prefs?.edit()?.clear()?.apply()
    }
}
