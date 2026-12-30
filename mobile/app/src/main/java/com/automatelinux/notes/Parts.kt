package com.automatelinux.notes

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** testTag here is the website's data-id, one name for one control (parityCheck pairs them). */
@Composable
fun Tap(id: String, icon: ImageVector, label: String, enabled: Boolean = true, tint: Color = LocalTones.current.ink, onClick: () -> Unit) =
    IconButton(onClick, Modifier.testTag(id), enabled) { Icon(icon, label, tint = if (enabled) tint else tint.copy(alpha = .35f)) }

/** A menu is a window of its own, so it has to be told again to expose its testTags. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Popup(open: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    DropdownMenu(open, onClose, Modifier.widthIn(min = 200.dp).semantics { testTagsAsResourceId = true }, shape = RoundedCornerShape(24.dp), content = content)

@Composable
fun Choice(id: String, label: String, icon: ImageVector? = null, on: Boolean = false, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(label, fontSize = 16.sp) }, onClick = onClick, modifier = Modifier.testTag(id),
    leadingIcon = icon?.let { { Icon(it, null) } },
    trailingIcon = if (on) { { Icon(Icons.Filled.Check, "on", tint = LocalTones.current.link) } } else null,
)

@Composable
fun Ask(title: String, value: String = "", ok: String, onClose: () -> Unit, onOk: (String) -> Unit) {
    var v by remember { mutableStateOf(TextFieldValue(value, TextRange(0, value.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onClose, title = { Text(title, fontSize = 20.sp) },
        text = { OutlinedTextField(v, { if (it.text.length <= 200) v = it }, Modifier.focusRequester(focus).testTag("dialog-text"), singleLine = true, textStyle = TextStyle(fontSize = 17.sp, textDirection = TextDirection.Content)) },
        confirmButton = { TextButton({ onOk(v.text.trim()); onClose() }, Modifier.testTag("dialog-ok"), enabled = v.text.isNotBlank()) { Text(ok) } },
        dismissButton = { TextButton(onClose, Modifier.testTag("dialog-cancel")) { Text("Cancel") } },
    )
}
