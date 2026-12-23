package io.github.iaguito22.oto.desktop

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import org.jetbrains.skiko.ExperimentalSkikoApi
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.swing.SkiaSwingLayer
import java.awt.AWTEvent
import java.awt.Component
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.JDialog
import javax.swing.SwingUtilities

internal sealed interface DesktopTypingAction {
    data object PlayPause : DesktopTypingAction
    data object Consume : DesktopTypingAction
    /** Espacio para el control enfocado con el teclado; si no lo usa, pone o pausa la música. */
    data object PressFocused : DesktopTypingAction
    data class Search(val character: Char) : DesktopTypingAction
}

internal fun decideDesktopTypingShortcut(
    id: Int,
    keyCode: Int = KeyEvent.VK_UNDEFINED,
    character: Char = KeyEvent.CHAR_UNDEFINED,
    hasShortcutModifier: Boolean = false,
    acceptsTyping: Boolean = false,
    spaceHeld: Boolean = false,
    searchPending: Boolean = false,
    pressesFocused: Boolean = false,
): DesktopTypingAction? = when {
    spaceHeld && id == KeyEvent.KEY_RELEASED && keyCode == KeyEvent.VK_SPACE -> DesktopTypingAction.Consume
    acceptsTyping -> null
    // El buscador ya está pedido pero aún no tiene el foco: el espacio es de lo que se está escribiendo.
    searchPending && !hasShortcutModifier && id == KeyEvent.KEY_PRESSED && keyCode == KeyEvent.VK_SPACE -> DesktopTypingAction.Consume
    searchPending && !hasShortcutModifier && id == KeyEvent.KEY_TYPED && character == ' ' -> DesktopTypingAction.Search(' ')
    id == KeyEvent.KEY_PRESSED && keyCode == KeyEvent.VK_SPACE -> when {
        spaceHeld -> DesktopTypingAction.Consume
        pressesFocused -> DesktopTypingAction.PressFocused
        else -> DesktopTypingAction.PlayPause
    }
    id == KeyEvent.KEY_RELEASED && keyCode == KeyEvent.VK_SPACE -> DesktopTypingAction.Consume
    id == KeyEvent.KEY_TYPED && character == ' ' -> DesktopTypingAction.Consume
    id == KeyEvent.KEY_TYPED && !hasShortcutModifier && character.isLetterOrDigit() ->
        DesktopTypingAction.Search(character)
    else -> null
}

internal val LocalDesktopShortcutCapture = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

/**
 * [searchPending]: se ha pedido el buscador y todavía no tiene el foco. [spacePressesFocused]: Espacio pulsa el control
 * al que se ha llegado con el teclado (solo donde ese foco se ve); con el ratón, sigue siendo de la música.
 */
internal class DesktopTypingShortcuts(
    val playPause: () -> Unit,
    val typeToSearch: (Char) -> Unit,
    val searchPending: () -> Boolean = { false },
    val spacePressesFocused: Boolean = false,
)

private val FocusKeys = setOf(KeyEvent.VK_TAB, KeyEvent.VK_UP, KeyEvent.VK_DOWN, KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT)

/** Las teclas que mueven el foco. Con Ctrl o Alt son atajos (canción, volumen, volver) y no cuentan. */
internal fun movesFocus(id: Int, keyCode: Int, hasShortcutModifier: Boolean) =
    id == KeyEvent.KEY_PRESSED && keyCode in FocusKeys && !hasShortcutModifier

@OptIn(ExperimentalSkikoApi::class)
@Composable
internal fun rememberDesktopTypingShortcuts(window: Window, shortcuts: DesktopTypingShortcuts?): (Boolean) -> Unit {
    val current by rememberUpdatedState(shortcuts)
    val capture = remember(window) { mutableStateOf(false) }

    DisposableEffect(window) {
        val keyboard = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        var spaceHeld = false
        var focusFromKeys = false
        var spaceOnFocused = false
        // AWT entrega la pulsación, el carácter resultante y la suelta por separado.
        // Interceptar antes de Compose también cubre las capas de menús de la ventana.
        val dispatcher = KeyEventDispatcher { event ->
            val actions = current ?: return@KeyEventDispatcher false
            val source = event.component ?: return@KeyEventDispatcher false
            var target = (source as? Window) ?: SwingUtilities.getWindowAncestor(source)
            val components = generateSequence(source, Component::getParent).takeWhile { it !is Window }
            // Los diálogos nativos de selección de archivos conservan su teclado.
            if (target is JDialog && target !is ComposeDialog && components.none { it is SkiaLayer || it is SkiaSwingLayer }) {
                return@KeyEventDispatcher false
            }
            while (target is JDialog) target = target.owner
            if (target != window) {
                spaceHeld = false
                spaceOnFocused = false
                return@KeyEventDispatcher false
            }
            val acceptsTyping = capture.value || components.any { it.inputMethodRequests != null }
            val modified = event.isControlDown || event.isAltDown || event.isAltGraphDown || event.isMetaDown
            if (movesFocus(event.id, event.keyCode, modified)) focusFromKeys = true
            // La suelta va al mismo control que recibió la pulsación: es la que hace el clic.
            if (spaceOnFocused && event.keyCode == KeyEvent.VK_SPACE) {
                if (event.id == KeyEvent.KEY_RELEASED) { spaceOnFocused = false; return@KeyEventDispatcher false }
                return@KeyEventDispatcher true
            }
            val action = decideDesktopTypingShortcut(
                event.id, event.keyCode, event.keyChar, modified, acceptsTyping, spaceHeld,
                actions.searchPending(), actions.spacePressesFocused && focusFromKeys,
            )
            if (event.id == KeyEvent.KEY_RELEASED && event.keyCode == KeyEvent.VK_SPACE) spaceHeld = false
            when (action) {
                DesktopTypingAction.PlayPause -> { spaceHeld = true; actions.playPause() }
                DesktopTypingAction.PressFocused -> {
                    keyboard.redispatchEvent(source, event)
                    if (event.isConsumed) spaceOnFocused = true else { spaceHeld = true; actions.playPause() }
                }
                is DesktopTypingAction.Search -> actions.typeToSearch(action.character)
                else -> Unit
            }
            action != null
        }
        val resetSpace = java.beans.PropertyChangeListener { spaceHeld = false; spaceOnFocused = false }
        val mouse = AWTEventListener { if (it.id == MouseEvent.MOUSE_PRESSED) focusFromKeys = false }
        Toolkit.getDefaultToolkit().addAWTEventListener(mouse, AWTEvent.MOUSE_EVENT_MASK)
        keyboard.addPropertyChangeListener("focusedWindow", resetSpace)
        keyboard.addKeyEventDispatcher(dispatcher)
        onDispose {
            Toolkit.getDefaultToolkit().removeAWTEventListener(mouse)
            keyboard.removeKeyEventDispatcher(dispatcher)
            keyboard.removePropertyChangeListener("focusedWindow", resetSpace)
        }
    }
    return remember(capture) { { recording -> capture.value = recording } }
}

/** Una consulta iniciada desde otro control se inserta con el cursor al final. */
@Composable
internal fun DesktopSearchField(
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier,
    textStyle: TextStyle,
    cursorBrush: Brush,
    decorationBox: @Composable (@Composable () -> Unit) -> Unit,
) {
    var editing by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    val value = if (editing.text == query) editing else TextFieldValue(query, TextRange(query.length))
    SideEffect { editing = value }
    BasicTextField(
        value, { editing = it; if (it.text != query) onQuery(it.text) }, modifier,
        textStyle = textStyle, cursorBrush = cursorBrush, singleLine = true, decorationBox = decorationBox,
    )
}
