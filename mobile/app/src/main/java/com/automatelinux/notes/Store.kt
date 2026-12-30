package com.automatelinux.notes

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

data class State(
    val notes: Map<String, Note> = emptyMap(),
    val folders: Map<String, Folder> = emptyMap(),
    val ready: Boolean = false,
    val error: String = "",
)

/**
 * Every note, in this phone's own database and in memory, kept level with the server.
 *
 * An edit is on disk before anything is sent, marked dirty until the server has it — so the
 * app works the same with no network, and nothing typed depends on one. What happens when the
 * same note was edited on both devices is decided in one place, lib/sync.ts on the server.
 */
object Store {
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    private lateinit var db: Db
    private val dirty = HashSet<String>()
    private val dirtyFolders = HashSet<String>()
    private var rev = 0L
    private val syncing = Mutex()
    private val loaded = Mutex(locked = true)

    fun init(context: Context) {
        app = context.applicationContext
        db = Db(app)
        scope.launch {
            val notes = HashMap<String, Note>()
            val folders = HashMap<String, Folder>()
            db.readAll { kind, id, body, isDirty ->
                when (kind) {
                    "note" -> { notes[id] = json.decodeFromString(body); if (isDirty) dirty += id }
                    "folder" -> { folders[id] = json.decodeFromString(body); if (isDirty) dirtyFolders += id }
                    "rev" -> rev = body.toLong()
                }
            }
            synchronized(this@Store) { _state.value = State(notes + _state.value.notes, folders + _state.value.folders, ready = rev > 0) }
            loaded.unlock()
        }
    }

    @Synchronized
    fun put(vararg list: Note) = put(list.toList())

    @Synchronized
    fun put(list: List<Note>) {
        val s = _state.value
        // Always from the revision held now: the caller's copy may predate a sync.
        val fresh = list.map { it.copy(rev = s.notes[it.id]?.rev ?: 0) }
        db.write { fresh.forEach { n -> save("note", n.id, json.encodeToString(Note.serializer(), n), true) } }
        dirty += fresh.map { it.id }
        _state.value = s.copy(notes = s.notes + fresh.associateBy { it.id })
        push()
    }

    @Synchronized
    fun put(f: Folder) {
        db.write { save("folder", f.id, json.encodeToString(Folder.serializer(), f), true) }
        dirtyFolders += f.id
        _state.value = _state.value.let { it.copy(folders = it.folders + (f.id to f)) }
        push()
    }

    /** Now, and — should the app be closed or the network be away — whenever there next is one. */
    private fun push() {
        WorkManager.getInstance(app).enqueueUniqueWork(
            "push", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<PushWorker>()
                .setInitialDelay(20, TimeUnit.SECONDS)
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES).build(),
        )
        scope.launch { sync() }
    }

    val hasUnsent: Boolean @Synchronized get() = dirty.isNotEmpty() || dirtyFolders.isNotEmpty()

    /** True when this phone and the server are level. */
    suspend fun sync(): Boolean {
        loaded.withLock { }
        return syncing.withLock {
            try {
                Images.sendPending()
                do {
                    val (sent, sentFolders, since) = synchronized(this) {
                        val s = _state.value
                        Triple(dirty.take(100).map { s.notes.getValue(it) }, dirtyFolders.map { s.folders.getValue(it) }, rev)
                    }
                    val body = json.encodeToString(SyncRequest.serializer(), SyncRequest(since, sent, sentFolders))
                    val reply = json.decodeFromString(SyncReply.serializer(), Http.text("POST", "api/sync", body))
                    take(reply, sent, sentFolders)
                } while (reply.more || hasUnsent)
                true
            } catch (e: IOException) {
                _state.value = _state.value.copy(error = e.message ?: "no connection")
                false
            }
        }
    }

    @Synchronized
    private fun take(reply: SyncReply, sent: List<Note>, sentFolders: List<Folder>) {
        val notes = HashMap(_state.value.notes)
        val folders = HashMap(_state.value.folders)
        val pushed = sent.associateBy { it.id }
        db.write {
            for (n in sent) if (notes[n.id] === n) { dirty -= n.id; clean("note", n.id) }
            for (f in sentFolders) if (folders[f.id] === f) { dirtyFolders -= f.id; clean("folder", f.id) }
            for (n in reply.notes) {
                val mine = notes[n.id]
                if (mine != null && n.id in dirty) {
                    // Typed on while this was in flight. If the server took what was sent, carry on from
                    // there; otherwise the old revision stays and the server keeps both texts next time.
                    val was = pushed[n.id]
                    if (was != null && was.title == n.title && was.doc == n.doc) {
                        val next = mine.copy(rev = n.rev)
                        notes[n.id] = next
                        save("note", n.id, json.encodeToString(Note.serializer(), next), true)
                    }
                } else if (n.purged) { notes -= n.id; drop("note", n.id) }
                else { notes[n.id] = n; save("note", n.id, json.encodeToString(Note.serializer(), n), false) }
            }
            for (f in reply.folders) {
                if (f.id in dirtyFolders) continue
                if (f.deleted) { folders -= f.id; drop("folder", f.id) }
                else { folders[f.id] = f; save("folder", f.id, json.encodeToString(Folder.serializer(), f), false) }
            }
            save("rev", "rev", reply.rev.toString(), false)
        }
        rev = reply.rev
        _state.value = State(notes, folders, ready = _state.value.ready || !reply.more)
    }

    /** While the app is on screen: the desktop's edits arrive as they are made. */
    suspend fun follow() = withContext(Dispatchers.IO) {
        while (true) {
            if (!sync()) { delay(4000); continue }
            try {
                runInterruptible { Http.text("GET", "api/wait?since=$rev") }
            } catch (e: IOException) {
                delay(3000)
            }
        }
    }
}

class PushWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (!Store.hasUnsent && !Images.hasPending || Store.sync()) Result.success() else Result.retry()
}

object Http {
    private fun open(method: String, path: String) =
        (URL(BuildConfig.API_BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 40_000
            setRequestProperty("Authorization", "Bearer ${BuildConfig.API_TOKEN}")
        }

    private fun HttpURLConnection.result(): ByteArray {
        if (responseCode == 200) return inputStream.use { it.readBytes() }
        val said = errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
        val error = runCatching { json.decodeFromString(SyncReply.serializer(), said).error }.getOrDefault("")
        throw IOException(error.ifEmpty { "HTTP $responseCode" })
    }

    fun text(method: String, path: String, body: String? = null): String = bytes(method, path, body?.encodeToByteArray()).decodeToString()

    fun bytes(method: String, path: String, body: ByteArray? = null): ByteArray {
        val c = open(method, path)
        try {
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body) } }
            return c.result()
        } finally {
            c.disconnect()
        }
    }
}

/** Pictures: kept as files, shown from the phone, uploaded when there is a network. */
object Images {
    private lateinit var dir: File
    private lateinit var pending: File
    fun init(context: Context) {
        dir = File(context.filesDir, "images").apply { mkdirs() }
        pending = File(context.filesDir, "images-to-send").apply { mkdirs() }
    }

    val hasPending: Boolean get() = pending.list().orEmpty().isNotEmpty()

    fun add(id: String, bytes: ByteArray) {
        File(dir, id).writeBytes(bytes)
        File(pending, id).createNewFile()
    }

    fun sendPending() {
        for (mark in pending.listFiles().orEmpty()) {
            Http.bytes("PUT", "api/images/${mark.name}", File(dir, mark.name).readBytes())
            mark.delete()
        }
    }

    /** The picture's file, fetched on first sight. Off the main thread. */
    fun file(id: String): File {
        val f = File(dir, id)
        if (!f.exists()) {
            val part = File.createTempFile(id, ".part", dir)
            try {
                part.writeBytes(Http.bytes("GET", "api/images/$id"))
                part.renameTo(f)
            } finally {
                part.delete()
            }
        }
        return f
    }
}

private class Db(context: Context) : SQLiteOpenHelper(context, "notes.db", null, 1) {
    override fun onCreate(d: SQLiteDatabase) =
        d.execSQL("CREATE TABLE items (kind TEXT NOT NULL, id TEXT NOT NULL, body TEXT NOT NULL, dirty INTEGER NOT NULL, PRIMARY KEY (kind, id))")

    override fun onUpgrade(d: SQLiteDatabase, from: Int, to: Int) = Unit

    fun readAll(each: (kind: String, id: String, body: String, dirty: Boolean) -> Unit) =
        readableDatabase.rawQuery("SELECT kind, id, body, dirty FROM items", null).use { c ->
            while (c.moveToNext()) each(c.getString(0), c.getString(1), c.getString(2), c.getInt(3) != 0)
        }

    fun write(block: Db.() -> Unit) {
        val d = writableDatabase
        d.beginTransaction()
        try { block(); d.setTransactionSuccessful() } finally { d.endTransaction() }
    }

    fun save(kind: String, id: String, body: String, dirty: Boolean) {
        writableDatabase.replaceOrThrow("items", null, ContentValues().apply {
            put("kind", kind); put("id", id); put("body", body); put("dirty", if (dirty) 1 else 0)
        })
    }
    fun clean(kind: String, id: String) = writableDatabase.execSQL("UPDATE items SET dirty = 0 WHERE kind = ? AND id = ?", arrayOf(kind, id))
    fun drop(kind: String, id: String) { writableDatabase.delete("items", "kind = ? AND id = ?", arrayOf(kind, id)) }
}
