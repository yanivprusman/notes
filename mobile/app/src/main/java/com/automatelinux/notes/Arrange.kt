package com.automatelinux.notes

import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The same rules as lib/view.ts on the desktop. */
enum class ViewKind(val id: String, val label: String) {
    Large("large", "Grid (large)"), Small("small", "Grid (small)"), Rows("list", "List"), Simple("simple", "Simple list")
}

enum class Sort(val id: String, val label: String) {
    CreatedAsc("created-asc", "Date created (ascending)"), CreatedDesc("created-desc", "Date created (descending)"),
    ModifiedAsc("modified-asc", "Date modified (ascending)"), ModifiedDesc("modified-desc", "Date modified (descending)"),
    NameAsc("name-asc", "Name (A to Z)"), NameDesc("name-desc", "Name (Z to A)");
    val byName get() = this == NameAsc || this == NameDesc
    val byCreated get() = this == CreatedAsc || this == CreatedDesc
}

/** The drawer entry that gathers the notes with this word in their title. */
const val SUMMARY = "תמצית"

data class Prefs(val view: ViewKind = ViewKind.Large, val sort: Sort = Sort.ModifiedDesc, val group: Boolean = true, val pin: Boolean = false)

private fun cal(t: Long) = Calendar.getInstance().apply { timeInMillis = t }
private fun Calendar.sameDay(o: Calendar) = get(Calendar.YEAR) == o.get(Calendar.YEAR) && get(Calendar.DAY_OF_YEAR) == o.get(Calendar.DAY_OF_YEAR)
private fun format(pattern: String, t: Long) = SimpleDateFormat(pattern, Locale.US).format(Date(t))

fun Note.name(): String = title.ifBlank { cal(createdAt).let { "Text note ${it.get(Calendar.MONTH) + 1}/${it.get(Calendar.DAY_OF_MONTH)}" } }

fun stamp(t: Long, now: Long = System.currentTimeMillis()): String = when {
    cal(t).sameDay(cal(now)) -> format("HH:mm", t)
    cal(t).get(Calendar.YEAR) == cal(now).get(Calendar.YEAR) -> format("MMM d", t)
    else -> format("MMM d, yyyy", t)
}

private fun groupOf(t: Long, now: Long): String {
    val d = cal(t)
    val today = cal(now)
    if (d.sameDay(today)) return "Today"
    val sunday = cal(now).apply {
        add(Calendar.DAY_OF_MONTH, 1 - get(Calendar.DAY_OF_WEEK))
        listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND).forEach { set(it, 0) }
    }
    if (t >= sunday.timeInMillis && t < now) return "This week"
    if (d.get(Calendar.YEAR) == today.get(Calendar.YEAR) && d.get(Calendar.MONTH) == today.get(Calendar.MONTH)) return "This month"
    return format("MMMM yyyy", t)
}

data class Group(val head: String, val notes: List<Note>)

fun arrange(notes: List<Note>, p: Prefs): List<Group> {
    val names = Collator.getInstance(Locale("he"))
    val at: (Note) -> Long = { if (p.sort.byCreated) it.createdAt else it.modifiedAt }
    val up: Comparator<Note> = if (p.sort.byName) Comparator { a, b -> names.compare(a.name(), b.name()) } else compareBy(at)
    val down = p.sort == Sort.CreatedDesc || p.sort == Sort.ModifiedDesc || p.sort == Sort.NameDesc
    val sorted = notes.sortedWith((if (down) up.reversed() else up).thenBy { it.id })
    val (pinned, rest) = if (p.pin) sorted.partition { it.favorite } else emptyList<Note>() to sorted
    val now = System.currentTimeMillis()
    val groups = if (!p.group || p.sort.byName) listOf(Group("", rest)) else rest.groupBy { groupOf(at(it), now) }.map { Group(it.key, it.value) }
    return ((if (pinned.isEmpty()) emptyList() else listOf(Group("Favorites", pinned))) + groups).filter { it.notes.isNotEmpty() }
}
