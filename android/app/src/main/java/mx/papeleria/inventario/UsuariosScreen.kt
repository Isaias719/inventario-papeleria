package mx.papeleria.inventario

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Solo para administradores: ver empleados, crear cuentas y activar/desactivar acceso. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsuariosScreen(onVolver: () -> Unit) {
    val scope = rememberCoroutineScope()
    var usuarios by remember { mutableStateOf<List<Usuario>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var creando by remember { mutableStateOf(false) }

    suspend fun recargar() {
        safe { Net.api.usuarios() }
            .onSuccess { usuarios = it; error = null }
            .onFailure { error = mensaje(it) }
    }
    LaunchedEffect(Unit) { recargar() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Usuarios") },
                navigationIcon = {
                    IconButton(onClick = onVolver) { Icon(Icons.Default.ArrowBack, "Volver") }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { creando = true }) {
                Icon(Icons.Default.Add, contentDescription = "Nuevo usuario")
            }
        },
    ) { margen ->
        Column(Modifier.padding(margen).fillMaxSize()) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
            LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(usuarios, key = { it.id }) { u ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(u.nombre, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${u.email} · ${if (u.rol == "admin") "Administrador" else "Empleado"}" +
                                        if (!u.activo) " · Desactivado" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (u.id != Sesion.usuario?.id) {
                                TextButton(onClick = {
                                    scope.launch {
                                        safe { Net.api.activarUsuario(u.id, ActivoIn(!u.activo)) }
                                            .onSuccess { recargar() }
                                            .onFailure { error = mensaje(it) }
                                    }
                                }) { Text(if (u.activo) "Desactivar" else "Activar") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (creando) {
        NuevoUsuarioDialog(
            onCancelar = { creando = false },
            onCrear = { datos ->
                scope.launch {
                    safe { Net.api.crearUsuario(datos) }
                        .onSuccess {
                            creando = false
                            recargar()
                        }
                        .onFailure { error = mensaje(it); creando = false }
                }
            },
        )
    }
}

@Composable
private fun NuevoUsuarioDialog(onCancelar: () -> Unit, onCrear: (UsuarioIn) -> Unit) {
    var nombre by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var admin by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text("Nuevo usuario") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = nombre,
                    onValueChange = { nombre = it },
                    label = { Text("Nombre") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("Correo electrónico") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Contraseña (mín. 8)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = admin, onCheckedChange = { admin = it })
                    Text("Es administrador (puede borrar productos y gestionar usuarios)")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = nombre.isNotBlank() && email.isNotBlank() && password.length >= 8,
                onClick = {
                    onCrear(UsuarioIn(nombre.trim(), email.trim(), password, if (admin) "admin" else "empleado"))
                },
            ) { Text("Crear") }
        },
        dismissButton = { TextButton(onClick = onCancelar) { Text("Cancelar") } },
    )
}
