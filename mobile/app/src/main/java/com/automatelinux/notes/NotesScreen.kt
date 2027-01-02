package com.automatelinux.notes

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun prefsFile(c: Context) = c.getSharedPreferences("view", Context.MODE_PRIVATE)
private fun loadPrefs(c: Context) = prefsFile(c).let { p ->
    Prefs(ViewKind.entries.firstOrNull { it.id == p.getString("view", "") } ?: ViewKind.Large,
        Sort.entries.firstOrNull { it.id == p.getString("sort", "") } ?: Sort.ModifiedDesc, p.getBoolean("group", true), p.getBoolean("pin", false))
}
private fun savePrefs(c: Context, v: Prefs) =
    prefsFile(c).edit().putString("view", v.view.id).putString("sort", v.sort.id).putBoolean("group", v.group).putBoolean("pin", v.pin).apply()

fun shareText(c: Context, notes: List<Note>) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, notes.joinToString("\n\n———\n\n") { n -> if (n.title.isBlank()) n.text else "${n.title}\n\n${n.text}" })
    if (notes.size == 1) send.putExtra(Intent.EXTRA_SUBJECT, notes[0].name())
    c.startActivity(Intent.createChooser(send, null))
}

private val PLACES = mapOf("all" to "All notes", "fav" to "Favorites", "packing" to "Packing lists", "summary" to SUMMARY, "trash" to "Trash", "none" to "Uncategorized")

