package com.automatelinux.notes

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val content = TextStyle(textDirection = TextDirection.Content)
private fun rtl(s: String) = s.firstOrNull { it.isLetter() }?.let { Character.getDirectionality(it) in listOf(Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) } == true

private sealed interface Entry { val key: String }
private data class Head(val job: Job) : Entry { override val key get() = "h${job.head}" }
private data class Take(val x: Thing, override val key: String) : Entry

/** The note as a packing list. Every change goes through the note's text field, so undo and sync are its own. */
@Composable
fun ColumnScope.PackingList(note: Note, change: ((List<Line>) -> List<Line>) -> Unit, undo: () -> Unit) {
    val t = LocalTones.current
    val dark = t.bg.red < .5f
    val green = if (dark) Color(0xFF5FCE90) else Color(0xFF1F7A46)
    val amber = if (dark) Color(0xFFFFBE4D) else Color(0xFFB26A00)
    val buzz = LocalHapticFeedback.current
    val state by Store.state.collectAsState()
    val list = remember(note.doc) { jobs(note.doc) }
    val n = remember(list) { count(list) }
    val offers by produceState(emptyList<Usual>(), note.doc, state.notes) { value = withContext(Dispatchers.Default) { usual(note, state.notes.values, System.currentTimeMillis()) } }
    var filter by remember { mutableStateOf("all") }
    var job by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var did by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Thing?>(null) }
    val input = remember { FocusRequester() }

    val names = list.map { it.name }.filter { it.isNotEmpty() }.distinct()
    val only = job.takeIf { it in names }.orEmpty()
    val want = only.ifEmpty { target }
    val into = list.firstOrNull { it.name.isNotEmpty() && it.name == want } ?: list.lastOrNull { !it.buy } ?: list.lastOrNull()
    fun act(said: String = "", f: (List<Line>) -> List<Line>) { change(f); did = said }
    fun insert(name: String) = act { addThing(it, into?.head ?: -1, name) }
    fun submit() { if (text.isNotBlank()) { insert(text.trim()); text = "" } }
    fun fits(x: Thing) = when (filter) { "all" -> true; "star" -> x.star; else -> x.where.id == filter }
    val all = n.total > 0 && n.inCar == n.total

    val rows = buildList {
        val seen = HashMap<String, Int>()
        for (j in list) {
            if (only.isNotEmpty() && j.name != only) continue
            val shown = j.items.sortedBy { it.where == Where.In }.filter(::fits)
            if (shown.isEmpty() && (filter != "all" || j.head < 0)) continue
            if (j.name.isNotEmpty()) add(Head(j))
            // Named, not numbered: a row keeps its identity as it moves, so it glides to its new place.
            for (x in shown) { val k = "${j.name}/${x.same}"; val c = seen.merge(k, 1, Int::plus); add(Take(x, "r$k/$c")) }
        }
    }

    Column(Modifier.padding(20.dp, 14.dp, 20.dp, 10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            val big = if (n.total == 0) "Nothing on the list yet" else if (all) "Everything is in the car" else "${n.inCar} of ${n.total}"
            Text(big, Modifier.testTag("pack-sum"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = if (all) green else t.ink)
            if (n.total > 0 && !all) Text(" in the car" + if (n.buy > 0) " · ${n.buy} to buy" else "", Modifier.padding(bottom = 2.dp), fontSize = 16.sp, color = t.ink2)
        }
        val at by animateFloatAsState(if (n.total == 0) 0f else n.inCar / n.total.toFloat(), spring(dampingRatio = .8f, stiffness = 180f), label = "road")
        BoxWithConstraints(Modifier.padding(top = 6.dp).fillMaxWidth().height(30.dp)) {
            val x = (maxWidth - 26.dp) * at.coerceIn(0f, 1f)
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).clip(CircleShape).background(t.line))
            Box(Modifier.align(Alignment.BottomStart).width(x + 13.dp).height(4.dp).clip(CircleShape).background(green))
            Icon(Icons.Filled.LocalShipping, null, Modifier.align(Alignment.BottomStart).offset(x = x, y = (-3).dp).size(26.dp), if (all) green else t.ink)
        }
    }
    @Composable fun chip(id: String, label: String, number: Int?, on: Boolean, act: () -> Unit) =
        Row(Modifier.testTag(id).semantics { selected = on }.clip(CircleShape).background(if (on) t.ink else t.soft).clickable(role = Role.Tab, onClick = act).heightIn(min = 40.dp).padding(horizontal = 15.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp, color = if (on) t.bg else t.ink, style = content)
            number?.let { Text("$it", fontSize = 13.sp, color = if (on) t.bg.copy(alpha = .75f) else t.ink2) }
        }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        for ((id, label, number) in listOf(Triple("all", "All", n.total), Triple("pack", "To pack", n.pack), Triple("in", "In the car", n.inCar), Triple("buy", "To buy", n.buy), Triple("star", "Don't forget", n.star)))
            if (id == filter || id != "buy" && id != "star" || number > 0) chip("pack-filter-$id", label, number, filter == id) { filter = id }
        if (names.size > 1) {
            Box(Modifier.width(1.dp).height(22.dp).background(t.line))
            names.forEach { j -> chip("pack-filter-job", j, null, only == j) { job = if (only == j) "" else j } }
        }
    }

    LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("packing"), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 20.dp)) {
        items(rows, { it.key }) { e ->
            val side = if (rtl(if (e is Head) e.job.name else (e as Take).x.name)) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides side) {
                when (e) {
                    is Head -> Row(Modifier.animateItem().fillMaxWidth().padding(start = 10.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(e.job.name, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Tap("pack-job-add", Icons.Filled.Add, "Add to ${e.job.name}", tint = t.ink2) { target = e.job.name; if (only.isNotEmpty()) job = e.job.name; input.requestFocus() }
                    }
                    is Take -> ThingRow(e.x, green, amber, Modifier.animateItem(),
                        onTap = { buzz.performHapticFeedback(HapticFeedbackType.LongPress); act { putThing(it, e.x.i, e.x.where.next()) } },
                        onPut = { w -> act { putThing(it, e.x.i, w) } }, onStar = { act { setStar(it, e.x.i, !e.x.star) } },
                        onEdit = { editing = e.x }, onRemove = { act("Removed ${e.x.name}") { removeThing(it, e.x.i) } })
                }
            }
        }
        if (rows.isEmpty() && n.total > 0) item("none") { Text("Nothing here with this filter", Modifier.fillMaxWidth().padding(24.dp, 40.dp), color = t.ink2, fontSize = 15.sp) }
        item("more") {
            Row(Modifier.animateItem().horizontalScroll(rememberScrollState())) {
                TextButton({ naming = true }, Modifier.testTag("add-job")) { Text("Add a job", fontSize = 15.sp) }
                if (n.inCar > 0) TextButton({ act("Everything is unticked", ::unpackAll); filter = "all" }, Modifier.testTag("pack-unpack-all")) { Text("Going home: untick all", fontSize = 15.sp) }
            }
        }
    }

    HorizontalDivider(color = t.line)
    if (did.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(20.dp, 4.dp, 10.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(did, Modifier.weight(1f), fontSize = 14.sp, color = t.ink2, style = content)
        TextButton({ undo(); did = "" }, Modifier.testTag("pack-undo")) { Text("Undo", fontSize = 15.sp) }
    }
    if (offers.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 8.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text("You usually take", fontSize = 13.sp, color = t.ink2)
        offers.forEach { o ->
            Row(Modifier.testTag("pack-usual").semantics { contentDescription = "Add ${o.name}, on ${o.lists} of your lists" }.clip(CircleShape).background(t.soft).clickable { insert(o.name) }.heightIn(min = 40.dp).padding(start = 10.dp, end = 15.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Icon(Icons.Filled.Add, null, Modifier.size(16.dp), t.ink2); Text(o.name, fontSize = 15.sp, style = content)
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 8.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).clip(CircleShape).background(t.soft).padding(18.dp, 13.dp)) {
            if (text.isEmpty()) Text(if (into?.name.isNullOrEmpty()) "Add an item" else "Add to ${into!!.name}", fontSize = 16.sp, color = t.ink2)
            BasicTextField(text, { text = it.replace("\n", "").take(200) }, Modifier.fillMaxWidth().focusRequester(input).testTag("pack-add-text"), singleLine = true, cursorBrush = SolidColor(t.link),
                textStyle = TextStyle(color = t.ink, fontSize = 16.sp, textDirection = if (text.isEmpty()) TextDirection.Ltr else TextDirection.Content),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { submit() })
        }
        Tap("pack-add", Icons.Filled.Add, "Add", text.isNotBlank(), onClick = ::submit)
    }

    if (naming) Ask("Add a job", ok = "Add", onClose = { naming = false }) { name -> act { addJob(it, name) }; target = name.trimEnd(' ', ':'); job = ""; filter = "all" }
    editing?.let { x -> Ask("Edit item", x.name, "Save", { editing = null }) { name -> act { renameThing(it, x.i, name) } } }
}

@Composable
private fun ThingRow(x: Thing, green: Color, amber: Color, modifier: Modifier, onTap: () -> Unit, onPut: (Where) -> Unit, onStar: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit) {
    val t = LocalTones.current
    var more by remember { mutableStateOf(false) }
    val inCar = x.where == Where.In
    val fill by animateColorAsState(if (inCar) green else Color.Transparent, label = "tick")
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).testTag("pack-item").semantics { stateDescription = when (x.where) { Where.In -> "in the car"; Where.Buy -> "to buy"; Where.Pack -> "to pack" } }
                .clip(RoundedCornerShape(14.dp)).clickable(role = Role.Checkbox, onClick = onTap).heightIn(min = 56.dp).padding(10.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).clip(CircleShape).background(fill).border(2.dp, if (inCar) green else t.ink3, CircleShape), Alignment.Center) {
                    if (inCar) Icon(Icons.Filled.Check, null, Modifier.size(19.dp), t.bg)
                    if (x.where == Where.Buy) Icon(Icons.Outlined.ShoppingCart, null, Modifier.size(16.dp), t.ink2)
                }
                Column(Modifier.weight(1f)) {
                    Text(x.name, fontSize = 18.sp, color = if (inCar) t.ink2 else t.ink, textDecoration = if (inCar) TextDecoration.LineThrough else null, style = content)
                    if (x.also.isNotEmpty()) Text(x.also.joinToString(" · "), fontSize = 13.sp, color = t.ink2, style = content)
                }
                if (x.star) Icon(Icons.Filled.Star, "Don't forget", Modifier.size(20.dp), if (inCar) amber.copy(alpha = .45f) else amber)
            }
            Box {
                Tap("pack-item-more", Icons.Filled.MoreVert, "Options for ${x.name}", tint = t.ink3) { more = true }
                // The menu is in English whichever way the row reads.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Popup(more, { more = false }) {
                        fun pick(f: () -> Unit): () -> Unit = { more = false; f() }
                        Choice("pack-set-pack", "To pack", Icons.Outlined.Inventory2, x.where == Where.Pack, pick { onPut(Where.Pack) })
                        Choice("pack-set-in", "In the car", Icons.Outlined.LocalShipping, inCar, pick { onPut(Where.In) })
                        Choice("pack-set-buy", "To buy", Icons.Outlined.ShoppingCart, x.where == Where.Buy, pick { onPut(Where.Buy) })
                        HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                        Choice("pack-star", "Don't forget", Icons.Outlined.StarBorder, x.star, pick(onStar))
                        Choice("pack-edit", "Edit", Icons.Outlined.Edit, onClick = pick(onEdit))
                        Choice("pack-remove", "Remove", Icons.Outlined.Delete, onClick = pick(onRemove))
                    }
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = t.line)
    }
}
