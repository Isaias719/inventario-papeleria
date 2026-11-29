package mx.papeleria.inventario

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListaScreen(
    vm: InventarioViewModel,
    onEscanear: () -> Unit,
    onAbrir: (Int) -> Unit,
    onNuevo: () -> Unit,
    onUsuarios: () -> Unit,
    onVenta: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }

    // Recarga la lista cada vez que se vuelve a esta pantalla (por ejemplo, tras editar un producto).
    val dueno = LocalLifecycleOwner.current
    DisposableEffect(dueno) {
        val observador = LifecycleEventObserver { _, evento ->
            if (evento == Lifecycle.Event.ON_RESUME) vm.buscar()
        }
        dueno.lifecycle.addObserver(observador)
        onDispose { dueno.lifecycle.removeObserver(observador) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Inventario") },
                actions = {
                    TextButton(onClick = onVenta) {
                        val cant = vm.totalArticulosCarrito
                        if (cant > 0) Text("🛒 ($cant)") else Text("🛒 Venta")
                    }
                    TextButton(onClick = onEscanear) { Text("Escanear") }
                    Box {
                        TextButton(onClick = { menu = true }) { Text("Más") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (Sesion.esAdmin) {
                                DropdownMenuItem(
                                    text = { Text("Usuarios") },
                                    onClick = {
                                        menu = false
                                        onUsuarios()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Cerrar sesión (${Sesion.usuario?.nombre.orEmpty()})") },
                                onClick = {
                                    menu = false
                                    Sesion.cerrar()
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onNuevo) {
                Icon(Icons.Default.Add, contentDescription = "Nuevo producto")
            }
        },
    ) { margen ->
        Column(Modifier.padding(margen).fillMaxSize()) {
            OutlinedTextField(
                value = vm.query,
                onValueChange = {
                    vm.query = it
                    vm.buscar(retraso = 300)
                },
                label = { Text("Buscar por nombre, alias o código") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    FilterChip(
                        selected = vm.soloBajoStock,
                        onClick = {
                            vm.soloBajoStock = !vm.soloBajoStock
                            vm.buscar()
                        },
                        label = { Text("Bajo stock") },
                    )
                }
                items(vm.categorias) { categoria ->
                    FilterChip(
                        selected = vm.categoriaSel == categoria,
                        onClick = {
                            vm.categoriaSel = if (vm.categoriaSel == categoria) null else categoria
                            vm.buscar()
                        },
                        label = { Text(categoria) },
                    )
                }
            }

            if (vm.cargando) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
            vm.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
            }

            if (vm.productos.isEmpty() && !vm.cargando && vm.error == null) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text("Sin resultados. Prueba con otra palabra o registra el producto con el botón +.")
                }
            }

            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(vm.productos, key = { it.id }) { producto ->
                    ProductoCard(producto, onClick = { onAbrir(producto.id) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductoCard(p: Producto, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            FotoMiniatura(p.fotoUrl, p.nombre)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(p.nombre, fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text("${p.categoria} · ${p.sku}", style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "${p.stock} ${p.unidad}",
                    fontWeight = FontWeight.Bold,
                    color = if (p.bajoStock) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                )
                Text("$${"%.2f".format(p.precio)}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun FotoMiniatura(fotoUrl: String?, nombre: String) {
    val forma = RoundedCornerShape(8.dp)
    if (fotoUrl != null) {
        AsyncImage(
            model = Net.urlFoto(fotoUrl),
            contentDescription = nombre,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(56.dp).clip(forma),
        )
    } else {
        Box(
            Modifier
                .size(56.dp)
                .clip(forma)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                nombre.firstOrNull()?.uppercase() ?: "?",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