@Composable
fun NotesScreen(shared: Note?, onSharedShown: () -> Unit) {
    val c = LocalContext.current
    val s by Store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var place by rememberSaveable { mutableStateOf("all") }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var fresh by remember { mutableStateOf<Note?>(null) }
    var prefs by remember { mutableStateOf(loadPrefs(c)) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var selecting by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<List<Note>?>(null) }
    var naming by remember { mutableStateOf<Folder?>(null) }
    var creating by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var purging by remember { mutableStateOf<List<Note>?>(null) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val change = { p: Prefs -> prefs = p; savePrefs(c, p) }
    val stop = { selecting = false; picked = emptySet() }

    LaunchedEffect(shared) { if (shared != null) { fresh = shared; openId = shared.id; onSharedShown() } }

    val counts = remember(s.notes, s.folders) {
        HashMap<String, Int>().apply {
            for (n in s.notes.values) if (!n.purged) {
                val keys = if (n.deletedAt != null) listOf("trash") else listOfNotNull("all", "fav".takeIf { n.favorite }, "packing".takeIf { n.pack }, "summary".takeIf { SUMMARY in n.title }, n.folderId?.takeIf { it in s.folders } ?: "none")
                keys.forEach { merge(it, 1, Int::plus) }
            }
        }
    }
    val words = q.trim()
    // Off the main thread: 4,000+ notes are filtered and sorted on every letter searched.
    val groups by produceState(emptyList<Group>(), s.notes, s.folders, place, prefs, searching, words) {
        value = withContext(Dispatchers.Default) {
            arrange(s.notes.values.filter { n ->
                when {
                    n.purged || (n.deletedAt != null) != (place == "trash") -> false
                    searching && words.isNotEmpty() -> n.name().contains(words, true) || n.text.contains(words, true) || n.tags.any { "#$it".contains(words, true) }
                    place == "all" || place == "trash" -> true
                    place == "fav" -> n.favorite
                    place == "packing" -> n.pack
                    place == "summary" -> SUMMARY in n.title
                    place == "none" -> n.folderId == null || n.folderId !in s.folders
                    else -> n.folderId == place
                }
            }, prefs)
        }
    }
    val total = groups.sumOf { it.notes.size }
    val folders = s.folders.values.filter { !it.deleted }.sortedBy { it.name.lowercase() }
    val chosen = { picked.mapNotNull { s.notes[it] } }
    val apply = { f: (Note) -> Note -> Store.put(chosen().map(f)); stop() }
    val grid = remember(place, searching) { LazyGridState() }

    val opened = openId?.let { s.notes[it] ?: fresh?.takeIf { f -> f.id == it } }
    if (opened != null) {
        key(opened.id) {
            EditorScreen(opened, s.folders[opened.folderId]?.name, onMove = { moving = listOf(it) }, onLeave = { openId = null; fresh = null })
        }
    } else ModalNavigationDrawer(
        drawerState = drawer, gesturesEnabled = !selecting && !searching,
        drawerContent = {
            Drawer(place, counts, folders, s.error, onGo = { place = it; stop(); scope.launch { drawer.close() } },
                onCreate = { creating = true }, onRename = { naming = it },
                onDrop = { f ->
                    // Its notes stay, without a folder: deleting a folder never deletes a note.
                    Store.put(s.notes.values.filter { it.folderId == f.id }.map { it.copy(folderId = null) })
                    Store.put(f.copy(deleted = true))
                    if (place == f.id) place = "all"
                })
        },
    ) {
        BackHandler(selecting || searching || drawer.isOpen || place != "all") {
            when { drawer.isOpen -> scope.launch { drawer.close() }; selecting -> stop(); searching -> { searching = false; q = "" }; else -> place = "all" }
        }
        val open = { n: Note -> if (searching) remember(c, words); openId = n.id }
        val pick = { n: Note -> selecting = true; picked = if (n.id in picked) picked - n.id else picked + n.id }
        Box(Modifier.fillMaxSize().statusBarsPadding()) {
            when {
                searching && !selecting -> SearchPane(q, { q = it }, total, { searching = false; q = "" }) {
                    NoteGrid(groups, prefs, grid, words, picked, selecting, open, pick)
                }
                selecting -> Column {
                    Row(Modifier.height(60.dp).fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val every = total > 0 && picked.size == total
                        Column(Modifier.testTag("select-all").clip(CircleShape).clickable { picked = if (every) emptySet() else groups.flatMap { it.notes }.map { it.id }.toSet() }.padding(10.dp, 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Tick(every); Text("All", fontSize = 11.sp)
                        }
                        Text("${picked.size} selected", Modifier.weight(1f).padding(start = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        TextButton(stop, Modifier.testTag("cancel-selection")) { Text("Cancel", color = LocalTones.current.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
                    }
                    NoteGrid(groups, prefs, grid, words, picked, true, open, pick)
                }
                else -> Collapsing(PLACES[place] ?: s.folders[place]?.name ?: "All notes", if (s.ready) "$total ${if (total == 1) "note" else "notes"}" else if (s.error.isEmpty()) "Loading…" else "Not connected yet", place,
                    onMenu = { scope.launch { drawer.open() } }, actions = {
                        Tap("search", Icons.Outlined.Search, "Search") { searching = true }
                        ListMenu(prefs, change, place == "trash" && total > 0, { selecting = true }, { sorting = true }) { purging = groups.flatMap { it.notes } }
                    }) { NoteGrid(groups, prefs, grid, "", picked, false, open, pick) }
            }
            if (s.ready && total == 0 && (!searching || words.isNotEmpty()))
                Text(if (searching) "No notes found" else if (place == "trash") "Trash is empty" else "No notes", Modifier.align(Alignment.Center), color = LocalTones.current.ink3, fontSize = 17.sp)
            if (selecting) SelectionBar(Modifier.align(Alignment.BottomCenter), place == "trash", picked.isNotEmpty(),
                onMove = { moving = chosen() }, onFavorite = { apply { it.copy(favorite = true) } }, onShare = { shareText(c, chosen()); stop() },
                onDelete = { apply { it.copy(deletedAt = System.currentTimeMillis()) } }, onRestore = { apply { it.copy(deletedAt = null) } }, onPurge = { purging = chosen() })
            else if (!searching && place != "trash") Box(
                Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(28.dp).testTag("create-note").shadow(8.dp, CircleShape).size(58.dp)
                    .clip(CircleShape).background(LocalTones.current.pages.getValue("")).clickable { Note(folderId = place.takeIf { it in s.folders }, pack = place == "packing").let { fresh = it; openId = it.id } },
                Alignment.Center,
            ) { Icon(Icons.Outlined.EditNote, "Create note", Modifier.size(32.dp), LocalTones.current.accent) }
        }
    }

    moving?.let { notes ->
        AlertDialog({ moving = null }, title = { Text("Move to", fontSize = 20.sp) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val go = { id: String? -> Store.put(notes.map { (Store.state.value.notes[it.id] ?: it).copy(folderId = id) }); moving = null; stop() }
                PlaceRow("move-to-none", Icons.Outlined.Folder, "Uncategorized", null, false) { go(null) }
                folders.forEach { f -> PlaceRow("move-to-folder", Icons.Outlined.Folder, f.name, null, false) { go(f.id) } }
            }
        }, confirmButton = { TextButton({ creating = true }, Modifier.testTag("move-new-folder")) { Text("Create folder") } }, dismissButton = { TextButton({ moving = null }) { Text("Cancel") } })
    }
    if (creating) Ask("Create folder", ok = "Create", onClose = { creating = false }) { Store.put(Folder(name = it)) }
    naming?.let { f -> Ask("Rename folder", f.name, "Rename", { naming = null }) { Store.put(f.copy(name = it)) } }
    if (sorting) AlertDialog({ sorting = false }, title = { Text("Sort by", fontSize = 20.sp) }, text = {
        Column {
            Sort.entries.forEach { o ->
                Row(Modifier.fillMaxWidth().testTag("sort-${o.id}").clip(RoundedCornerShape(12.dp)).clickable { change(prefs.copy(sort = o)) }, verticalAlignment = Alignment.CenterVertically) { RadioButton(prefs.sort == o, null, Modifier.padding(12.dp)); Text(o.label, fontSize = 16.sp) }
            }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            Row(Modifier.fillMaxWidth().testTag("group-by-date").clip(RoundedCornerShape(12.dp)).clickable { change(prefs.copy(group = !prefs.group)) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Text("Group by date", Modifier.weight(1f), fontSize = 16.sp); Switch(prefs.group, null) }
        }
    }, confirmButton = { TextButton({ sorting = false }, Modifier.testTag("sort-done")) { Text("Done") } })
    purging?.let { notes ->
        AlertDialog({ purging = null }, title = { Text("Delete ${notes.size} ${if (notes.size == 1) "note" else "notes"} permanently?", fontSize = 20.sp) },
            text = { Text("They are removed from the phone and the desktop, and can't be restored.") },
            confirmButton = { TextButton({ Store.put(notes.map { it.copy(purged = true) }); purging = null; stop() }, Modifier.testTag("purge-confirm")) { Text("Delete", color = LocalTones.current.accent) } },
            dismissButton = { TextButton({ purging = null }) { Text("Cancel") } })
    }
}

@Composable
private fun ListMenu(prefs: Prefs, change: (Prefs) -> Unit, canEmpty: Boolean, onSelect: () -> Unit, onSort: () -> Unit, onEmpty: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Tap("list-more", Icons.Filled.MoreVert, "More options") { open = true }
        Popup(open, { open = false }) {
            Choice("select-notes", "Select") { open = false; onSelect() }
            Choice("sort-notes", "Sort") { open = false; onSort() }
            Choice("pin-favorites", "Pin favorites to top", on = prefs.pin) { open = false; change(prefs.copy(pin = !prefs.pin)) }
            if (canEmpty) Choice("empty-trash", "Empty trash") { open = false; onEmpty() }
            HorizontalDivider(Modifier.padding(horizontal = 14.dp))
            ViewKind.entries.forEach { v -> Choice("view-${v.id}", v.label, on = prefs.view == v) { open = false; change(prefs.copy(view = v)) } }
        }
    }
}

/** The tall title that folds into the toolbar as the list is scrolled. */
@Composable
private fun Collapsing(title: String, sub: String, place: String, onMenu: () -> Unit, actions: @Composable RowScope.() -> Unit, content: @Composable () -> Unit) {
    val tall = with(LocalDensity.current) { 190.dp.toPx() }
    var hidden by rememberSaveable(place) { mutableFloatStateOf(0f) }
    val scroll = remember(place, tall) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset = if (available.y < 0) eat(available.y) else Offset.Zero
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = if (available.y > 0) eat(available.y) else Offset.Zero
            private fun eat(dy: Float): Offset { val old = hidden; hidden = (old - dy).coerceIn(0f, tall); return Offset(0f, old - hidden) }
        }
    }
    val shown = 1 - hidden / tall
    Column(Modifier.fillMaxSize().nestedScroll(scroll)) {
        Box(Modifier.fillMaxWidth().height(with(LocalDensity.current) { (tall - hidden).toDp() }), Alignment.Center) {
            if (shown > .35f) Column(Modifier.alpha(((shown - .35f) / .65f)), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, fontSize = 31.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, Modifier.padding(top = 4.dp), fontSize = 15.sp, color = LocalTones.current.ink2)
            }
        }
        Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Tap("drawer", Icons.Filled.Menu, "Folders", onClick = onMenu)
            Text(title, Modifier.weight(1f).padding(start = 6.dp).alpha((1 - shown * 2.5f).coerceIn(0f, 1f)), fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Left, maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        content()
    }
}

@Composable
private fun PlaceRow(id: String, icon: ImageVector, label: String, count: Int?, on: Boolean, indent: Boolean = false, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    @OptIn(ExperimentalFoundationApi::class)
    Row(Modifier.fillMaxWidth().testTag(id).clip(RoundedCornerShape(14.dp)).background(if (on) LocalTones.current.line else Color.Transparent)
        .combinedClickable(onLongClick = onHold, onClick = onClick).heightIn(min = 48.dp).padding(start = if (indent) 40.dp else 14.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(23.dp), LocalTones.current.ink)
        Text(label, Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 16.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Left)
        if (count != null && count > 0) Text("$count", fontSize = 14.sp, color = LocalTones.current.ink3)
    }
}

@Composable
private fun Drawer(place: String, counts: Map<String, Int>, folders: List<Folder>, error: String, onGo: (String) -> Unit, onCreate: () -> Unit, onRename: (Folder) -> Unit, onDrop: (Folder) -> Unit) {
    ModalDrawerSheet(Modifier.width(310.dp), drawerShape = RoundedCornerShape(topEnd = 26.dp, bottomEnd = 26.dp)) {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(14.dp, 40.dp, 14.dp, 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PlaceRow("open-all", Icons.Outlined.Book, "All notes", counts["all"], place == "all") { onGo("all") }
            PlaceRow("open-fav", Icons.Outlined.StarBorder, "Favorites", counts["fav"], place == "fav") { onGo("fav") }
            PlaceRow("open-packing", Icons.Outlined.Luggage, "Packing lists", counts["packing"], place == "packing") { onGo("packing") }
            PlaceRow("open-summary", Icons.Outlined.FilterList, SUMMARY, counts["summary"], place == "summary") { onGo("summary") }
            PlaceRow("open-trash", Icons.Outlined.Delete, "Trash", counts["trash"], place == "trash") { onGo("trash") }
            HorizontalDivider(Modifier.padding(8.dp))
            PlaceRow("open-none", Icons.Outlined.Folder, "Uncategorized", counts["none"], place == "none") { onGo("none") }
            folders.forEach { f ->
                var menu by remember { mutableStateOf(false) }
                Box {
                    PlaceRow("open-folder", Icons.Outlined.Folder, f.name, counts[f.id], place == f.id, true, { menu = true }) { onGo(f.id) }
                    Popup(menu, { menu = false }) {
                        Choice("rename-folder", "Rename") { menu = false; onRename(f) }
                        Choice("delete-folder", "Delete folder, keep notes") { menu = false; onDrop(f) }
                    }
                }
            }
            FilledTonalButton(onCreate, Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp).testTag("create-folder"), colors = ButtonDefaults.filledTonalButtonColors(LocalTones.current.soft, LocalTones.current.ink)) { Text("Create folder") }
            if (error.isNotEmpty()) Text("Not synced: $error. Your changes are kept on the phone and will be sent.", Modifier.padding(8.dp, 18.dp), fontSize = 13.sp, color = LocalTones.current.accent)
        }
    }
}

@Composable
private fun SelectionBar(m: Modifier, trash: Boolean, any: Boolean, onMove: () -> Unit, onFavorite: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit, onRestore: () -> Unit, onPurge: () -> Unit) {
    @Composable fun RowScope.item(id: String, icon: ImageVector, label: String, act: () -> Unit) = Column(
        Modifier.weight(1f).testTag(id).clip(RoundedCornerShape(20.dp)).clickable(any, onClick = act).alpha(if (any) 1f else .35f).padding(vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = LocalTones.current.ink); Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
    Surface(m.navigationBarsPadding().padding(14.dp).fillMaxWidth(), RoundedCornerShape(30.dp), LocalTones.current.pages.getValue(""), shadowElevation = 10.dp) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 2.dp)) {
            if (trash) {
                item("restore-selected", Icons.Outlined.Restore, "Restore", onRestore); item("purge-selected", Icons.Outlined.Delete, "Delete", onPurge)
            } else {
                item("move-selected", Icons.AutoMirrored.Outlined.DriveFileMove, "Move", onMove); item("favorite-selected", Icons.Outlined.StarBorder, "Favorite", onFavorite)
                item("share-selected", Icons.Outlined.Share, "Share", onShare); item("delete-selected", Icons.Outlined.Delete, "Delete", onDelete)
            }
        }
    }
}

