// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.database

import android.content.ClipDescription
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.SystemClock
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.database.getStringOrNull
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.common.FileUtils
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ChecksumCalculator
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.UUID

/** Class providing cached, thread-safe access to the clipboard table with serialized async IO. */
@OptIn(ExperimentalCoroutinesApi::class)
class ClipboardDao private constructor(private val db: Database) {
    interface Listener {
        fun onClipInserted(position: Int)
        fun onClipsRemoved(position: Int, count: Int)
        fun onClipMoved(oldPosition: Int, newPosition: Int)
    }

    var listener: Listener? = null

    // we clean up old clips when a new clip is added, but not too frequently
    private var lastClearOldClips = 0L

    private val ioDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val ioScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val pendingIoJobs = Collections.synchronizedList(mutableListOf<Job>())

    // cache is loaded at start and never dropped
    private val cache = mutableListOf<ClipboardHistoryEntry>().apply {
        db.readableDatabase.query(
            TABLE,
            arrayOf(COLUMN_ID, COLUMN_TIMESTAMP, COLUMN_PINNED, COLUMN_TEXT, COLUMN_FILE, COLUMN_MIME_TYPE, COLUMN_SHORTCUT),
            null,
            null,
            null,
            null,
            "$COLUMN_PINNED, $COLUMN_TIMESTAMP DESC"
        ).use {
            while (it.moveToNext()) {
                add(ClipboardHistoryEntry(
                    it.getLong(0),
                    it.getLong(1),
                    it.getInt(2) != 0,
                    it.getStringOrNull(3),
                    it.getStringOrNull(4),
                    it.getStringOrNull(5)?.split('§')?.filter { it.isNotEmpty() },
                    normalizeShortcut(it.getStringOrNull(6)),
                ))
            }
        }
        sort()
    }

    private var lastAssignedId: Long = cache.maxOfOrNull { it.id } ?: 0L

    private fun enqueueIo(block: () -> Unit) {
        val job = ioScope.launch {
            runCatching { block() }.onFailure { Log.e(TAG, "ClipboardDao async IO failed", it) }
        }
        pendingIoJobs.add(job)
        job.invokeOnCompletion { pendingIoJobs.remove(job) }
    }

    fun awaitPendingIoForTest() {
        runBlocking {
            while (true) {
                val snapshot = synchronized(pendingIoJobs) { pendingIoJobs.toList() }
                if (snapshot.isEmpty()) break
                snapshot.forEach { it.join() }
            }
        }
    }

    fun addClip(timestamp: Long, pinned: Boolean, text: String) = synchronized(this) {
        clearOldClips()
        val existingIndex = cache.indexOfFirst { it.text == text && it.filename == null }
        if (existingIndex >= 0 && cache[existingIndex].timeStamp == timestamp)
            return@synchronized // nothing to do
        if (existingIndex >= 0) {
            updateTimestampAt(existingIndex, timestamp)
            return@synchronized
        }
        insertNewEntry(timestamp, pinned, text, null, null, null)
    }

    fun addClipUri(timestamp: Long, pinned: Boolean, uri: Uri, description: ClipDescription, context: Context) = synchronized(this) {
        clearOldClips()
        val (matchedMime, extension) = resolveSafeImageMimeAndExtension(description) ?: return@synchronized
        val filesDir = clipFilesDirOrNull() ?: File(context.filesDir, "clipboard").also { clipFilesDir = it }
        if (!filesDir.exists() && !filesDir.mkdirs()) return@synchronized
        val maxSizeMb = context.prefs()
            .getInt(Settings.PREF_CLIPBOARD_FILES_SIZE_LIMIT, Defaults.PREF_CLIPBOARD_FILES_SIZE_LIMIT)
            .coerceAtLeast(1)
        val maxBytes = maxSizeMb * 1_000_000L
        val tempFile = File(filesDir, ".temp_clip_${UUID.randomUUID()}")
        tempFile.delete()
        try {
            runCatching { FileUtils.copyContentUriToNewFile(uri, context, tempFile, maxBytes) }
                .onFailure {
                    tempFile.delete()
                    return@synchronized
                }
            if (!tempFile.exists() || tempFile.length() <= 0L || tempFile.length() > maxBytes) {
                tempFile.delete()
                return@synchronized
            }

            // we set the file name to the sha256 of the content to have virtually unique names and an easy way to find duplicates
            val sha256 = ChecksumCalculator.checksum(tempFile)
            val file = File(filesDir, sha256 + extension)
            val canonicalDir = filesDir.canonicalFile
            val canonicalTarget = file.canonicalFile
            if (canonicalTarget.parentFile != canonicalDir) {
                tempFile.delete()
                return@synchronized
            }

            val existingIndex = cache.indexOfFirst { it.filename == file.name }
            if (existingIndex >= 0) {
                if (cache[existingIndex].timeStamp != timestamp)
                    updateTimestampAt(existingIndex, timestamp)
                tempFile.delete()
                return@synchronized
            }
            if (!tempFile.renameTo(file)) {
                tempFile.delete()
                return@synchronized
            }
            val safeMimes = description.getMimeTypes().filter { it.startsWith("image/", ignoreCase = true) }
                .ifEmpty { listOf(matchedMime) }
            insertNewEntry(timestamp, pinned, description.label?.toString(), file.name, safeMimes, context)
        } catch (_: Exception) {
            tempFile.delete()
        }
    }

