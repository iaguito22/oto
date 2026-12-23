package io.github.iaguito22.oto.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metrolist.innertube.models.PlaylistItem
import io.github.iaguito22.oto.LoadProblem
import io.github.iaguito22.oto.account.Cloud
import io.github.iaguito22.oto.account.CloudSelection
import io.github.iaguito22.oto.account.YOUTUBE_ARTISTS_ID
import kotlinx.coroutines.launch

/** Una lista que se puede traer de la cuenta o guardar en ella. */
internal data class AccountListChoice(val id: String, val name: String, val detail: String, val artwork: String? = null)

private val ImportArtists=AccountListChoice(YOUTUBE_ARTISTS_ID,"Artistas que sigues","Seguirlos también en Oto. Tus suscripciones no cambian")

/**
 * Las piezas de «Elige tus listas», para que cada pantalla las coloque: [head] y [note] se desplazan con las filas;
 * [action], con el aviso de lo que ha pasado y el botón, puede quedarse fijo; si se le pide compacto, el aviso y «Volver a
 * cargar» van en la misma línea para no comerse la lista.
 */
internal class CloudChoicesParts(
    val head: @Composable () -> Unit,
    val shown: List<AccountListChoice>,
    val selected: Set<String>,
    val enabled: Boolean,
    val onToggle: (String) -> Unit,
    val action: @Composable (compact: Boolean) -> Unit,
    val note: @Composable () -> Unit,
)

/**
 * Qué listas se traen de YouTube Music y cuáles se guardan allí: pestañas, búsqueda y guardar, iguales en el PC y en el
 * móvil. Cada uno las coloca a su manera con [layout].
 */
@Composable
internal fun CloudChoicesBody(
    cloud: Cloud,
    importLiked: AccountListChoice,
    exports: List<AccountListChoice>,
    footer: String,
    available: suspend () -> List<PlaylistItem> = cloud::available,
    layout: @Composable (CloudChoicesParts) -> Unit,
) {
    val saved by cloud.selection.collectAsState(initial=null)
    val scope=rememberCoroutineScope()
    var importing by remember { mutableStateOf(true) }
    var imports by remember { mutableStateOf(emptySet<String>()) }
    var exported by remember { mutableStateOf(emptySet<String>()) }
    var catalog by remember { mutableStateOf(emptyList<AccountListChoice>()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(saved) { if(!busy) { val choice=CloudSelection.decode(saved);imports=choice?.imports.orEmpty();exported=choice?.exports.orEmpty() } }
    LaunchedEffect(revision) {
        loading=true;failure=null
        try { catalog=available().map { AccountListChoice(it.id.removePrefix("VL"),it.title,it.songCountText.orEmpty(),it.thumbnail) } }
        catch(e:Exception) { if(e is kotlinx.coroutines.CancellationException) throw e; failure="No se pudieron cargar las listas. Comprueba la conexión y reintenta." }
        finally { loading=false }
    }
    val entries=if(importing) listOf(importLiked,ImportArtists)+catalog else exports
    val filtered=entries.filter { it.name.contains(query,ignoreCase=true) }
    val selected=if(importing) imports else exported
    val accent=MaterialTheme.colorScheme.primary
    layout(CloudChoicesParts(
        shown=filtered,selected=selected,enabled=!busy,
        head={
            Text("Elige tus listas",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
            Text("Trae listas a Oto o mantén las que elijas actualizadas en YouTube Music.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurface.copy(alpha=.55f))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(accent.copy(alpha=.05f)).padding(4.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                listOf(true,false).forEach { tab ->
                    val active=tab==importing
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if(active)accent.copy(alpha=.15f)else Color.Transparent).clickable { importing=tab;query="" }.padding(vertical=12.dp),contentAlignment=Alignment.Center) {
                        Text(if(tab) "Importar · ${imports.size}" else "Exportar · ${exported.size}",style=MaterialTheme.typography.labelLarge,color=if(active)accent else MaterialTheme.colorScheme.onSurface.copy(alpha=.55f))
                    }
                }
            }
            BasicTextField(query,{query=it},singleLine=true,textStyle=MaterialTheme.typography.bodyMedium.copy(color=MaterialTheme.colorScheme.onSurface),cursorBrush=SolidColor(accent),modifier=Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha=.035f)).padding(horizontal=14.dp,vertical=12.dp).semantics { contentDescription="Buscar listas de la cuenta" },decorationBox={inner->Box { if(query.isEmpty())Text("Buscar listas",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurface.copy(alpha=.35f));inner() }})
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(if(importing) "YouTube Music → Oto" else "Oto → YouTube Music",Modifier.weight(1f),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurface.copy(alpha=.45f))
                TextButton(enabled=!busy,onClick={if(importing)imports=emptySet()else exported=emptySet()}) { Text("Ninguna") }
                TextButton(enabled=!busy && (!importing || !loading),onClick={if(importing)imports=imports+filtered.map{it.id}else exported=exported+filtered.map{it.id}}) { Text("Todas") }
            }
            if(importing && loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        },
        onToggle={ id ->
            fun flip(ids: Set<String>)=if(id in ids)ids-id else ids+id
            if(importing) imports=flip(imports) else exported=flip(exported)
        },
        action={ compact ->
            failure?.let {
                val retry=@Composable { TextButton(onClick={revision++},enabled=!busy){Text("Volver a cargar")} }
                if(compact) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text(it,Modifier.weight(1f),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall);retry()
                } else { Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall);retry() }
            }
            result?.let { Text(it,color=accent,style=MaterialTheme.typography.bodySmall) }
            val needsCatalog = imports.any { it != "LM" && it != YOUTUBE_ARTISTS_ID } || exported.isNotEmpty()
            Button(enabled=!busy && (!loading || !needsCatalog) && (failure==null || !needsCatalog),shape=RoundedCornerShape(18.dp),modifier=Modifier.fillMaxWidth(),onClick={
                busy=true;failure=null;result=null
                scope.launch {
                    try { cloud.choose(CloudSelection(imports,exported));result=if(imports.isEmpty()&&exported.isEmpty())"Cuenta conectada sin sincronizar listas"else"Selección guardada" }
                    catch(e:Exception) { if(e is kotlinx.coroutines.CancellationException)throw e;failure=LoadProblem.noted("No se pudo guardar la selección de la cuenta",e).text }
                    finally { busy=false }
                }
            }) { Text(if(busy) "Preparando tus listas…" else if(imports.isEmpty()&&exported.isEmpty()) "Continuar sin sincronizar listas" else "Aplicar selección") }
        },
        note={ Text(footer,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurface.copy(alpha=.4f)) },
    ))
}

