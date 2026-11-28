package com.scliuxx.shurufa

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

internal data class PinyinCandidate(val text: String, val span: Int) {
    fun reading(raw: String): String = raw.take(span).trimEnd('\'')
}

internal object RimeNative {
    init { System.loadLibrary("shurufa_rime") }

    external fun open(shared: String, user: String): Boolean
    external fun lookup(input: String): Array<PinyinCandidate>?
}

internal class PinyinEngine private constructor(context: Context) {
    private val context = context.applicationContext
    private val preferences = Preferences(this.context)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val learningRevision = AtomicInteger(preferences.learningRevision)
    private val lookupRevision = AtomicInteger()
    @Volatile private var ready = false
    @Volatile private var failed = false
    private val nativeBusy = AtomicBoolean()
    private val attempt = AtomicInteger()
    private var lookupTimeout: Runnable? = null
    private var database: SQLiteDatabase? = null

    fun warmUp(onResult: (Boolean) -> Unit) {
        if (failed) { main.post { onResult(false) }; return }
        val generation = attempt.get()
        var completed = false
        val timeout = Runnable {
            if (!completed) {
                completed = true
                fail("startup timeout")
                onResult(false)
            }
        }
        main.postDelayed(timeout, STARTUP_TIMEOUT_MS)
        worker.execute {
            nativeBusy.set(true)
            val available = ensureReady()
            nativeBusy.set(false)
            main.post {
                main.removeCallbacks(timeout)
                if (!completed) {
                    completed = true
                    onResult(available && generation == attempt.get() && !failed)
                }
            }
        }
    }

    fun retry(): Boolean {
        if (nativeBusy.get()) return false
        attempt.incrementAndGet()
        failed = false
        return true
    }

    fun lookup(raw: String, learningAllowed: Boolean, onResult: (List<PinyinCandidate>?) -> Unit) {
        if (failed) { main.post { onResult(null) }; return }
        val revision = learningRevision.get()
        cancelLookup()
        val request = lookupRevision.incrementAndGet()
        val timeout = Runnable {
            if (request == lookupRevision.get()) {
                lookupRevision.incrementAndGet()
                lookupTimeout = null
                fail("candidate timeout")
                onResult(null)
            }
        }
        lookupTimeout = timeout
        main.postDelayed(timeout, if (ready) QUERY_TIMEOUT_MS else STARTUP_TIMEOUT_MS)
        worker.execute {
            if (request != lookupRevision.get()) return@execute
            nativeBusy.set(true)
            val base = if (ensureReady()) {
                runCatching { RimeNative.lookup(raw)?.distinctBy { it.text } }
                    .onFailure { fail("candidate lookup", it) }.getOrNull()
            } else {
                null
            }
            nativeBusy.set(false)
            if (base == null) fail("candidate unavailable")
            if (request != lookupRevision.get()) return@execute
            val result = if (base != null && canLearn(learningAllowed, revision)) {
                runCatching { rank(raw, base) }.onFailure { logFailure("candidate ranking", it) }.getOrDefault(base)
            } else {
                base
            }
            if (request != lookupRevision.get()) return@execute
            main.post {
                if (request == lookupRevision.get()) {
                    main.removeCallbacks(timeout)
                    lookupTimeout = null
                    onResult(if (canLearn(learningAllowed, revision)) result else base)
                }
            }
        }
    }

    fun cancelLookup() {
        lookupRevision.incrementAndGet()
        lookupTimeout?.let(main::removeCallbacks)
        lookupTimeout = null
    }

    fun recordSelection(pinyin: String, word: String) {
        if (!isLearnable(pinyin, word) || !preferences.learning) return
        val revision = learningRevision.get()
        worker.execute {
            if (canLearn(true, revision)) {
                runCatching {
                    val database = db()
                    database.execSQL(
                        "INSERT INTO frequency(pinyin, word, uses) VALUES (?, ?, 1) " +
                            "ON CONFLICT(pinyin, word) DO UPDATE SET uses = min(uses + 1, 500)",
                        arrayOf(pinyin, word),
                    )
                    // A cheap count avoids sorting the entire table on every selection.
                    val count = android.database.DatabaseUtils.queryNumEntries(database, "frequency")
                    if (count > 12000) database.execSQL(
                        "DELETE FROM frequency WHERE rowid IN " +
                            "(SELECT rowid FROM frequency ORDER BY uses DESC, rowid DESC LIMIT -1 OFFSET 12000)",
                    )
                }.onFailure { logFailure("record selection", it) }
            }
        }
    }

    fun setLearning(enabled: Boolean) {
        learningRevision.incrementAndGet()
        preferences.setLearning(enabled)
    }

