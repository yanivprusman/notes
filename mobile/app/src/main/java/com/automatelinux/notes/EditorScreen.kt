package com.automatelinux.notes

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID

private val INKS = listOf("#252525", "#e53935", "#f57c00", "#f9a825", "#2e7d32", "#1565c0", "#6a1b9a", "#8d6e63")
private val HIGHLIGHTS = listOf("#fff59d", "#ffccbc", "#c8e6c9", "#bbdefb", "#e1bee7", "#cfd8dc")
private val SIZES = listOf("10", "12", "13", "15", "17", "20", "24", "28", "32")
private fun hex(s: String) = Color(android.graphics.Color.parseColor(s))

@Composable
fun EditorScreen(note: Note, folder: String?, onMove: (Note) -> Unit, onLeave: () -> Unit) {
    val c = LocalContext.current
    val t = LocalTones.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf(note.title) }
    var look by remember { mutableStateOf(Look()) }
    var reading by remember { mutableStateOf(note.deletedAt != null) }
    var tagging by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var edits by remember { mutableIntStateOf(0) }
    val field = remember {
        NoteField(c, t.ink.toArgb(), t.ink3.toArgb()).apply {
            load(note.doc)
            onLook = { look = it }
            onEdit = { edits++ }
        }
    }
    val onClose = { field.hideKeyboard(); onLeave() }
    // What the screen holds when nothing has been typed: what the note is saved against.
    val shown = remember { arrayOf<Any>(note.title, field.read()) }
    val live by rememberUpdatedState(note)

    /** The note as it stands on screen, stored if it differs. */
    fun save(change: (Note) -> Note = { it }): Note {
        val doc = field.read()
        val typed = title != shown[0] || doc != shown[1]
        val base = Store.state.value.notes[live.id] ?: live
        val next = change(if (typed) base.copy(title = title, doc = doc, modifiedAt = System.currentTimeMillis()) else base)
        shown[0] = title; shown[1] = doc
        if (next != base && !(next.blank && !next.pack && next.id !in Store.state.value.notes)) Store.put(next)
        return next
    }
    val close = {
        val n = save()
        // A packing list opened and left empty is not worth keeping.
        if (n.blank && n.pack && n.id in Store.state.value.notes) save { it.copy(purged = true) }
        onClose()
    }
    val packing = note.pack && note.deletedAt == null
    BackHandler(onBack = close)
    LaunchedEffect(edits, title) { delay(500); save() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { save() }
    LaunchedEffect(Unit) { if (reading) field.setReading(true) else if (note.blank && !note.pack) field.type() }

    // The desktop changed this note: show it, unless something typed here is still unsaved.
    LaunchedEffect(note.title, note.doc) {
        if (title != shown[0] || field.read() != shown[1] || (note.title == title && note.doc == shown[1])) return@LaunchedEffect
        val at = field.selectionStart
        title = note.title
        field.load(note.doc, at)
        shown[0] = title; shown[1] = field.read()
        if (reading) field.setReading(true)
    }

    val pictures = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris: List<Uri> ->
        scope.launch {
            for (u in uris) {
                val id = UUID.randomUUID().toString()
                val error = withContext(Dispatchers.IO) { runCatching { Images.add(id, shrink(c, u)) }.exceptionOrNull() }
                if (error == null) field.insertImage(id) else Toast.makeText(c, "Couldn't add the picture: ${error.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(Modifier.fillMaxSize().background(t.pages[note.color].takeIf { note.color.isNotEmpty() } ?: t.bg).statusBarsPadding().navigationBarsPadding().imePadding().testTag("note-editor")) {
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Tap("close-note", Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = close)
            Box(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                if (title.isEmpty()) Text("Title", color = t.ink3, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                BasicTextField(title, { title = it.replace("\n", "").take(500) }, Modifier.fillMaxWidth().testTag("note-title"), readOnly = reading, singleLine = true, cursorBrush = SolidColor(t.link),
                    textStyle = TextStyle(color = t.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, textDirection = if (title.isEmpty()) TextDirection.Ltr else TextDirection.Content),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), keyboardActions = KeyboardActions { field.type() })
            }
            if (note.deletedAt != null) {
                Tap("restore-note", Icons.Outlined.Restore, "Restore") { save { it.copy(deletedAt = null) }; onClose() }
                Tap("purge-note", Icons.Outlined.Delete, "Delete permanently") { save { it.copy(purged = true) }; onClose() }
            } else {
                Tap("packing-list", if (packing) Icons.Filled.Luggage else Icons.Outlined.Luggage, if (packing) "Show as text" else "Packing list", tint = if (packing) t.link else t.ink) { field.hideKeyboard(); save { it.copy(pack = !packing) } }
                if (!packing) Tap("reading-mode", Icons.AutoMirrored.Outlined.MenuBook, "Reading mode", tint = if (reading) t.link else t.ink) { reading = !reading; field.setReading(reading) }
                if (!packing) Tap("insert-image", Icons.Outlined.Image, "Insert image", !reading) { pictures.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                Box {
                    Tap("note-more", Icons.Filled.MoreVert, "More options") { more = true }
                    Popup(more, { more = false }) {
                        val shut = { more = false }
                        Text("Background color", Modifier.padding(16.dp, 8.dp), fontSize = 14.sp, color = t.ink2)
                        Swatches("note-color", t.pages.map { it.key to it.value }, note.color) { color -> shut(); save { it.copy(color = color) } }
                        HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                        Choice("favorite-note", if (note.favorite) "Remove from favorites" else "Add to favorites", if (note.favorite) Icons.Filled.Star else Icons.Outlined.StarBorder) { shut(); save { it.copy(favorite = !it.favorite) } }
                        Choice("add-tag", "Add tags", Icons.AutoMirrored.Outlined.Label) { shut(); tagging = true }
                        Choice("move-note", "Move", Icons.AutoMirrored.Outlined.DriveFileMove) { shut(); save().let { if (!it.blank) onMove(it) } }
                        Choice("duplicate-note", "Duplicate note", Icons.Outlined.ContentCopy) {
                            shut(); val n = save(); val now = System.currentTimeMillis()
                            Store.put(n.copy(id = UUID.randomUUID().toString(), rev = 0, title = "${n.name()} (copy)", createdAt = now, modifiedAt = now)); onClose()
                        }
                        Choice("share-note", "Share", Icons.Outlined.Share) { shut(); shareText(c, listOf(save())) }
                        Choice("delete-note", "Delete", Icons.Outlined.Delete) { shut(); save { it.copy(deletedAt = System.currentTimeMillis()) }; onClose() }
                    }
                }
            }
        }
        HorizontalDivider(color = t.line)
        if (folder != null || note.tags.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(20.dp, 8.dp, 20.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            folder?.let { Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp), t.ink2); Text(it, fontSize = 13.sp, color = t.ink2) }
            note.tags.forEach { tag ->
                Row(Modifier.clip(CircleShape).background(t.soft).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("#$tag", fontSize = 13.sp)
                    Icon(Icons.Filled.Close, "Remove tag $tag", Modifier.testTag("remove-tag").clip(CircleShape).clickable { save { it.copy(tags = it.tags - tag) } }.padding(7.dp).size(14.dp))
                }
            }
        }
        if (packing) PackingList(note, { field.rewrite(it); save() }, { field.undo(); save() })
        else AndroidView({ field.apply {
            (parent as? android.view.ViewGroup)?.removeView(this) // back from the packing list
            val p = (24 * resources.displayMetrics.density).toInt(); setPadding(p, p * 2 / 3, p, p * 3) } }, Modifier.weight(1f).fillMaxWidth().testTag("note-body"))
        if (!reading && !packing) {
            HorizontalDivider(color = t.line)
            Toolbar(field, look)
        }
    }
    if (tagging) Ask("Add tag", ok = "Add", onClose = { tagging = false }) { tag -> save { it.copy(tags = (it.tags + tag.removePrefix("#")).distinct()) } }
}

/** A phone photo is 5–30 MB; a note needs what fits a screen. */
private fun shrink(c: android.content.Context, u: Uri): ByteArray {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val long = maxOf(info.size.width, info.size.height)
        if (long > 2048) d.setTargetSize(info.size.width * 2048 / long, info.size.height * 2048 / long)
    }
    val png = c.contentResolver.getType(u) == "image/png"
    return ByteArrayOutputStream().also { bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(id: String, colors: List<Pair<String, Color>>, on: String?, onPick: (String) -> Unit) {
    val t = LocalTones.current
    FlowRow(Modifier.width(216.dp).padding(14.dp, 6.dp), Arrangement.spacedBy(11.dp), Arrangement.spacedBy(11.dp)) {
        colors.forEach { (name, color) ->
            Box(Modifier.testTag("$id-${name.removePrefix("#").ifEmpty { "none" }}").semantics { contentDescription = name.ifEmpty { "none" } }.size(37.dp).clip(CircleShape).background(color)
                .border(if (on == name) 2.5.dp else 1.dp, if (on == name) t.link else t.ink3.copy(alpha = .6f), CircleShape).clickable { onPick(name) }, Alignment.Center) {
                if (name.isEmpty() && id != "note-color") Icon(Icons.Filled.Block, null, tint = t.ink3)
            }
        }
    }
}

@Composable
private fun Toolbar(field: NoteField, look: Look) {
    val t = LocalTones.current
    @Composable fun tool(id: String, icon: ImageVector, label: String, on: Boolean = false, enabled: Boolean = true, act: () -> Unit) =
        Box(Modifier.clip(CircleShape).background(if (on) t.line else Color.Transparent)) { Tap(id, icon, label, enabled, onClick = act) }
    @Composable fun menu(id: String, label: String, face: @Composable () -> Unit, body: @Composable ColumnScope.(() -> Unit) -> Unit) {
        var open by remember { mutableStateOf(false) }
        Box {
            Box(Modifier.testTag(id).semantics { contentDescription = label }.clip(CircleShape).clickable { open = true }.height(48.dp).widthIn(min = 48.dp).padding(horizontal = 8.dp), Alignment.Center) { face() }
            Popup(open, { open = false }) { body { open = false } }
        }
    }
    @Composable fun words(s: String) = Row(verticalAlignment = Alignment.CenterVertically) { Text(s, fontSize = 18.sp); Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(18.dp)) }

    Row(Modifier.fillMaxWidth().testTag("format-bar").horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        tool("format-checklist", Icons.Outlined.CheckBox, "Checklist", look.kind == "todo" || look.kind == "done") { field.setKind("todo") }
        menu("format-color", "Font color", { Icon(Icons.Filled.FormatColorText, null, tint = t.ink) }) { shut -> Swatches("ink", listOf("" to t.ink) + INKS.map { it to hex(it) }, null) { shut(); field.apply("c", it.ifEmpty { null }) } }
        menu("format-highlight", "Font background", { Icon(Icons.Outlined.BorderColor, null, tint = t.ink) }) { shut -> Swatches("highlight", listOf("" to t.bg) + HIGHLIGHTS.map { it to hex(it) }, null) { shut(); field.apply("h", it.ifEmpty { null }) } }
        menu("format-style", "Text format", { words("Aa") }) { shut ->
            listOf("h1" to "Heading 1", "h2" to "Heading 2", "h3" to "Heading 3", "" to "Body").forEach { (k, l) -> Choice("style-${k.ifEmpty { "body" }}", l, on = look.kind == k) { shut(); field.setKind(k) } }
        }
        menu("format-size", "Font size", { words(look.size) }) { shut -> SIZES.forEach { z -> Choice("size-$z", z, on = look.size == z) { shut(); field.apply("z", z.takeIf { it != "15" }) } } }
        tool("undo", Icons.AutoMirrored.Filled.Undo, "Undo", enabled = look.canUndo) { field.undo() }
        tool("redo", Icons.AutoMirrored.Filled.Redo, "Redo", enabled = look.canRedo) { field.redo() }
        tool("format-bold", Icons.Filled.FormatBold, "Bold", look.bold) { field.toggle("b") }
        tool("format-italic", Icons.Filled.FormatItalic, "Italic", look.italic) { field.toggle("i") }
        tool("format-underline", Icons.Filled.FormatUnderlined, "Underline", look.underline) { field.toggle("u") }
        tool("format-strike", Icons.Filled.FormatStrikethrough, "Strikethrough", look.strike) { field.toggle("s") }
        tool("format-bullets", Icons.AutoMirrored.Filled.FormatListBulleted, "Bullets", look.kind == "ul") { field.setKind("ul") }
        tool("format-numbers", Icons.Filled.FormatListNumbered, "Numbering", look.kind == "ol") { field.setKind("ol") }
        tool("align-left", Icons.AutoMirrored.Filled.FormatAlignLeft, "Align left", look.align == "left") { field.setAlign("left") }
        tool("align-center", Icons.Filled.FormatAlignCenter, "Align center", look.align == "center") { field.setAlign("center") }
        tool("align-right", Icons.AutoMirrored.Filled.FormatAlignRight, "Align right", look.align == "right") { field.setAlign("right") }
    }
}