/** Las listas para marcar. [art]: su carátula, si se enseña. */
@Composable
internal fun AccountListRows(
    shown: List<AccountListChoice>,
    selected: Set<String>,
    enabled: Boolean,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    art: (@Composable (AccountListChoice) -> Unit)? = null,
) {
    LazyColumn(modifier.fillMaxWidth(),state=state,verticalArrangement=Arrangement.spacedBy(3.dp)) {
        if(shown.isEmpty()) item { Text("No hay listas con ese nombre",Modifier.padding(14.dp),style=MaterialTheme.typography.bodySmall) }
        items(shown,key={it.id}) { AccountListRow(it,it.id in selected,enabled,onToggle,art) }
    }
}

@Composable
internal fun AccountListRow(item: AccountListChoice, checked: Boolean, enabled: Boolean, onToggle: (String) -> Unit, art: (@Composable (AccountListChoice) -> Unit)? = null) {
    val accent=MaterialTheme.colorScheme.primary
    val interaction=remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if(checked)accent.copy(alpha=.06f)else if(hover)Color.White.copy(alpha=.04f)else Color.Transparent).hoverable(interaction).clickable(interactionSource=interaction,indication=null,enabled=enabled) { onToggle(item.id) }.semantics { role=Role.Checkbox; stateDescription=if(checked)"Seleccionada"else"Sin seleccionar" }.padding(horizontal=12.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        art?.invoke(item)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(item.name,style=MaterialTheme.typography.bodyMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(item.detail.isNotBlank())Text(item.detail,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurface.copy(alpha=.4f),maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Box(Modifier.size(22.dp).border(1.5.dp,if(checked)accent else MaterialTheme.colorScheme.onSurface.copy(alpha=.3f),CircleShape),contentAlignment=Alignment.Center) { if(checked)Box(Modifier.size(12.dp).background(accent,CircleShape)) }
    }
}