private fun recent(c: Context): List<String> = prefsFile(c).getString("recent", "").orEmpty().split('\n').filter { it.isNotBlank() }
private fun remember(c: Context, words: String) {
    if (words.isNotEmpty()) prefsFile(c).edit().putString("recent", (listOf(words) + (recent(c) - words)).take(10).joinToString("\n")).apply()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchPane(q: String, onQ: (String) -> Unit, total: Int, onClose: () -> Unit, results: @Composable () -> Unit) {
    val c = LocalContext.current
    val t = LocalTones.current
    val focus = remember { FocusRequester() }
    var past by remember { mutableStateOf(recent(c)) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.height(60.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Tap("close-search", Icons.AutoMirrored.Filled.ArrowBack, "Close search", onClick = onClose)
            if (q.isNotBlank()) Text("$total found", Modifier.padding(start = 6.dp), color = t.ink2)
        }
        Box(Modifier.weight(1f)) {
            if (q.isNotBlank()) results()
            else if (past.isNotEmpty()) Column(Modifier.padding(14.dp).clip(RoundedCornerShape(26.dp)).background(t.soft).padding(18.dp, 8.dp, 18.dp, 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent searches", Modifier.weight(1f), color = t.ink2, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    TextButton({ prefsFile(c).edit().remove("recent").apply(); past = emptyList() }, Modifier.testTag("clear-searches")) { Text("Clear all") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    past.forEach { r -> Text(r, Modifier.testTag("recent-search").clip(CircleShape).background(t.card).clickable { onQ(r) }.padding(15.dp, 8.dp), fontSize = 15.sp) }
                }
            }
        }
        Row(Modifier.navigationBarsPadding().padding(22.dp, 10.dp).shadow(5.dp, CircleShape).clip(CircleShape).background(t.pages.getValue("")).height(52.dp).padding(start = 22.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (q.isEmpty()) Text("Search", color = t.ink3, fontSize = 17.sp)
                BasicTextField(q, onQ, Modifier.fillMaxWidth().focusRequester(focus).testTag("search-notes"), singleLine = true,
                    textStyle = TextStyle(color = t.ink, fontSize = 17.sp, textDirection = TextDirection.Content), cursorBrush = SolidColor(t.link),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { remember(c, q.trim()); past = recent(c); defaultKeyboardAction(ImeAction.Done) })
            }
            if (q.isNotEmpty()) Tap("clear-search", Icons.Filled.Close, "Clear") { onQ("") }
        }
    }
}

@Composable
private fun Tick(on: Boolean, m: Modifier = Modifier) = Box(
    m.size(23.dp).clip(CircleShape).background(if (on) LocalTones.current.link else LocalTones.current.card).border(1.8.dp, if (on) LocalTones.current.link else LocalTones.current.ink3, CircleShape), Alignment.Center,
) { if (on) Icon(Icons.Filled.Check, null, Modifier.size(16.dp), Color.White) }

@Composable
private fun NoteGrid(groups: List<Group>, prefs: Prefs, grid: LazyGridState, q: String, picked: Set<String>, selecting: Boolean, onOpen: (Note) -> Unit, onPick: (Note) -> Unit) {
    val columns = when (prefs.view) { ViewKind.Large -> 2; ViewKind.Small -> 3; else -> 1 }
    LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(), grid, contentPadding = PaddingValues(10.dp, 0.dp, 10.dp, 130.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(if (columns == 1) 8.dp else 16.dp)) {
        groups.forEach { g ->
            if (g.head.isNotEmpty()) item("head ${g.head}", { GridItemSpan(maxLineSpan) }, "head") { Text(g.head, Modifier.padding(14.dp, 12.dp, 14.dp, 0.dp), fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            items(g.notes, { it.id }, contentType = { "note" }) { n -> Card(n, prefs.view, q, n.id in picked, selecting, { if (selecting) onPick(n) else onOpen(n) }, { onPick(n) }) }
        }
    }
}

private fun found(text: String, q: String, hi: Color): AnnotatedString {
    val at = if (q.isEmpty()) -1 else text.indexOf(q, ignoreCase = true)
    if (at < 0) return AnnotatedString(text.take(400))
    val from = maxOf(0, at - 60)
    return buildAnnotatedString {
        if (from > 0) append("…")
        append(text.substring(from, at)); withStyle(SpanStyle(background = hi)) { append(text.substring(at, at + q.length)) }
        append(text.substring(at + q.length).take(300))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Card(n: Note, view: ViewKind, q: String, on: Boolean, selecting: Boolean, onClick: () -> Unit, onHold: () -> Unit) {
    val t = LocalTones.current
    val page = t.pages[n.color] ?: t.card
    val body = remember(n, q, t) { found(if (q.isEmpty()) n.doc.take(12).filter { it.t.isNotBlank() }.joinToString("\n") { it.preview } else n.text.trim(), q, t.found) }
    val name = remember(n, q, t) { found(n.name(), q, t.found) }
    val content = TextStyle(textDirection = TextDirection.Content)
    val star: @Composable () -> Unit = { if (n.favorite) Icon(Icons.Filled.Star, "Favorite", Modifier.size(15.dp), Color(0xFFF2A900)) }
    if (view == ViewKind.Rows || view == ViewKind.Simple) {
        Row(Modifier.fillMaxWidth().testTag("note-card").shadow(1.5.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(page).combinedClickable(onLongClick = onHold, onClick = onClick).padding(16.dp, 13.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selecting) Tick(on, Modifier.padding(end = 0.dp))
            Column(Modifier.weight(1f).padding(start = if (selecting) 14.dp else 0.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    star(); Text(name, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = content)
                    Text(stamp(n.modifiedAt), Modifier.padding(start = 10.dp), fontSize = 12.sp, color = t.ink3)
                }
                if (view == ViewKind.Rows && body.isNotEmpty()) Text(body, Modifier.fillMaxWidth().padding(top = 3.dp), fontSize = 13.sp, lineHeight = 19.sp, color = t.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis, style = content)
            }
        }
        return
    }
    val small = view == ViewKind.Small
    Column(Modifier.testTag("note-card").clip(RoundedCornerShape(16.dp)).combinedClickable(onLongClick = onHold, onClick = onClick).padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).shadow(2.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).background(page)) {
            Column {
                n.image?.let { Picture(it, Modifier.fillMaxWidth().fillMaxHeight(.55f)) }
                // One Text per line, so each takes its own direction: a Compose Text has a single one.
                Column(Modifier.fillMaxSize().padding(if (small) 9.dp else 14.dp).drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(listOf(page.copy(alpha = 0f), page), size.height * .78f, size.height))
                }) {
                    if (q.isNotEmpty()) Text(body, Modifier.fillMaxWidth(), fontSize = 12.sp, lineHeight = 18.sp, overflow = TextOverflow.Clip, style = content)
                    else n.doc.asSequence().filter { it.k != "img" }.dropWhile { it.t.isBlank() }.take(12).forEach { l ->
                        Text(l.preview.take(240), Modifier.fillMaxWidth(), fontSize = if (small) 9.sp else 12.sp, lineHeight = if (small) 14.sp else 18.5.sp, overflow = TextOverflow.Clip, style = content)
                    }
                }
            }
            if (selecting) Tick(on, Modifier.padding(9.dp))
        }
        Row(Modifier.padding(top = 9.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            star(); Text(name, fontSize = if (small) 12.sp else 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = content)
        }
        Text(stamp(n.modifiedAt), Modifier.padding(top = 1.dp, bottom = 5.dp), fontSize = if (small) 10.sp else 11.5.sp, color = t.ink3)
    }
}

@Composable
private fun Picture(id: String, m: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, id) {
        value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(Images.file(id).path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() }.getOrNull() }
    }
    Box(m.background(LocalTones.current.soft)) { bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
}