    // keep pinned and the first non-pinned, others can be deleted
    private fun deleteIfSizeExceeded(prefs: SharedPreferences) {
        val filesDir = clipFilesDirOrNull() ?: return
        val sizeLimit = prefs.getInt(Settings.PREF_CLIPBOARD_FILES_SIZE_LIMIT, Defaults.PREF_CLIPBOARD_FILES_SIZE_LIMIT) * 1000000
        var size = 0L
        var keepMin = 1
        val toRemove = mutableListOf<ClipboardHistoryEntry>()
        cache.forEach {
            if (it.filename == null) return@forEach
            val file = File(filesDir, it.filename)
            size += file.length()
            if (it.isPinned)
                return@forEach
            if (size > sizeLimit) {
                if (keepMin > 0) --keepMin
                else toRemove.add(it)
            }
        }
        delete(toRemove)
    }

    /** Enforces MAX_UNPINNED_TEXT_CLIPS = 200 for unpinned text clips while keeping unlimited pinned clips. */
    private fun evictExcessUnpinnedTextClipsLocked() {
        val unpinnedText = cache
            .filter { !it.isPinned && it.filename == null }
            .sortedWith(compareByDescending<ClipboardHistoryEntry> { it.timeStamp }.thenByDescending { it.id })
        if (unpinnedText.size <= MAX_UNPINNED_TEXT_CLIPS) return
        val toRemove = unpinnedText.drop(MAX_UNPINNED_TEXT_CLIPS)
        val removedIndicesDescending = toRemove
            .mapNotNull { entry -> cache.indexOf(entry).takeIf { it >= 0 } }
            .sortedDescending()
        delete(toRemove)
        val activeListener = listener
        if (activeListener != null) {
            removedIndicesDescending.forEach { idx ->
                activeListener.onClipsRemoved(idx, 1)
            }
        }
    }

    private fun clearConflictingShortcutLocked(shortcut: String, excludeId: Long) {
        val conflictingIds = mutableListOf<Long>()
        cache.forEach { existing ->
            if (existing.id != excludeId &&
                existing.shortcut != null &&
                existing.shortcut.equals(shortcut, ignoreCase = true)
            ) {
                existing.shortcut = null
                conflictingIds.add(existing.id)
            }
        }
        if (conflictingIds.isNotEmpty()) {
            val idsClause = conflictingIds.joinToString(",")
            enqueueIo {
                val cv = ContentValues(1).apply { putNull(COLUMN_SHORTCUT) }
                db.writableDatabase.update(TABLE, cv, "$COLUMN_ID IN ($idsClause)", null)
            }
        }
    }

