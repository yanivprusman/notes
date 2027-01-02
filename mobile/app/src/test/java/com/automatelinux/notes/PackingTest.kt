package com.automatelinux.notes

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.File

/** The same cases as the desktop's test/packing.test.mjs. */
class PackingTest {
    private val cases = json.parseToJsonElement(File("../../test/packing-cases.json").readText()).jsonObject
    private fun list(k: String) = cases.getValue(k).jsonArray
    private fun doc(e: JsonElement?) = json.decodeFromJsonElement<List<Line>>(e!!)
    private val JsonElement.s get() = jsonPrimitive.content

    @Test fun lists() = list("lists").map { it.jsonObject }.forEach { c ->
        val jobs = jobs(doc(c["doc"]))
        val got = buildJsonArray { jobs.forEach { j -> addJsonArray { add(j.name); j.items.forEach { x -> addJsonArray { add(x.name); add(x.where.id); add(x.star); add(x.also.joinToString("|")) } } } } }
        assertEquals(c["name"]!!.s, c["sections"], got)
        val n = count(jobs)
        val want = c["tally"]!!.jsonObject
        assertEquals(c["name"]!!.s, listOf("total", "pack", "in", "buy", "star").map { want[it]!!.jsonPrimitive.int }, listOf(n.total, n.pack, n.inCar, n.buy, n.star))
    }

    @Test fun edits() = list("edits").map { it.jsonObject }.forEach { c ->
        val d = doc(c["doc"])
        val a = c["args"]!!.jsonArray
        fun at() = a[0].jsonPrimitive.int
        val got = when (val what = c["do"]!!.s) {
            "put" -> putThing(d, at(), Where.entries.first { it.id == a[1].s })
            "unpackAll" -> unpackAll(d)
            "setStar" -> setStar(d, at(), a[1].jsonPrimitive.boolean)
            "rename" -> renameThing(d, at(), a[1].s)
            "remove" -> removeThing(d, at())
            "add" -> addThing(d, at(), a[1].s)
            "addJob" -> addJob(d, a[0].s)
            else -> error(what)
        }
        assertEquals(c["name"]!!.s, doc(c["gives"]), got)
    }

    @Test fun sameThing() {
        for (p in list("same")) assertEquals(stem(p.jsonArray[0].s), stem(p.jsonArray[1].s))
        for (p in list("different")) assertNotEquals(stem(p.jsonArray[0].s), stem(p.jsonArray[1].s))
    }

    @Test fun usual() {
        val now = 1_800_000_000_000
        val u = cases.getValue("usual").jsonObject
        val notes = u["notes"]!!.jsonArray.mapIndexed { i, e ->
            val o = e.jsonObject
            Note(id = "$i", doc = o["things"]!!.jsonArray.map { Line(it.s) }, modifiedAt = now - o["daysAgo"]!!.jsonPrimitive.long * 86_400_000, deletedAt = o["deletedAt"]?.jsonPrimitive?.long)
        }
        assertEquals(u["gives"]!!.jsonArray.map { Usual(it.jsonObject["name"]!!.s, it.jsonObject["lists"]!!.jsonPrimitive.int) }, usual(notes[0], notes, now))
    }
}