    fun clearLearning(onResult: (Boolean) -> Unit) {
        val revision = learningRevision.incrementAndGet()
        var completed = false
        val timeout = Runnable {
            if (!completed) {
                completed = true
                logFailure("clear learning timeout", null)
                onResult(false)
            }
        }
        main.postDelayed(timeout, 5_000)
        worker.execute {
            val success = runCatching {
                database?.close()
                database = null
                val file = File(context.noBackupFilesDir, "learned.db")
                SQLiteDatabase.deleteDatabase(file)
                listOf("", "-journal", "-wal", "-shm").none {
                    File(file.path + it).exists()
                }
            }.onFailure { logFailure("clear learning", it) }.getOrDefault(false)
            main.post {
                main.removeCallbacks(timeout)
                if (!completed) { completed = true; onResult(success) }
            }
        }
        preferences.setLearningRevision(revision)
    }

    private fun canLearn(field: Boolean, revision: Int): Boolean =
        field && revision == learningRevision.get() && preferences.learning

    private fun ensureReady(): Boolean {
        if (failed) return false
        if (ready) return true
        val generation = attempt.get()
        ready = runCatching {
            val root = File(context.noBackupFilesDir, "rime-v1")
            val shared = File(root, "shared")
            val user = File(root, "compiled")
            if (!File(shared, ".complete").exists()) {
                val staging = File(root, "copying")
                staging.deleteRecursively()
                check(staging.mkdirs())
                copyAssets("rime", staging)
                File(staging, ".complete").createNewFile()
                if (shared.exists()) check(shared.deleteRecursively())
                check(staging.renameTo(shared))
            }
            if (!user.isDirectory) check(user.mkdirs())
            val available = RimeNative.open(shared.absolutePath, user.absolutePath)
            if (!available) user.deleteRecursively()
            available
        }.onFailure { logFailure("dictionary startup", it) }.getOrDefault(false)
        if (!ready || generation != attempt.get()) {
            failed = true
            ready = false
        }
        return ready
    }

    private fun fail(stage: String, error: Throwable? = null) {
        failed = true
        ready = false
        attempt.incrementAndGet()
        logFailure(stage, error)
    }

    private fun logFailure(stage: String, error: Throwable?) {
        // Exception messages and stack traces may include user data or filesystem paths.
        Log.w("ShurufaEngine", "$stage (${error?.javaClass?.simpleName ?: "unavailable"})")
    }

    private fun copyAssets(path: String, output: File) {
        for (name in context.assets.list(path).orEmpty()) {
            val target = File(output, name)
            val source = "$path/$name"
            if (context.assets.list(source).orEmpty().isNotEmpty()) {
                if (!target.mkdirs()) throw IOException("Cannot prepare dictionary directory")
                copyAssets(source, target)
            } else {
                context.assets.open(source).use { stream -> target.outputStream().use(stream::copyTo) }
            }
        }
    }

    private fun db(): SQLiteDatabase {
        database?.let { return it }
        return SQLiteDatabase.openOrCreateDatabase(File(context.noBackupFilesDir, "learned.db"), null).also {
            it.execSQL("PRAGMA secure_delete=ON")
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS frequency (" +
                    "pinyin TEXT NOT NULL, word TEXT NOT NULL, uses INTEGER NOT NULL, PRIMARY KEY(pinyin, word))",
            )
            database = it
        }
    }

    private fun rank(raw: String, base: List<PinyinCandidate>): List<PinyinCandidate> {
        if (base.size < 2) return base
        val readings = base.map { it.reading(raw) }.distinct()
        val placeholders = readings.joinToString(",") { "?" }
        val uses = mutableMapOf<Pair<String, String>, Int>()
        db().rawQuery(
            "SELECT pinyin, word, uses FROM frequency WHERE pinyin IN ($placeholders) AND uses>1",
            readings.toTypedArray(),
        ).use {
            while (it.moveToNext()) uses[it.getString(0) to it.getString(1)] = it.getInt(2)
        }
        return rankCandidates(raw, base, uses)
    }

    companion object {
        private const val QUERY_TIMEOUT_MS = 1_500L
        private const val STARTUP_TIMEOUT_MS = 15_000L
        @Volatile private var instance: PinyinEngine? = null

        fun get(context: Context): PinyinEngine =
            instance ?: synchronized(this) {
                instance ?: PinyinEngine(context).also { instance = it }
            }

        internal fun isLearnable(pinyin: String, word: String): Boolean {
            if (pinyin.length !in 1..24 || pinyin.any { it !in 'a'..'z' && it != '\'' }) return false
            val points = word.codePoints().toArray()
            return points.size in 1..6 && points.all {
                Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN
            }
        }

        internal fun rankCandidates(
            raw: String,
            base: List<PinyinCandidate>,
            uses: Map<Pair<String, String>, Int>,
        ): List<PinyinCandidate> {
            if (uses.isEmpty()) return base
            val bySpan = base.groupBy { it.span }.mapValues { (_, words) ->
                words.sortedByDescending { uses[it.reading(raw) to it.text] ?: 0 }.iterator()
            }
            return base.map { bySpan.getValue(it.span).next() }
        }
    }
}