    /** only public for restoring backups */
    fun insertNewEntry(
        timestamp: Long,
        pinned: Boolean,
        text: String?,
        filename: String?,
        mimeTypes: List<String>?,
        context: Context?,
        shortcut: String? = null,
    ): ClipboardHistoryEntry = synchronized(this) {
        val rowId = ++lastAssignedId
        val normalizedShortcut = normalizeShortcut(shortcut)
        if (normalizedShortcut != null) {
            clearConflictingShortcutLocked(normalizedShortcut, excludeId = rowId)
        }
        val entry = ClipboardHistoryEntry(rowId, timestamp, pinned, text, filename, mimeTypes, normalizedShortcut)
        if (filename != null && context != null)
            deleteIfSizeExceeded(context.prefs())
        cache.add(entry)
        cache.sort()
        listener?.onClipInserted(cache.indexOf(entry))

        val cv = ContentValues(7).apply {
            put(COLUMN_ID, rowId)
            put(COLUMN_TIMESTAMP, timestamp)
            put(COLUMN_PINNED, pinned)
            put(COLUMN_TEXT, text)
            put(COLUMN_FILE, filename)
            // § should be a safe separator, not allowed in mime types: https://datatracker.ietf.org/doc/html/rfc6838#section-4.2
            put(COLUMN_MIME_TYPE, mimeTypes?.joinToString("§"))
            put(COLUMN_SHORTCUT, normalizedShortcut)
        }
        enqueueIo {
            db.writableDatabase.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }

        if (!pinned && filename == null) {
            evictExcessUnpinnedTextClipsLocked()
        }
        entry
    }

    fun addManualClip(
        text: String,
        shortcut: String? = null,
        pinned: Boolean = true,
        timestamp: Long = System.currentTimeMillis(),
    ): ClipboardHistoryEntry? = synchronized(this) {
        if (text.isBlank() || !isValidOptionalShortcut(shortcut)) return@synchronized null
        insertNewEntry(
            timestamp = timestamp,
            pinned = pinned,
            text = text,
            filename = null,
            mimeTypes = null,
            context = null,
            shortcut = normalizeShortcut(shortcut),
        )
    }

    fun updateClip(id: Long, text: String, shortcut: String?): ClipboardHistoryEntry? = synchronized(this) {
        if (text.isBlank() || !isValidOptionalShortcut(shortcut)) return@synchronized null
        val entry = cache.firstOrNull { it.id == id } ?: return@synchronized null
        val normalizedShortcut = normalizeShortcut(shortcut)
        if (normalizedShortcut != null) {
            clearConflictingShortcutLocked(normalizedShortcut, excludeId = id)
        }
        entry.text = text
        entry.shortcut = normalizedShortcut
        enqueueIo {
            val cv = ContentValues(2).apply {
                put(COLUMN_TEXT, text)
                put(COLUMN_SHORTCUT, normalizedShortcut)
            }
            db.writableDatabase.update(TABLE, cv, "$COLUMN_ID = ?", arrayOf(id.toString()))
        }
        entry
    }

    fun findByShortcut(token: String): ClipboardHistoryEntry? = synchronized(this) {
        val trimmed = token.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return@synchronized null
        cache.firstOrNull { entry ->
            !entry.text.isNullOrBlank() &&
                entry.shortcut != null &&
                entry.shortcut.equals(trimmed, ignoreCase = true)
        }
    }

    private fun updateTimestampAt(index: Int, timestamp: Long) {
        val entry = cache[index]
        entry.timeStamp = timestamp
        cache.sort()
        listener?.onClipMoved(index, cache.indexOf(entry))
        val entryId = entry.id
        enqueueIo {
            val cv = ContentValues(1)
            cv.put(COLUMN_TIMESTAMP, timestamp)
            db.writableDatabase.update(TABLE, cv, "$COLUMN_ID = ?", arrayOf(entryId.toString()))
        }
    }

    fun isPinned(index: Int): Boolean = synchronized(this) {
        cache.getOrNull(index)?.isPinned ?: false
    }

    fun getAt(index: Int): ClipboardHistoryEntry? = synchronized(this) {
        cache.getOrNull(index)
    }

    fun get(id: Long): ClipboardHistoryEntry? = synchronized(this) {
        cache.firstOrNull { it.id == id }
    }

    fun getAll(): List<ClipboardHistoryEntry> = synchronized(this) {
        cache.toList()
    }

    fun count(): Int = synchronized(this) {
        cache.size
    }

    fun sort() = synchronized(this) {
        cache.sort()
    }

