package mx.papeleria.inventario

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Inicio de sesión. La primera vez que se usa el servidor (sin usuarios), en lugar del login
 * se muestra la creación de la cuenta de administrador.
 */
@Composable
fun LoginScreen() {
    val scope = rememberCoroutineScope()
    var hayUsuarios by remember { mutableStateOf<Boolean?>(null) }
    var nombre by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var cargando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var intento by remember { mutableStateOf(0) }

    LaunchedEffect(intento) {
        safe { Net.api.estado() }
            .onSuccess {
                hayUsuarios = it.hayUsuarios
                error = null
            }
            .onFailure { error = mensaje(it) }
    }

    val primeraVez = hayUsuarios == false

    Column(
        Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Text("Inventario Papelería", style = MaterialTheme.typography.headlineMedium)
        Text(
            if (primeraVez) "Primera vez: crea la cuenta del administrador."
            else "Inicia sesión para continuar.",
        )
        Sesion.aviso?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        if (primeraVez) {
            OutlinedTextField(
                value = nombre,
                onValueChange = { nombre = it },
                label = { Text("Nombre") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Correo electrónico") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(if (primeraVez) "Contraseña (mínimo 8 caracteres)" else "Contraseña") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(
            enabled = !cargando && hayUsuarios != null && email.isNotBlank() && password.isNotEmpty() &&
                (!primeraVez || nombre.isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                scope.launch {
                    cargando = true
                    error = null
                    safe {
                        if (primeraVez) {
                            Net.api.registroInicial(UsuarioIn(nombre.trim(), email.trim(), password, "admin"))
                        } else {
                            Net.api.login(LoginIn(email.trim(), password))
                        }
                    }
                        .onSuccess { Sesion.guardar(it) } // al guardar el token, la app cambia sola a la lista
                        .onFailure { error = mensaje(it) }
                    cargando = false
                }
            },
        ) {
            Text(
                when {
                    cargando -> "Entrando…"
                    primeraVez -> "Crear administrador"
                    else -> "Iniciar sesión"
                },
            )
        }

        if (hayUsuarios == null && error != null) {
            TextButton(onClick = { intento++ }) { Text("Reintentar conexión") }
        }
    }
}
