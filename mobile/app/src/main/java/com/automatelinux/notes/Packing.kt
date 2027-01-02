package com.automatelinux.notes

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.pow

/**
 * The same rules as lib/packing.ts on the desktop, kept here because packing has to work with no
 * network. test/packing-cases.json holds both to the same answers.
 */
enum class Where(val id: String, val kind: String) { Pack("pack", "todo"), In("in", "done"), Buy("buy", "buy") }
data class Thing(val i: Int, val name: String, val where: Where, val star: Boolean, val same: String, val also: List<String> = emptyList())
data class Job(val head: Int, val name: String, val buy: Boolean, val end: Int, val items: List<Thing>)
data class Counts(val total: Int, val pack: Int, val inCar: Int, val buy: Int, val star: Int)
data class Usual(val name: String, val lists: Int)

private val LEAD = Regex("^[\\s*!?\\-•]+")
private val TAIL = Regex("[\\s.,;:]+$")
private val SPACE = Regex("\\s+")
private val FINALS = mapOf('ם' to 'מ', 'ן' to 'נ', 'ץ' to 'צ', 'ף' to 'פ', 'ך' to 'כ')
private val BUY = Regex("^(לקנות|קניות|לרכוש|to buy|buy)")
private val NOT_A_THING = Regex("\\d{6}|https?:|www\\.")

private fun lead(t: String) = LEAD.find(t)?.value.orEmpty()
private fun clean(t: String) = t.replace(LEAD, "").replace(TAIL, "").replace(SPACE, " ").lowercase()
private val Line.isHead get() = k == "h1" || k == "h2" || k == "h3" || t.trim().endsWith(":")
private val List<Line>.empty get() = all { it.t.isBlank() && it.k != "img" }

fun stem(t: String): String = clean(t).replace(Regex("^\\d+\\s+"), "").split(" ").joinToString(" ") { w ->
    val s = w.map { FINALS[it] ?: it }.joinToString("")
    if (s.length > 4 && (s.endsWith("ות") || s.endsWith("ימ"))) s.dropLast(2) else if (s.length > 3 && s.endsWith("ה")) s.dropLast(1) else s
}

fun jobs(doc: List<Line>): List<Job> {
    class Open(val head: Int, val name: String, val buy: Boolean, var end: Int) { val items = ArrayList<Thing>() }
    val out = arrayListOf(Open(-1, "", false, 0))
    doc.forEachIndexed { i, l ->
        if (l.k == "img" || l.t.isBlank()) return@forEachIndexed
        if (l.isHead) { out += Open(i, l.t.trim().replace(Regex("\\s*:$"), ""), BUY.containsMatchIn(clean(l.t)), i + 1); return@forEachIndexed }
        val s = out.last()
        s.end = i + 1
        val same = clean(l.t)
        if (same.isEmpty()) return@forEachIndexed
        val where = when { l.k == "done" -> Where.In; l.k == "buy" -> Where.Buy; l.k == "todo" || !s.buy -> Where.Pack; else -> Where.Buy }
        s.items += Thing(i, l.t.replace(LEAD, "").trim(), where, '*' in lead(l.t), same)
    }
    return out.map { s ->
        Job(s.head, s.name, s.buy, s.end, s.items.map { x -> x.copy(also = out.filter { o -> o !== s && o.name.isNotEmpty() && o.items.any { it.same == x.same } }.map { it.name }.distinct()) })
    }.filter { it.head >= 0 || it.items.isNotEmpty() }
}

fun count(list: List<Job>): Counts {
    val at = HashMap<String, Where>()
    val all = list.flatMap { it.items }
    for (x in all) if (at[x.same].let { it == null || it == Where.In }) at[x.same] = x.where
    return Counts(at.size, at.values.count { it == Where.Pack }, at.values.count { it == Where.In }, at.values.count { it == Where.Buy }, all.filter { it.star }.map { it.same }.toSet().size)
}

fun putThing(doc: List<Line>, i: Int, where: Where): List<Line> {
    val same = clean(doc[i].t)
    return doc.map { if (it.k != "img" && !it.isHead && clean(it.t) == same) it.copy(k = where.kind) else it }
}
fun Where.next() = if (this == Where.Pack) Where.In else Where.Pack
fun unpackAll(doc: List<Line>) = doc.map { if (it.k == "done") it.copy(k = "todo") else it }