    fun togglePinned(id: Long) = synchronized(this) {
        val entry = cache.firstOrNull { it.id == id } ?: return@synchronized
        entry.isPinned = !entry.isPinned
        entry.timeStamp = System.currentTimeMillis()
        if (listener != null) {
            val oldPos = cache.indexOf(entry)
            cache.sort()
            val newPos = cache.indexOf(entry)
            listener?.onClipMoved(oldPos, newPos)
        } else {
            cache.sort()
        }
        val entryId = entry.id
        val pinnedValue = entry.isPinned
        val tsValue = entry.timeStamp
        enqueueIo {
            val cv = ContentValues(2)
            cv.put(COLUMN_PINNED, pinnedValue)
            cv.put(COLUMN_TIMESTAMP, tsValue)
            db.writableDatabase.update(TABLE, cv, "$COLUMN_ID = ?", arrayOf(entryId.toString()))
        }
    }

    // RecyclerView initiates this, so we don't call listener (or we'll get an IndexOutOfRangeException from RecyclerView)
    fun deleteClipAt(index: Int, deleteFileImmediately: Boolean = true): ClipboardHistoryEntry? = synchronized(this) {
        val entry = cache.getOrNull(index) ?: return@synchronized null
        if (entry.isPinned) return@synchronized null
        delete(listOf(entry), deleteFiles = deleteFileImmediately)
        entry
    }

    fun deleteClipById(
        id: Long,
        allowPinned: Boolean = false,
        deleteFileImmediately: Boolean = true,
    ): ClipboardHistoryEntry? = synchronized(this) {
        val index = cache.indexOfFirst { it.id == id }
        if (index < 0) return@synchronized null
        val entry = cache[index]
        if (entry.isPinned && !allowPinned) return@synchronized null
        delete(listOf(entry), deleteFiles = deleteFileImmediately)
        listener?.onClipsRemoved(index, 1)
        entry
    }

