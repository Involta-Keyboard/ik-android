package ru.involta.keyboard.dictionary

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * SQLite store (ТЗ p.16 «Room / SQLite»; the app has no AndroidX, so plain SQLiteOpenHelper).
 * The file lives in noBackupFilesDir: dictionary text never goes into backups (ТЗ p.16).
 * Reads are served from an in-memory copy; writes go through to the database.
 */
class SqliteDictionaryStore(context: Context) : DictionaryStore {
    private val helper = Helper(context.applicationContext)
    private val cache = MemoryDictionaryStore()
    @Volatile override var version = 0L
        private set

    init {
        load()
    }

    private fun load() {
        val db = helper.readableDatabase
        db.rawQuery("SELECT id, canonical, language, type, pronunciation, weight, confirmations, enabled, updated FROM words", null).use { c ->
            while (c.moveToNext()) cache.upsertWord(
                LexWord(
                    id = c.getLong(0), canonical = c.getString(1), language = c.getString(2), type = WordType.of(c.getString(3)),
                    pronunciation = c.getString(4) ?: "", weight = c.getFloat(5), confirmations = c.getInt(6),
                    enabled = c.getInt(7) != 0, updatedAt = c.getLong(8),
                ),
            )
        }
        db.rawQuery("SELECT id, heard, correct, contexts, negatives, weight, mode, confirmations, undos, enabled, updated FROM rules", null).use { c ->
            while (c.moveToNext()) cache.upsertRule(
                Rule(
                    id = c.getLong(0), heard = c.getString(1), correct = c.getString(2),
                    contexts = split(c.getString(3)), negatives = split(c.getString(4)), weight = c.getFloat(5),
                    mode = RuleMode.of(c.getString(6)), confirmations = c.getInt(7), undos = c.getInt(8),
                    enabled = c.getInt(9) != 0, updatedAt = c.getLong(10),
                ),
            )
        }
        db.rawQuery("SELECT key, value FROM settings", null).use { c ->
            val m = HashMap<String, String>()
            while (c.moveToNext()) m[c.getString(0)] = c.getString(1)
            val d = DictionarySettings()
            cache.saveSettings(
                DictionarySettings(
                    globalWeight = m["globalWeight"]?.toFloatOrNull() ?: d.globalWeight,
                    dictionaryEnabled = m["dictionaryEnabled"]?.toBooleanStrictOrNull() ?: d.dictionaryEnabled,
                    learningEnabled = m["learningEnabled"]?.toBooleanStrictOrNull() ?: d.learningEnabled,
                    caseModelEnabled = m["caseModelEnabled"]?.toBooleanStrictOrNull() ?: d.caseModelEnabled,
                ),
            )
        }
        db.rawQuery("SELECT at, kind, before, after, context, model, verdict, learnable FROM journal ORDER BY at", null).use { c ->
            while (c.moveToNext()) cache.appendJournal(
                JournalEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getInt(7) != 0),
            )
        }
        version++
    }

    override fun words() = cache.words()
    override fun rules() = cache.rules()
    override fun settings() = cache.settings()
    override fun journal(limit: Int) = cache.journal(limit)

    @Synchronized override fun upsertWord(w: LexWord): LexWord {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("canonical", w.canonical); put("language", w.language); put("type", w.type.name)
            put("pronunciation", w.pronunciation); put("weight", w.weight); put("confirmations", w.confirmations)
            put("enabled", if (w.enabled) 1 else 0); put("updated", now)
        }
        val db = helper.writableDatabase
        val id = if (w.id == 0L) db.insertOrThrow("words", null, cv) else { db.update("words", cv, "id=?", arrayOf(w.id.toString())); w.id }
        version++
        return cache.upsertWord(w.copy(id = id, updatedAt = now))
    }

    @Synchronized override fun upsertRule(r: Rule): Rule {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("heard", r.heard); put("correct", r.correct); put("contexts", join(r.contexts)); put("negatives", join(r.negatives))
            put("weight", r.weight); put("mode", r.mode.name); put("confirmations", r.confirmations); put("undos", r.undos)
            put("enabled", if (r.enabled) 1 else 0); put("updated", now)
        }
        val db = helper.writableDatabase
        val id = if (r.id == 0L) db.insertOrThrow("rules", null, cv) else { db.update("rules", cv, "id=?", arrayOf(r.id.toString())); r.id }
        version++
        return cache.upsertRule(r.copy(id = id, updatedAt = now))
    }

    @Synchronized override fun deleteWord(id: Long) {
        helper.writableDatabase.delete("words", "id=?", arrayOf(id.toString()))
        cache.deleteWord(id); version++
    }

    @Synchronized override fun deleteRule(id: Long) {
        helper.writableDatabase.delete("rules", "id=?", arrayOf(id.toString()))
        cache.deleteRule(id); version++
    }

    @Synchronized override fun saveSettings(s: DictionarySettings) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for ((k, v) in listOf(
                "globalWeight" to s.globalWeight.toString(), "dictionaryEnabled" to s.dictionaryEnabled.toString(),
                "learningEnabled" to s.learningEnabled.toString(), "caseModelEnabled" to s.caseModelEnabled.toString(),
            )) {
                db.insertWithOnConflict("settings", null, ContentValues().apply { put("key", k); put("value", v) }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        cache.saveSettings(s); version++
    }

    @Synchronized override fun appendJournal(e: JournalEntry) {
        val db = helper.writableDatabase
        db.insert("journal", null, ContentValues().apply {
            put("at", e.atMs); put("kind", e.kind); put("before", e.before); put("after", e.after); put("context", e.context)
            put("model", e.model); put("verdict", e.verdict); put("learnable", if (e.learnable) 1 else 0)
        })
        db.execSQL("DELETE FROM journal WHERE id NOT IN (SELECT id FROM journal ORDER BY at DESC LIMIT ${MemoryDictionaryStore.JOURNAL_LIMIT})")
        cache.appendJournal(e)
    }

    @Synchronized override fun reset() {
        val db = helper.writableDatabase
        db.delete("words", null, null); db.delete("rules", null, null); db.delete("journal", null, null)
        cache.reset(); version++
    }

    private class Helper(context: Context) :
        SQLiteOpenHelper(context, File(context.noBackupFilesDir, DB_NAME).path, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE words (id INTEGER PRIMARY KEY AUTOINCREMENT, canonical TEXT NOT NULL, language TEXT NOT NULL, " +
                    "type TEXT NOT NULL, pronunciation TEXT NOT NULL DEFAULT '', weight REAL NOT NULL, confirmations INTEGER NOT NULL, " +
                    "enabled INTEGER NOT NULL, updated INTEGER NOT NULL)",
            )
            db.execSQL(
                "CREATE TABLE rules (id INTEGER PRIMARY KEY AUTOINCREMENT, heard TEXT NOT NULL, correct TEXT NOT NULL, " +
                    "contexts TEXT NOT NULL DEFAULT '', negatives TEXT NOT NULL DEFAULT '', weight REAL NOT NULL, mode TEXT NOT NULL, " +
                    "confirmations INTEGER NOT NULL, undos INTEGER NOT NULL, enabled INTEGER NOT NULL, updated INTEGER NOT NULL)",
            )
            db.execSQL("CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL(
                "CREATE TABLE journal (id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER NOT NULL, kind TEXT NOT NULL, before TEXT NOT NULL, " +
                    "after TEXT NOT NULL, context TEXT NOT NULL, model TEXT NOT NULL, verdict TEXT NOT NULL, learnable INTEGER NOT NULL)",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    }

    companion object {
        const val DB_NAME = "dictionary.db"
        const val DB_VERSION = 1
        private const val SEP = "\u001f"
        private fun join(l: List<String>) = l.joinToString(SEP)
        private fun split(s: String?) = s.orEmpty().split(SEP).filter { it.isNotEmpty() }
    }
}
