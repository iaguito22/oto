package io.github.iaguito22.oto.desktop.ui


import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.Prefs
import io.github.iaguito22.oto.account.Account
import io.github.iaguito22.oto.desktop.BrowserLogin
import io.github.iaguito22.oto.desktop.LoginState
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.account.CloudState
import io.github.iaguito22.oto.account.Session
import kotlinx.coroutines.launch

@Composable
internal fun AccountPane(
    prefs: Prefs,
    account: Account,
    cloud: Cloud,
    login: BrowserLogin,
    session: Session?,
    cloudState: CloudState,
    palette: ArtworkPalette,
    onAccountFromMobile: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()

    var loginMode by remember { mutableIntStateOf(0) } // 0 = Navegador / Consola, 1 = Pegar cookie / cURL
    var cookieInput by remember { mutableStateOf("") }
    var cookieFeedback by remember { mutableStateOf<String?>(null) }
    var connectingCookie by remember { mutableStateOf(false) }
    var snippetCopied by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalFloatingDockInset.current), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item {
            PaneCard(palette.primary.copy(alpha = 0.2f), radius = 18.dp, spacing = 12.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(MobileIcons.accountCircle, null, tint = palette.primary)
                    Text("Cuenta de YouTube Music", style = OtoType.rowTitle, color = Color.White)
                }

                if (session != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.04f))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(palette.primary.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(MobileIcons.person, null, tint = palette.primary, modifier = Modifier.size(24.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(session.name.ifBlank { "Conectado" }, style = OtoType.rowTitle, color = Color.White)
                            session.email?.let {
                                PaneText(it)
                            }
                            Text(
                                when (cloudState) {
                                    CloudState.Off -> "Elige qué listas importar y exportar"
                                    is CloudState.Working -> "Sincronizando: ${cloudState.what}…"
                                    is CloudState.Done -> "Guardadas en tu cuenta (${if (cloudState.lists == 1) "1 lista" else "${cloudState.lists} listas"} privadas)"
                                    is CloudState.Failed -> "No se pudo sincronizar: ${cloudState.why}"
                                },
                                style = OtoType.rowSub,
                                color = palette.primary.copy(alpha = 0.85f),
                            )
                        }
                        MenuTabPill("Cerrar sesión", false, palette.secondary) {
                            scope.launch { account.signOut(); cloud.forget() }
                        }
                    }
                } else {
                    PaneText("Explorar y la radio salen de tus gustos, lo que oigas cuenta en tu historial de YouTube y lo que te guste en Oto también le gustará a YouTube Music.")

                    onAccountFromMobile?.let { connect ->
                        MenuTabPill("Conectar con Oto móvil", true, palette.primary, connect)
                        PaneText("Vincula el móvil por QR y confirma el envío de la sesión desde allí.")
                    }

                    // Preferir el navegador habitual: Google puede rechazar el perfil temporal con CDP.
                    if (loginMode == 0) {
                        val loginState by login.state.collectAsState()
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MenuTabPill("Entrar con tu navegador", true, palette.primary) {
                                snippetCopied = false
                                login.start(defaultBrowser = true)
                            }
                            MenuTabPill("Pegar cookie", false, palette.primary) { loginMode = 1 }
                        }
                        MenuTabPill("Usar navegador temporal", false, palette.primary) {
                            snippetCopied = false
                            login.start()
                        }

                        when (val ls = loginState) {
                            is LoginState.Waiting -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(palette.primary.copy(alpha = 0.08f))
                                        .border(1.dp, palette.primary.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        if (ls.automated) {
                                            "Se ha abierto un navegador temporal. Entra en YouTube Music; Oto leerá la sesión y cerrará esa ventana. Si Google lo rechaza como no seguro, usa «Entrar con tu navegador»."
                                        } else {
                                            "Se ha abierto YouTube Music en tu navegador habitual. Inicia sesión allí si hace falta. Para conectar esa sesión con Oto, usa la extensión o copia el comando de abajo y ejecútalo en la consola (F12) de esa pestaña. En Firefox o Zen, la primera vez hay que escribir «allow pasting» y pulsar Intro antes de pegar."
                                        },
                                        style = OtoType.rowSub,
                                        color = Color.White,
                                    )
                                    if (!ls.automated) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            MenuTabPill(
                                                if (snippetCopied) "✓ Comando copiado" else "Copiar comando (F12)",
                                                snippetCopied,
                                                palette.primary,
                                            ) {
                                                val snippet = login.getConsoleSnippet()
                                                if (snippet != null) {
                                                    copyText(snippet)
                                                    snippetCopied = true
                                                }
                                            }
                                            MenuTabPill("Instalar extensión", false, palette.secondary) { login.extractExtension() }
                                        }
                                    }
                                    MenuTabPill("Cancelar", false, palette.secondary) {
                                        login.cancel()
                                    }
                                }
                            }
                            is LoginState.Failed -> {
                                Text(ls.why, style = OtoType.rowSub, color = palette.secondary)
                            }
                            LoginState.Done, LoginState.Idle -> Unit
                        }
                    } else {
                        // Método 1: Pegar cookie o cURL
                        fun submitCookie() {
                            if (cookieInput.isNotBlank() && !connectingCookie) {
                                connectingCookie = true
                                cookieFeedback = null
                                scope.launch {
                                    login.signInWithCookie(cookieInput)
                                        .onSuccess {
                                            cookieInput = ""
                                            connectingCookie = false
                                        }
                                        .onFailure {
                                            cookieFeedback = LoadProblem.noted("No se pudo conectar la cuenta con cookies", it).text
                                            connectingCookie = false
                                        }
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MenuTabPill("Volver al navegador", false, palette.primary) { loginMode = 0 }
                            PaneText("En music.youtube.com con tu sesión: F12 → Red (Network) → clic en cualquier petición → Copiar como cURL (o copiar valor de Cookie) y pégalo abajo:")
                            PaneField(cookieInput, { cookieInput = it; cookieFeedback = null }, "Pega aquí las cookies (con SAPISID) o el comando cURL…", palette.primary,
                                if (cookieFeedback != null) palette.secondary.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.12f), onSubmit = ::submitCookie) {
                                MenuTabPill(if (connectingCookie) "Conectando…" else "Conectar", true, palette.primary, ::submitCookie)
                            }
                            cookieFeedback?.let {
                                Text(it, style = OtoType.rowSub, color = palette.secondary)
                            }
                        }
                    }
                }
            }
        }

        if(session!=null) item {
            val localLists by prefs.playlists.collectAsState(initial=emptyList())
            CloudChoices(cloud,localLists)
        }
    }
}
