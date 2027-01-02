package com.automatelinux.notes

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import java.util.UUID

/** Same JSON as lib/model.ts on the server: a note is a list of lines. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Line(
    val t: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val k: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val a: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val m: List<JsonArray> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val src: String = "",
)

@Serializable
data class Note(
    val id: String = UUID.randomUUID().toString(),
    val rev: Long = 0,
    val title: String = "",
    val doc: List<Line> = listOf(Line("")),
    val folderId: String? = null,
    val favorite: Boolean = false,
    val color: String = "",
    val tags: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val modifiedAt: Long = createdAt,
    val deletedAt: Long? = null,
    val purged: Boolean = false,
    /** Opens as a packing list (Packing.kt). */
    val pack: Boolean = false,
) {
    val text: String by lazy(LazyThreadSafetyMode.PUBLICATION) { doc.joinToString("\n") { it.t } }
    val image: String? get() = doc.firstOrNull { it.k == "img" }?.src
    val blank: Boolean get() = title.isBlank() && doc.all { it.t.isBlank() && it.k != "img" }
}

@Serializable
data class Folder(
    val id: String = UUID.randomUUID().toString(), val rev: Long = 0, val name: String,
    val color: String = "", val deleted: Boolean = false,
)

@Serializable
data class SyncRequest(val since: Long, val notes: List<Note>, val folders: List<Folder>)

@Serializable
data class SyncReply(
    val ok: Boolean, val error: String = "", val rev: Long = 0, val more: Boolean = false,
    val notes: List<Note> = emptyList(), val folders: List<Folder> = emptyList(),
)

/** A line in a card, with the sign of what it is. */
val Line.preview: String get() = when (k) { "todo" -> "☐ "; "done" -> "☑ "; "buy" -> "🛒 "; "ul" -> "• "; else -> "" } + t

/** Defaults are written out, null included: the server reads every field. */
val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; explicitNulls = true }
