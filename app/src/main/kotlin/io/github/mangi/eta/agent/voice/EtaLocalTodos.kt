package io.github.mangi.eta.agent.voice

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal object EtaLocalTodos {
    data class Item(val id: Long, val title: String, val done: Boolean, val remindAt: Long? = null, val notified: Boolean = false, val dueAt: Long? = remindAt)
    enum class Creation { CREATED, DENIED, FULL, FAILED, DUPLICATE, UNAVAILABLE, UNKNOWN }

    private val revision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    @Volatile private var helper: SQLiteOpenHelper? = null
    private fun db(context: Context): SQLiteOpenHelper = helper ?: synchronized(this) {
        helper ?: object : SQLiteOpenHelper(context.applicationContext, "eta_local_todos.db", null, 3) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE todo (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, remindAt INTEGER, dueAt INTEGER, notified INTEGER NOT NULL DEFAULT 0)")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                require(oldVersion in 1..2 && newVersion == 3)
                if (oldVersion == 1) {
                    db.execSQL("ALTER TABLE todo ADD COLUMN remindAt INTEGER")
                    db.execSQL("ALTER TABLE todo ADD COLUMN notified INTEGER NOT NULL DEFAULT 0")
                }
                db.execSQL("ALTER TABLE todo ADD COLUMN dueAt INTEGER")
                db.execSQL("UPDATE todo SET dueAt=remindAt") // Preserve existing scheduled tokens.
            }
        }.also { helper = it }
    }

    // Freeze both instants at preview. Never start a second alarm for the same task.
    fun alertTime(due: Long, now: Long): Long = if (due - now > 185_000L) due - 180_000L else due

    /** Called on Main so focus/lock/revision are checked synchronously immediately before insert. */
    fun createFromLockedTurn(
        context: Context, title: String, dueAt: Long? = null,
        remindAt: Long? = dueAt?.let { alertTime(it, System.currentTimeMillis()) }, authorize: () -> Boolean,
    ): Creation {
        if (dueAt == null && remindAt != null || dueAt != null && (remindAt == null ||
                remindAt != dueAt && remindAt != dueAt - 180_000L)) return Creation.DENIED
        if (remindAt != null && !LockedWakeReminder.ready(context)) return Creation.UNAVAILABLE
        var submitted = false
        val result = try {
            val db = db(context).writableDatabase
            db.beginTransaction()
            try {
                val full = DatabaseUtils.queryNumEntries(db, "todo") >= 100
                val duplicate = remindAt != null && DatabaseUtils.queryNumEntries(db, "todo",
                    "done=0 AND title=? AND dueAt=?", arrayOf(title, dueAt.toString())) != 0L
                when {
                    !authorize() || (remindAt != null && remindAt <= System.currentTimeMillis() + 1_000L) -> Creation.DENIED
                    duplicate -> Creation.DUPLICATE
                    full -> Creation.FULL
                    else -> {
                        val id = db.insertOrThrow("todo", null, ContentValues().apply {
                            put("title", title)
                            if (remindAt != null) { put("remindAt", remindAt); put("dueAt", dueAt) }
                        })
                        // A token alone cannot display anything: delivery must claim the committed row.
                        if (remindAt != null) {
                            submitted = true
                            LockedWakeReminder.schedule(context, id, remindAt)
                        }
                        db.setTransactionSuccessful()
                        Creation.CREATED
                    }
                }
            } finally { db.endTransaction() }
        } catch (_: RuntimeException) {
            if (submitted) Creation.UNKNOWN else Creation.FAILED
        }
        if (result == Creation.CREATED) revision.update { it + 1 }
        return result
    }

    fun list(context: Context): List<Item> = db(context).readableDatabase.rawQuery(
        "SELECT id, title, done, remindAt, notified, dueAt FROM todo ORDER BY done, id DESC LIMIT 100", null,
    ).use { rows -> buildList {
        while (rows.moveToNext()) add(Item(rows.getLong(0), rows.getString(1), rows.getInt(2) != 0,
            if (rows.isNull(3)) null else rows.getLong(3), rows.getInt(4) != 0, if (rows.isNull(5)) null else rows.getLong(5)))
    } }

    fun pending(context: Context): List<Pair<Long, Long>> = db(context).readableDatabase.rawQuery(
        "SELECT id, remindAt FROM todo WHERE done=0 AND notified=0 AND remindAt IS NOT NULL LIMIT 100", null,
    ).use { rows -> buildList { while (rows.moveToNext()) add(rows.getLong(0) to rows.getLong(1)) } }

    /** A canceled, replaced, early, or already delivered PendingIntent is inert. */
    fun claim(context: Context, id: Long, at: Long, now: Long): String? {
        if (at > now) return null
        val db = db(context).writableDatabase
        db.beginTransaction()
        val title = try {
            val args = arrayOf(id.toString(), at.toString())
            val changed = db.update("todo", ContentValues().apply { put("notified", 1) },
                "id=? AND remindAt=? AND done=0 AND notified=0", args)
            if (changed != 1) return null
            val result = DatabaseUtils.stringForQuery(db, "SELECT title FROM todo WHERE id=? AND remindAt=?", args)
            db.setTransactionSuccessful()
            result
        } finally { db.endTransaction() }
        revision.update { it + 1 }
        return title
    }

    fun setDone(context: Context, id: Long, done: Boolean): Boolean {
        val at = if (done) pending(context).firstOrNull { it.first == id }?.second else null
        val changed = db(context).writableDatabase.update("todo", ContentValues().apply {
            put("done", if (done) 1 else 0)
            if (done) { putNull("remindAt"); putNull("dueAt") } // Reopening a completed item must not resurrect an alarm.
        }, "id = ?", arrayOf(id.toString())) == 1
        if (changed) {
            if (done) LockedWakeReminder.cancel(context, id, at)
            revision.update { it + 1 }
        }
        return changed
    }

    fun clearCompleted(context: Context) {
        if (db(context).writableDatabase.delete("todo", "done = 1", null) > 0) revision.update { it + 1 }
    }
}