fun setStar(doc: List<Line>, i: Int, on: Boolean) = doc.mapIndexed { at, l ->
    val old = lead(l.t)
    if (at != i || ('*' in old) == on) return@mapIndexed l
    val head = if (on) "*$old" else old.replace("*", "")
    val by = head.length - old.length
    l.copy(t = head + l.t.drop(old.length), m = l.m.map { m ->
        JsonArray(listOf(JsonPrimitive((m[0].jsonPrimitive.int + by).coerceAtLeast(0)), JsonPrimitive((m[1].jsonPrimitive.int + by).coerceAtLeast(0))) + m.drop(2))
    }.filter { it[0].jsonPrimitive.int < it[1].jsonPrimitive.int })
}
fun renameThing(doc: List<Line>, i: Int, name: String) = doc.mapIndexed { at, l -> if (at == i) l.copy(t = lead(l.t) + name, m = emptyList()) else l }
fun removeThing(doc: List<Line>, i: Int) = doc.filterIndexed { at, _ -> at != i }.ifEmpty { listOf(Line("")) }

fun addThing(doc: List<Line>, head: Int, name: String): List<Line> {
    val at = jobs(doc).firstOrNull { it.head == head }?.end ?: 0
    val rest = if (doc.empty) emptyList() else doc
    return rest.take(at) + Line(name) + rest.drop(at)
}
fun addJob(doc: List<Line>, name: String): List<Line> = (if (doc.empty) emptyList() else doc) + Line(name.replace(TAIL_COLON, "") + ":", k = "h3")
private val TAIL_COLON = Regex("[\\s:]+$")

private val cache = Collections.synchronizedMap(WeakHashMap<Note, Map<String, String>>())
private val NONE = emptyMap<String, String>()
private fun things(n: Note): Map<String, String>? = (cache[n] ?: run {
    val lines = n.doc.filter { it.k != "img" && it.t.isNotBlank() && !it.isHead }.map { it.t.replace(LEAD, "").trim() }.filter { it.isNotEmpty() }
    val short = lines.filter { it.length <= 26 && it.split(SPACE).size <= 4 && !NOT_A_THING.containsMatchIn(it) }
    val found = if (lines.size < 4 || short.size < lines.size * .75) NONE else short.associate { stem(it) to it.replace(Regex("^\\d+\\s+"), "") }
    found.also { cache[n] = it }
}).takeIf { it !== NONE }

private fun within(a: String, b: String): Boolean { val w = b.split(" "); return a.split(" ").all { it in w } }

/** Things on two or more of his other packing lists that this one lacks, most usual first. */
fun usual(note: Note, notes: Collection<Note>, now: Long, limit: Int = 12): List<Usual> {
    val here = jobs(note.doc).flatMap { j -> j.items.map { stem(it.name) } }.distinct()
    val others = notes.filter { it.id != note.id && !it.purged && it.deletedAt == null }.mapNotNull { n -> things(n)?.let { n to it } }
    val known = here.toSet() + others.filter { it.first.pack }.flatMap { it.second.keys }
    class Seen(var name: String, var at: Long) { var lists = 0; var score = 0.0 }
    val seen = HashMap<String, Seen>()
    for ((n, t) in others) {
        if (!n.pack && t.keys.count { it in known } < 2) continue
        val weight = 0.5.pow(maxOf(0L, now - n.modifiedAt) / (365.0 * 86_400_000))
        for ((k, name) in t) seen.getOrPut(k) { Seen(name, n.modifiedAt) }.apply {
            lists++; score += weight
            if (n.modifiedAt > at) { this.name = name; at = n.modifiedAt }
        }
    }
    val taken = ArrayList(here)
    val out = ArrayList<Usual>()
    for ((k, v) in seen.entries.filter { it.value.lists >= 2 }.sortedWith(compareByDescending<Map.Entry<String, Seen>> { it.value.score }.thenBy { it.key })) {
        if (out.size == limit) break
        if (taken.any { within(k, it) || within(it, k) }) continue
        taken += k
        out += Usual(v.name, v.lists)
    }
    return out
}
