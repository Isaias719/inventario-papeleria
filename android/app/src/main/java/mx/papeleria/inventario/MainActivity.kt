package mx.papeleria.inventario

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import coil.Coil
import coil.ImageLoader

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Sesion.iniciar(this) // recupera la sesión guardada (JWT) si existe
        // Coil descarga las fotos usando el mismo cliente (que añade el JWT).
        Coil.setImageLoader(ImageLoader.Builder(this).okHttpClient(Net.client).build())
        setContent {
            MaterialTheme {
                // Sin token: login. Con token: la app. Si el servidor responde 401, Sesion borra el token
                // y la pantalla vuelve sola al login.
                if (Sesion.token == null) LoginScreen() else AppNav()
            }
        }
    }
}

@Composable
fun AppNav() {
    val nav = rememberNavController()
    // Un ViewModel distinto por usuario, para no mostrar datos de otra sesión.
    val vm: InventarioViewModel = viewModel(key = "inventario-${Sesion.usuario?.id}")

    NavHost(navController = nav, startDestination = "lista") {
        composable("lista") {
            ListaScreen(
                vm = vm,
                onEscanear = { nav.navigate("escaner") },
                onAbrir = { id -> nav.navigate("detalle/$id") },
                onNuevo = { nav.navigate("form") },
                onUsuarios = { nav.navigate("usuarios") },
                onVenta = { nav.navigate("venta") },
            )
        }
        composable("venta") {
            VentaScreen(
                vm = vm,
                onVolver = { nav.popBackStack() },
                onEscanearParaCarrito = { nav.navigate("escaner_carrito") },
            )
        }
        composable("escaner_carrito") {
            EscanerScreen(
                onVolver = { nav.popBackStack() },
                onEncontrado = { },
                onNuevo = { },
                onProducto = { prod ->
                    vm.agregarAlCarrito(prod, 1)
                    nav.popBackStack()
                },
            )
        }
        composable("usuarios") {
            UsuariosScreen(onVolver = { nav.popBackStack() })
        }
        composable("escaner") {
            EscanerScreen(
                onVolver = { nav.popBackStack() },
                onEncontrado = { id -> nav.navigate("detalle/$id") { popUpTo("lista") } },
                onNuevo = { codigo ->
                    nav.navigate("form?codigo=${Uri.encode(codigo)}") { popUpTo("lista") }
                },
            )
        }
        composable(
            route = "detalle/{id}",
            arguments = listOf(navArgument("id") { type = NavType.IntType }),
        ) { entrada ->
            DetalleScreen(
                id = entrada.arguments!!.getInt("id"),
                onVolver = { nav.popBackStack() },
                onEditar = { id -> nav.navigate("form?id=$id") },
                onAgregarAlCarrito = { prod -> vm.agregarAlCarrito(prod, 1) },
            )
        }
        composable(
            route = "form?id={id}&codigo={codigo}",
            arguments = listOf(
                navArgument("id") { type = NavType.IntType; defaultValue = -1 },
                navArgument("codigo") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { entrada ->
            FormScreen(
                id = entrada.arguments!!.getInt("id"),
                codigoInicial = entrada.arguments!!.getString("codigo"),
                categorias = vm.categorias,
                onVolver = { nav.popBackStack() },
                onGuardado = { id ->
                    nav.navigate("detalle/$id") { popUpTo("lista") }
                },
            )
        }
    }
}