    fun restoreEntry(entry: ClipboardHistoryEntry): Boolean = synchronized(this) {
        val normalizedShortcut = normalizeShortcut(entry.shortcut)
        if (normalizedShortcut != null) {
            clearConflictingShortcutLocked(normalizedShortcut, excludeId = entry.id)
        }
        cache.removeAll { it.id == entry.id }
        val restored = ClipboardHistoryEntry(
            id = entry.id,
            timeStamp = entry.timeStamp,
            isPinned = entry.isPinned,
            text = entry.text,
            filename = entry.filename,
            mimeTypes = entry.mimeTypes,
            shortcut = normalizedShortcut,
        )
        if (restored.id > lastAssignedId) {
            lastAssignedId = restored.id
        }
        cache.add(restored)
        cache.sort()
        val pos = cache.indexOfFirst { it.id == restored.id }
        if (pos >= 0) {
            listener?.onClipInserted(pos)
        }
        val cv = ContentValues(7).apply {
            put(COLUMN_ID, restored.id)
            put(COLUMN_TIMESTAMP, restored.timeStamp)
            put(COLUMN_PINNED, restored.isPinned)
            put(COLUMN_TEXT, restored.text)
            put(COLUMN_FILE, restored.filename)
            put(COLUMN_MIME_TYPE, restored.mimeTypes?.joinToString("§"))
            put(COLUMN_SHORTCUT, restored.shortcut)
        }
        enqueueIo {
            db.writableDatabase.insertWithOnConflict(TABLE, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
        true
    }

    fun deleteOrphanedClipFile(filename: String?) = synchronized(this) {
        if (filename.isNullOrBlank()) return@synchronized
        if (cache.any { it.filename == filename }) return@synchronized
        val filesDir = clipFilesDirOrNull() ?: return@synchronized
        enqueueIo {
            File(filesDir, filename).delete()
        }
    }

    /** Batch-deletes unpinned clips matching [ids] from cache and schedules serialized SQLite + file deletion. */
    fun deleteEntriesByIds(ids: Set<Long>): List<ClipboardHistoryEntry> = synchronized(this) {
        if (ids.isEmpty()) return@synchronized emptyList()
        val toRemove = cache.filter { it.id in ids && !it.isPinned }
        if (toRemove.isEmpty()) return@synchronized emptyList()
        delete(toRemove)
        toRemove
    }

    private fun delete(entries: List<ClipboardHistoryEntry>, deleteFiles: Boolean = true) = synchronized(this) {
        if (entries.isEmpty()) return@synchronized
        val idSet = entries.mapTo(HashSet()) { it.id }
        cache.removeAll { it.id in idSet }
        val idsClause = idSet.joinToString(",")
        val filesToDelete = if (deleteFiles) entries.mapNotNull { it.filename } else emptyList()
        val filesDir = clipFilesDirOrNull()
        enqueueIo {
            db.writableDatabase.delete(TABLE, "$COLUMN_ID IN ($idsClause)", null)
            if (filesDir != null && filesToDelete.isNotEmpty()) {
                filesToDelete.forEach { filename -> File(filesDir, filename).delete() }
            }
        }
    }

    fun clearOldClips(now: Boolean = false) = synchronized(this) {
        if (listener != null)
            return@synchronized // never clear when clipboard is visible
        if (!now && lastClearOldClips > SystemClock.elapsedRealtime() - 5 * 1000)
            return@synchronized

        lastClearOldClips = SystemClock.elapsedRealtime()
        val retentionTime = Settings.getValues()?.mClipboardHistoryRetentionTime
            ?: Defaults.PREF_CLIPBOARD_HISTORY_RETENTION_TIME.toLong()
        if (retentionTime <= 0L || retentionTime == 121L) return@synchronized
        val minTime = System.currentTimeMillis() - retentionTime * 60 * 1000L
        val toRemove = cache.filter { it.timeStamp < minTime && !it.isPinned }
        delete(toRemove)
    }

    fun clearNonPinned() = synchronized(this) {
        val indicesToRemove = mutableListOf<Int>()
        cache.forEachIndexed { idx, clip ->
            if (!clip.isPinned)
                indicesToRemove.add(idx)
        }
        if (indicesToRemove.isEmpty())
            return@synchronized // nothing to remove
        delete(cache.filter { !it.isPinned })
        listener?.onClipsRemoved(indicesToRemove[0], indicesToRemove.size)
    }

    fun clear() = synchronized(this) {
        val prevCount = cache.size
        if (prevCount == 0) return@synchronized
        val filesToDelete = cache.mapNotNull { it.filename }
        val filesDir = clipFilesDirOrNull()
        cache.clear()
        listener?.onClipsRemoved(0, prevCount)
        enqueueIo {
            db.writableDatabase.delete(TABLE, null, null)
            if (filesDir != null) {
                filesToDelete.forEach { filename -> File(filesDir, filename).delete() }
            }
        }
    }

    fun cleanupFiles(prefs: SharedPreferences) = synchronized(this) {
        if (!prefs.getBoolean(Settings.PREF_CLIPBOARD_USE_FILES, Defaults.PREF_CLIPBOARD_USE_FILES)) {
            delete(cache.filter { it.filename != null && !it.isPinned })
            return@synchronized
        }
        val filesDir = clipFilesDirOrNull() ?: return@synchronized
        val files = filesDir.listFiles()?.toMutableList() ?: return@synchronized
        val fnames = files.mapTo(HashSet()) { it.name }
        val entries = cache.filter { it.filename != null }
        val enames = entries.mapTo(HashSet()) { it.filename }

        val filesToRemove = files.filter { it.name !in enames }
        val entriesToRemove = entries.filter { it.filename!! !in fnames }
        if (filesToRemove.isEmpty() && entriesToRemove.isEmpty()) {
            deleteIfSizeExceeded(prefs)
            return@synchronized
        }

        Log.w(TAG, "deleting ${filesToRemove.size} files and ${entriesToRemove.size} clipboard entries")
        if (filesToRemove.isNotEmpty()) {
            enqueueIo {
                filesToRemove.forEach { it.delete() }
            }
        }
        delete(entriesToRemove)

        deleteIfSizeExceeded(prefs)
    }

    companion object {
        private const val TAG = "ClipboardDao"
        const val MAX_UNPINNED_TEXT_CLIPS = 200
        const val MAX_SHORTCUT_LENGTH = 32
        private val SAFE_EXT_REGEX = Regex("^[a-z0-9]{1,8}$")

        fun isValidOptionalShortcut(raw: String?): Boolean =
            raw.isNullOrBlank() || !raw.trim().any { it.isWhitespace() }

        fun normalizeShortcut(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            if (trimmed.any { it.isWhitespace() }) return null
            return trimmed.take(MAX_SHORTCUT_LENGTH)
        }

        /**
         * Allowlists image MIME types (prefix `image/`) and derives a safe `[a-z0-9]` extension (never `".null"`).
         * Returns `null` when [description] does not declare an image MIME type.
         */
        internal fun resolveSafeImageMimeAndExtension(description: ClipDescription?): Pair<String, String>? {
            if (description == null || description.mimeTypeCount == 0) return null
            var matchedMime: String? = null
            for (i in 0 until description.mimeTypeCount) {
                val mime = description.getMimeType(i)?.trim()?.lowercase(Locale.ROOT) ?: continue
                if (mime.startsWith("image/")) {
                    matchedMime = mime
                    if (mime != "image/*") break
                }
            }
            val mime = matchedMime ?: return null
            val mappedExt = MimeTypeMap.getSingleton()
                .getExtensionFromMimeType(mime)
                ?.trim()
                ?.lowercase(Locale.ROOT)
                ?.takeIf { SAFE_EXT_REGEX.matches(it) }
            val subtypeFallback = mime.substringAfter("image/", "")
                .substringBefore('+')
                .lowercase(Locale.ROOT)
                .takeIf { SAFE_EXT_REGEX.matches(it) }
            val safeExt = mappedExt ?: subtypeFallback ?: "img"
            return mime to ".$safeExt"
        }

        private const val TABLE = "CLIPBOARD"
        // it's possible timestamp is not unique, so we use a separate ID
        // ID is generated and returned on insert, see https://sqlite.org/rowidtable.html
        private const val COLUMN_ID = "ID"
        private const val COLUMN_TIMESTAMP = "TIMESTAMP"
        private const val COLUMN_PINNED = "PINNED"
        private const val COLUMN_TEXT = "TEXT" // we could enforce unique text, but that's only necessary if we can drop the cache (later)
        private const val COLUMN_FILE = "FILE" // path relative to files dir
        private const val COLUMN_MIME_TYPE = "MIME_TYPE" // for files, actually a list of mime types according to clipboard description
        const val COLUMN_SHORTCUT = "SHORTCUT"
        const val CREATE_TABLE = """
            CREATE TABLE $TABLE (
                $COLUMN_ID INTEGER PRIMARY KEY,
                $COLUMN_TIMESTAMP INTEGER NOT NULL,
                $COLUMN_PINNED TINYINT NOT NULL,
                $COLUMN_TEXT TEXT
            )
        """

        const val ADD_FILE_COLUMN = "ALTER TABLE $TABLE ADD COLUMN $COLUMN_FILE TEXT"
        const val ADD_MIME_TYPE_COLUMN = "ALTER TABLE $TABLE ADD COLUMN $COLUMN_MIME_TYPE TEXT"
        const val ADD_SHORTCUT_COLUMN = "ALTER TABLE $TABLE ADD COLUMN $COLUMN_SHORTCUT TEXT"

        private var instance: ClipboardDao? = null
        lateinit var clipFilesDir: File
            private set

        private fun clipFilesDirOrNull(): File? =
            if (::clipFilesDir.isInitialized) clipFilesDir else null

        internal fun createForTest(db: Database): ClipboardDao = ClipboardDao(db)

        /** Returns the instance or creates a new one. Returns null if instance can't be created (e.g. no access to db due to device being locked) */
        fun getInstance(context: Context): ClipboardDao? {
            if (instance == null)
                try {
                    instance = ClipboardDao(Database.getInstance(context))
                    clipFilesDir = File(context.filesDir, "clipboard")
                    clipFilesDir.mkdirs()
                    instance?.cleanupFiles(context.prefs())
                } catch (e: Throwable) {
                    Log.e(TAG, "can't create ClipboardDao", e)
                }
            return instance
        }

        private fun ClipDescription.getMimeTypes(): List<String> {
            val types = mutableListOf<String>()
            for (i in 0..<mimeTypeCount) {
                types.add(getMimeType(i))
            }
            if (types.isEmpty())
                types.add("*/*")
            return types
        }
    }
}

class ClipboardContentProvider : FileProvider()
