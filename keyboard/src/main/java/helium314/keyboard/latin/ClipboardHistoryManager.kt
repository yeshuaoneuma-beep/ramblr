// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.latin

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.RoundedBitmapDrawable
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import com.yeshua.rhemacadence.keyboard.KeyboardSensitiveFieldGuard
import com.yeshua.rhemacadence.keyboard.KeyboardSettingsController
import helium314.keyboard.compat.ClipboardManagerCompat
import helium314.keyboard.event.Event
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.common.isValidNumber
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.databinding.ClipboardSuggestionBinding
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.InputTypeUtils
import helium314.keyboard.latin.utils.Log
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.UUID

class ClipboardHistoryManager(
    private val latinIME: LatinIME,
) : ClipboardManager.OnPrimaryClipChangedListener {

    private lateinit var clipboardManager: ClipboardManager
    private var clipboardSuggestionView: View? = null
    private var clipboardDao: ClipboardDao? = null
    @Volatile
    private var tempPrimaryClip = false
    private var lastPrimaryClipTimestampMs: Long = 0L
    private var lastClipboardImageTimestampMs: Long = 0L

    // Ephemeral in-memory screenshot candidate (NEVER written to ClipboardDao).
    private var ephemeralScreenshotUri: Uri? = null
    private var ephemeralScreenshotMimeType: String = "image/png"
    private var ephemeralScreenshotTimestampMs: Long = 0L
    private var ephemeralScreenshotMediaId: Long = 0L

    // Bounded in-memory deduplication for consumed (pasted or dismissed) image/screenshot clips.
    private val consumedImageFingerprints = LinkedHashSet<String>()
    private val firstSeenImageUriTimestamps = LinkedHashMap<String, Long>()
    private var activeSuggestedImageFingerprint: String? = null
    private var activeSuggestedImageUri: Uri? = null

    // Bounded suppression set to prevent recently deleted clips from ghosting back into history or strip.
    private val deletedClipFingerprints = LinkedHashSet<String>()

    private val ephemeralIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal var mediaStoreQueryDispatcher: CoroutineDispatcher = Dispatchers.IO
    private val pendingStagingJobs = Collections.synchronizedList(mutableListOf<Job>())
    private val pendingMediaStoreQueryJobs = Collections.synchronizedList(mutableListOf<Job>())

    private val observerHandler = Handler(Looper.getMainLooper())
    private var screenshotObserver: ContentObserver? = null
    private var isScreenshotObserverRegistered = false
    @Volatile
    private var lastMediaStoreChangeTimestampMs: Long = 0L
    private var pendingScreenshotRetryAttempt: Int = 0

    private val pushLiveSuggestionRunnable = Runnable {
        pushLiveClipboardSuggestionNow()
    }
    private val imageRecheckRunnable = Runnable {
        pushLiveClipboardSuggestionNow()
    }
    private val screenshotQueryRunnable = Runnable {
        checkLatestMediaStoreScreenshot(allowPendingRetry = true)
    }

    fun onCreate() {
        sweepEphemeralPasteDir(latinIME)
        clipboardManager = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.addPrimaryClipChangedListener(this)
        clipboardDao = ClipboardDao.getInstance(latinIME)
        if (latinIME.mSettings.current.mClipboardHistoryEnabled) {
            fetchPrimaryClip()
        }
        syncScreenshotObserverState()
    }

    fun onDestroy() {
        observerHandler.removeCallbacksAndMessages(null)
        cancelPendingScreenshotRetries()
        if (::clipboardManager.isInitialized) {
            runCatching { clipboardManager.removePrimaryClipChangedListener(this) }
        }
        unregisterScreenshotObserver()
        clearEphemeralScreenshot()
        ephemeralIoScope.cancel()
        sweepEphemeralPasteDir(latinIME)
    }

    fun onWindowHidden() {
        cancelPendingScreenshotRetries()
        sweepEphemeralPasteDir(latinIME)
    }

    fun syncScreenshotObserverState() {
        if (KeyboardSettingsController.isScreenshotAutoCaptureActive(latinIME)) {
            registerScreenshotObserver()
        } else {
            unregisterScreenshotObserver()
            cancelPendingScreenshotRetries()
            clearEphemeralScreenshot()
        }
    }

    private fun cancelPendingScreenshotRetries() {
        observerHandler.removeCallbacks(screenshotQueryRunnable)
        pendingScreenshotRetryAttempt = 0
    }

    private fun registerScreenshotObserver() {
        if (isScreenshotObserverRegistered) return
        val observer = object : ContentObserver(observerHandler) {
            override fun onChange(selfChange: Boolean) {
                onScreenshotMediaChanged()
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                onScreenshotMediaChanged()
            }
        }
        runCatching {
            latinIME.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                observer,
            )
            screenshotObserver = observer
            isScreenshotObserverRegistered = true
        }.onFailure { e ->
            Log.w(TAG, "Unable to register screenshot observer", e)
            screenshotObserver = null
            isScreenshotObserverRegistered = false
        }
    }

    private fun unregisterScreenshotObserver() {
        val observer = screenshotObserver
        screenshotObserver = null
        isScreenshotObserverRegistered = false
        if (observer != null) {
            runCatching { latinIME.contentResolver.unregisterContentObserver(observer) }
        }
    }

    internal fun isScreenshotObserverActive(): Boolean = isScreenshotObserverRegistered

    internal fun onScreenshotMediaChangedForTest() {
        onScreenshotMediaChanged()
    }

    private fun onScreenshotMediaChanged() {
        lastMediaStoreChangeTimestampMs = System.currentTimeMillis()
        if (!latinIME.isInputViewShown) {
            // Do not run background MediaStore queries while the keyboard is hidden.
            return
        }
        if (!KeyboardSettingsController.isScreenshotAutoCaptureActive(latinIME)) {
            syncScreenshotObserverState()
            return
        }
        pendingScreenshotRetryAttempt = 0
        observerHandler.removeCallbacks(screenshotQueryRunnable)
        observerHandler.postDelayed(screenshotQueryRunnable, SCREENSHOT_DEBOUNCE_MS)
    }

    internal data class ScreenshotMediaCandidate(
        val uri: Uri,
        val mimeType: String,
        val timestampMs: Long,
        val mediaId: Long,
    )

    private data class ScreenshotQueryResult(
        val candidate: ScreenshotMediaCandidate? = null,
        val sawPendingRow: Boolean = false,
        val securityException: Boolean = false,
    )

    private fun checkLatestMediaStoreScreenshot(
        allowPendingRetry: Boolean = true,
        targetEditorInfo: EditorInfo? = null,
    ) {
        val currentSettings = latinIME.mSettings.current ?: return
        if (!currentSettings.mSuggestClipboardContent) return
        if (currentSettings.mIncognitoModeEnabled) return
        val activeEditor = targetEditorInfo ?: latinIME.currentInputEditorInfo
        if (KeyboardSensitiveFieldGuard.isSensitiveEditor(activeEditor)) return
        if (!latinIME.isInputViewShown) return
        if (!KeyboardSettingsController.isScreenshotAutoCaptureActive(latinIME)) {
            syncScreenshotObserverState()
            return
        }
        if (!isImageEditorAllowed(activeEditor, "image/*")) return

        val now = System.currentTimeMillis()
        val recentChange = lastMediaStoreChangeTimestampMs > 0L &&
            (now - lastMediaStoreChangeTimestampMs) <= HIDDEN_MEDIA_CHANGE_RETRY_WINDOW_MS

        val job = ephemeralIoScope.launch(mediaStoreQueryDispatcher) {
            val result = queryLatestScreenshotCandidate(now)
            observerHandler.post {
                if (result.securityException) {
                    unregisterScreenshotObserver()
                    cancelPendingScreenshotRetries()
                    return@post
                }
                val liveSettings = latinIME.mSettings.current ?: return@post
                if (!liveSettings.mSuggestClipboardContent || liveSettings.mIncognitoModeEnabled) return@post
                val liveEditor = targetEditorInfo ?: latinIME.currentInputEditorInfo
                if (KeyboardSensitiveFieldGuard.isSensitiveEditor(liveEditor)) return@post
                if (!latinIME.isInputViewShown) return@post
                if (!KeyboardSettingsController.isScreenshotAutoCaptureActive(latinIME)) {
                    syncScreenshotObserverState()
                    return@post
                }

                val candidate = result.candidate
                if (candidate != null) {
                    cancelPendingScreenshotRetries()
                    if (lastClipboardImageTimestampMs > 0L &&
                        candidate.timestampMs <= lastClipboardImageTimestampMs + CLIPBOARD_IMAGE_PRIORITY_MS
                    ) {
                        return@post
                    }
                    if (isImageConsumed(candidate.uri, candidate.timestampMs, candidate.mediaId)) {
                        return@post
                    }
                    setEphemeralScreenshotCandidate(
                        uri = candidate.uri,
                        mimeType = candidate.mimeType,
                        timestampMs = candidate.timestampMs,
                        mediaId = candidate.mediaId,
                    )
                } else if (allowPendingRetry &&
                    (result.sawPendingRow || recentChange) &&
                    pendingScreenshotRetryAttempt < MAX_PENDING_SCREENSHOT_RETRIES
                ) {
                    val delayMs = PENDING_SCREENSHOT_RETRY_DELAYS_MS[pendingScreenshotRetryAttempt]
                    pendingScreenshotRetryAttempt++
                    observerHandler.removeCallbacks(screenshotQueryRunnable)
                    observerHandler.postDelayed(screenshotQueryRunnable, delayMs)
                }
            }
        }
        pendingMediaStoreQueryJobs.add(job)
        job.invokeOnCompletion { pendingMediaStoreQueryJobs.remove(job) }
    }

    private fun queryLatestScreenshotCandidate(nowMs: Long): ScreenshotQueryResult {
        val resolver = latinIME.contentResolver
        val cutoffSeconds = (nowMs - EPHEMERAL_SCREENSHOT_TTL_MS) / 1000L
        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.MIME_TYPE)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            add(MediaStore.Images.Media.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.Images.Media.IS_PENDING)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        val timeSelection = "(${MediaStore.Images.Media.DATE_ADDED} >= ? OR ${MediaStore.Images.Media.DATE_MODIFIED} >= ?)"
        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "$timeSelection AND ${MediaStore.Images.Media.IS_PENDING} = 0"
        } else {
            timeSelection
        }
        val selectionArgs = arrayOf(cutoffSeconds.toString(), cutoffSeconds.toString())
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        return try {
            var sawPendingRow = false
            val candidate = resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                val dateAddedIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val dateModifiedIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val bucketIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                } else {
                    -1
                }
                val pathIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                }
                val pendingIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)
                } else {
                    -1
                }
                var inspected = 0
                while (cursor.moveToNext() && inspected < 10) {
                    inspected++
                    val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                    val path = if (pathIdx >= 0 && !cursor.isNull(pathIdx)) cursor.getString(pathIdx) else null
                    val bucket = if (bucketIdx >= 0 && !cursor.isNull(bucketIdx)) cursor.getString(bucketIdx) else null
                    if (!isScreenshotMediaRow(name, path, bucket)) continue

                    val isPending = if (pendingIdx >= 0 && !cursor.isNull(pendingIdx)) cursor.getInt(pendingIdx) else 0
                    val hasZeroSize = sizeIdx >= 0 && !cursor.isNull(sizeIdx) && cursor.getLong(sizeIdx) <= 0L
                    if (isPending != 0 || hasZeroSize) {
                        sawPendingRow = true
                        continue
                    }
                    if (idIdx < 0 || cursor.isNull(idIdx)) continue
                    val mediaId = cursor.getLong(idIdx)
                    val dateAddedSec = if (dateAddedIdx >= 0 && !cursor.isNull(dateAddedIdx)) cursor.getLong(dateAddedIdx) else 0L
                    val dateModifiedSec = if (dateModifiedIdx >= 0 && !cursor.isNull(dateModifiedIdx)) cursor.getLong(dateModifiedIdx) else 0L
                    val maxSec = maxOf(dateAddedSec, dateModifiedSec)
                    val rowTimestampMs = if (maxSec > 0L) maxSec * 1000L else nowMs
                    if (maxSec > 0L && (nowMs - rowTimestampMs) > EPHEMERAL_SCREENSHOT_TTL_MS) continue

                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, mediaId)
                    val mime = (if (mimeIdx >= 0 && !cursor.isNull(mimeIdx)) cursor.getString(mimeIdx) else null)
                        ?.takeIf { it.startsWith("image/", ignoreCase = true) } ?: "image/png"
                    return@use ScreenshotMediaCandidate(
                        uri = uri,
                        mimeType = mime,
                        timestampMs = rowTimestampMs,
                        mediaId = mediaId,
                    )
                }
                null
            }
            ScreenshotQueryResult(candidate = candidate, sawPendingRow = sawPendingRow)
        } catch (_: SecurityException) {
            ScreenshotQueryResult(securityException = true)
        } catch (_: Exception) {
            ScreenshotQueryResult()
        }
    }

    internal fun setEphemeralScreenshotCandidate(
        uri: Uri,
        mimeType: String = "image/png",
        timestampMs: Long = System.currentTimeMillis(),
        mediaId: Long = 0L,
    ) {
        if (isImageConsumed(uri, timestampMs, mediaId)) return
        ephemeralScreenshotUri = uri
        ephemeralScreenshotMimeType = mimeType
        ephemeralScreenshotTimestampMs = timestampMs
        ephemeralScreenshotMediaId = mediaId
        dontShowCurrentSuggestion = false
        observerHandler.removeCallbacks(pushLiveSuggestionRunnable)
        observerHandler.post(pushLiveSuggestionRunnable)
    }

    internal fun clearEphemeralScreenshot() {
        ephemeralScreenshotUri = null
        ephemeralScreenshotTimestampMs = 0L
        ephemeralScreenshotMediaId = 0L
    }

    internal fun hasEphemeralScreenshot(): Boolean = ephemeralScreenshotUri != null

    /**
     * Checks whether a fresh screenshot/image exists on the system clipboard (e.g., copied while the
     * IME was closed/backgrounded), in ephemeral screenshot state, or (when opt-in screenshot
     * auto-detection is active) in MediaStore, and surfaces the 1-tap Paste chip if allowed by
     * [editorInfo] — active even when Clipboard History persistence is OFF.
     */
    fun checkFreshClipboardImageOnInputStart(editorInfo: EditorInfo?) {
        syncScreenshotObserverState()
        val currentSettings = latinIME.mSettings.current ?: return
        if (!currentSettings.mSuggestClipboardContent) return
        if (currentSettings.mIncognitoModeEnabled) return
        if (KeyboardSensitiveFieldGuard.isSensitiveEditor(editorInfo)) return
        val now = System.currentTimeMillis()

        // 1) Check fresh primary clipboard image copied while IME was closed/backgrounded.
        val clipData = if (::clipboardManager.isInitialized) {
            runCatching { clipboardManager.primaryClip }.getOrNull()
        } else {
            null
        }
        val clipIsSensitive = ClipboardManagerCompat.getClipSensitivity(clipData?.description) == true
        val clipItem = if (!clipIsSensitive && clipData != null && clipData.itemCount > 0) clipData.getItemAt(0) else null
        val clipUri = clipItem?.uri
        if (clipData != null && clipUri != null && clipData.description?.hasMimeType("image/*") == true) {
            val mime = resolvePrimaryImageMimeType(clipData.description)
            if (isImageEditorAllowed(editorInfo, mime)) {
                val effectiveTs = resolveEffectiveImageTimestamp(clipData, clipUri)
                val fingerprint = buildImageClipFingerprint(clipUri, effectiveTs)
                if ((now - effectiveTs) <= RECENT_TIME_MILLIS &&
                    !isImageConsumed(clipUri, effectiveTs) &&
                    !isDeletedClipFingerprint(fingerprint)
                ) {
                    lastClipboardImageTimestampMs = maxOf(lastClipboardImageTimestampMs, effectiveTs)
                    dontShowCurrentSuggestion = false
                    observerHandler.removeCallbacks(pushLiveSuggestionRunnable)
                    observerHandler.post(pushLiveSuggestionRunnable)
                    return
                }
            }
        }

        // 2) Check fresh in-memory ephemeral screenshot candidate.
        val screenshotUri = ephemeralScreenshotUri
        if (screenshotUri != null && (now - ephemeralScreenshotTimestampMs) <= EPHEMERAL_SCREENSHOT_TTL_MS) {
            if (!isImageConsumed(screenshotUri, ephemeralScreenshotTimestampMs, ephemeralScreenshotMediaId) &&
                isImageEditorAllowed(editorInfo, ephemeralScreenshotMimeType)
            ) {
                dontShowCurrentSuggestion = false
                observerHandler.removeCallbacks(pushLiveSuggestionRunnable)
                observerHandler.post(pushLiveSuggestionRunnable)
                return
            }
        }

        // 3) Opt-in MediaStore detection off the main thread for screenshots captured while hidden.
        if (KeyboardSettingsController.isScreenshotAutoCaptureActive(latinIME) &&
            isImageEditorAllowed(editorInfo, "image/*")
        ) {
            pendingScreenshotRetryAttempt = 0
            checkLatestMediaStoreScreenshot(allowPendingRetry = true, targetEditorInfo = editorInfo)
        }
    }

    override fun onPrimaryClipChanged() {
        if (tempPrimaryClip) return
        val currentSettings = latinIME.mSettings.current ?: return
        if (currentSettings.mIncognitoModeEnabled) return
        val activeEditorInfo = latinIME.currentInputEditorInfo
        if (activeEditorInfo != null && KeyboardSensitiveFieldGuard.isSensitiveEditor(activeEditorInfo)) return
        val clipData = if (::clipboardManager.isInitialized) {
            runCatching { clipboardManager.primaryClip }.getOrNull()
        } else {
            null
        }
        if (ClipboardManagerCompat.getClipSensitivity(clipData?.description) == true) {
            return
        }
        if (clipData != null && isDeletedPrimaryClip(clipData)) {
            return
        }

        // Persist primary clip ONLY when history saving is enabled; ephemeral image/screenshot
        // detection stays active even when Clipboard History is OFF.
        if (currentSettings.mClipboardHistoryEnabled) {
            fetchPrimaryClip()
        }
        if (currentSettings.mSuggestClipboardContent) {
            val now = System.currentTimeMillis()
            val clipItem = if (clipData != null && clipData.itemCount > 0) clipData.getItemAt(0) else null
            val isImageClip = clipData?.description?.hasMimeType("image/*") == true && clipItem?.uri != null
            if (isImageClip) {
                val clipUri = clipItem.uri
                val effectiveTs = resolveEffectiveImageTimestamp(clipData, clipUri, now)
                val fingerprint = buildImageClipFingerprint(clipUri, effectiveTs)
                if (isImageFingerprintConsumed(fingerprint)) {
                    return
                }
                lastClipboardImageTimestampMs = effectiveTs
                clearEphemeralScreenshot()
            } else if (clipData != null && clipData.description?.hasMimeType("text/*") == true) {
                val text = clipItem?.coerceToText(latinIME)?.toString().orEmpty()
                if (text.isEmpty()) return
            }
            dontShowCurrentSuggestion = false
            lastPrimaryClipTimestampMs = now
            observerHandler.removeCallbacks(pushLiveSuggestionRunnable)
            observerHandler.post(pushLiveSuggestionRunnable)
            if (isImageClip) {
                observerHandler.removeCallbacks(imageRecheckRunnable)
                observerHandler.postDelayed(imageRecheckRunnable, IMAGE_FLUSH_RECHECK_MS)
            }
        }
    }

    private fun pushLiveClipboardSuggestionNow() {
        val currentSettings = latinIME.mSettings.current ?: return
        if (!currentSettings.mSuggestClipboardContent) return
        if (currentSettings.mIncognitoModeEnabled) return
        val activeEditorInfo = latinIME.currentInputEditorInfo
        if (activeEditorInfo != null && KeyboardSensitiveFieldGuard.isSensitiveEditor(activeEditorInfo)) return
        if (!latinIME.isInputViewShown || !latinIME.hasSuggestionStripView()) return
        if (latinIME.mInputLogic.composingLength > 0) return
        latinIME.onLiveClipboardSuggestionAvailable()
    }

    // Never persist clips flagged sensitive, or copied in incognito / sensitive editors.
    internal fun fetchPrimaryClip() {
        if (tempPrimaryClip) return // avoid updating history
        val currentSettings = latinIME.mSettings.current ?: return
        if (!currentSettings.mClipboardHistoryEnabled) return
        if (currentSettings.mIncognitoModeEnabled) return
        val activeEditorInfo = latinIME.currentInputEditorInfo
        if (activeEditorInfo != null && KeyboardSensitiveFieldGuard.isSensitiveEditor(activeEditorInfo)) return
        val clipData = clipboardManager.primaryClip ?: return
        if (clipData.itemCount == 0) return
        if (isDeletedPrimaryClip(clipData)) return
        val clipItem = clipData.getItemAt(0) ?: return
        val description = clipData.description ?: return
        if (ClipboardManagerCompat.getClipSensitivity(description) == true) return
        val timeStamp = ClipboardManagerCompat.getClipTimestamp(clipData)

        if (description.hasMimeType("text/*")) {
            val content = clipItem.coerceToText(latinIME)
            if (TextUtils.isEmpty(content)) return
            clipboardDao?.addClip(timeStamp, false, content.toString())
        } else if (maySaveFromUri(clipItem.uri, description, latinIME)) {
            clipboardDao?.addClipUri(timeStamp, false, clipItem.uri, description, latinIME)
        }
    }

    fun getPrimaryClipIfText(): String? {
        if (tempPrimaryClip) return null // avoid updating history
        val clipData = clipboardManager.primaryClip ?: return null
        if (clipData.itemCount == 0) return null
        val clipItem = clipData.getItemAt(0) ?: return null
        return if (clipData.description?.hasMimeType("text/*") == true)
            clipItem.coerceToText(latinIME).toString().takeIf { it.isNotEmpty() }
        else null
    }

    // fallback method because in some apps there is no supported mime type and commitContend does nothing,
    // but KeyEvent.KEYCODE_PASTE for pasting from primary clip works fine
    // (actually we do change the primary clip, but (try to) revert immediately)
    fun pasteWithoutChangingClips(content: InputContentInfoCompat) {
        Log.d(TAG, "trying fallback pasting with system clipboard")
        val primaryClip = clipboardManager.primaryClip
        val primaryClipIsSensitive = ClipboardManagerCompat.getClipSensitivity(primaryClip?.description) == true
        val tempClip = ClipData(content.description, ClipData.Item(content.contentUri))
        tempPrimaryClip = true
        clipboardManager.setPrimaryClip(tempClip)
        latinIME.onEvent(Event.createSoftwareKeypressEvent(KeyCode.CLIPBOARD_PASTE, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        if (primaryClip == null) {
            tempPrimaryClip = false
            return
        }
        // Keep tempPrimaryClip = true across the delayed restore so self-restore never re-triggers
        // onPrimaryClipChanged(), and never restore a sensitive clip back into history.
        ephemeralIoScope.launch {
            try {
                delay(500)
                if (primaryClipIsSensitive) {
                    runCatching { ClipboardManagerCompat.clearPrimaryClip(clipboardManager) }
                    return@launch
                }
                try {
                    clipboardManager.setPrimaryClip(primaryClip)
                } catch (e: Exception) {
                    Log.i(TAG, "could not go back to old primary clip", e)
                    val clip = clipboardDao?.getAll()?.firstOrNull { it.timeStamp == ClipboardManagerCompat.getClipTimestamp(primaryClip) }
                    if (clip?.filename != null)
                        clipboardManager.setPrimaryClip(ClipData(
                            ClipDescription(clip.text, clip.mimeTypes?.toTypedArray()),
                            ClipData.Item(clip.getContentUri(latinIME))
                        ))
                    else if (clip != null)
                        clipboardManager.setPrimaryClip(ClipData(
                            ClipDescription("", arrayOf("text/*")),
                            ClipData.Item(clip.text)
                        ))
                }
            } finally {
                tempPrimaryClip = false
            }
        }
    }

    fun toggleClipPinned(id: Long) {
        clipboardDao?.togglePinned(id)
    }

    fun clearHistory() {
        val unpinned = clipboardDao?.getAll()?.filter { !it.isPinned }.orEmpty()
        clipboardDao?.clearNonPinned()
        suppressAndClearMatchingPrimaryClip(unpinned, forceClearPrimaryClip = true)
        removeClipboardSuggestion()
    }

    fun canRemove(index: Int) = clipboardDao?.isPinned(index) == false

    fun removeEntry(index: Int) {
        if (!canRemove(index)) return
        val removed = clipboardDao?.deleteClipAt(index) ?: return
        suppressAndClearMatchingPrimaryClip(listOf(removed), forceClearPrimaryClip = false)
    }

    fun removeEntryForUndo(index: Int): ClipboardHistoryEntry? {
        if (!canRemove(index)) return null
        val removed = clipboardDao?.deleteClipAt(index, deleteFileImmediately = false) ?: return null
        suppressAndClearMatchingPrimaryClip(listOf(removed), forceClearPrimaryClip = false)
        return removed
    }

    fun restoreDeletedEntry(entry: ClipboardHistoryEntry): Boolean {
        val restored = clipboardDao?.restoreEntry(entry) ?: false
        if (restored) {
            clearDeletedSuppressionForRestoredEntry(entry)
        }
        return restored
    }

    fun finalizeDeletedEntry(entry: ClipboardHistoryEntry) {
        clipboardDao?.deleteOrphanedClipFile(entry.filename)
    }

    fun resolveShortcutExpansion(typedToken: String?, editorInfo: EditorInfo?): ClipboardHistoryEntry? {
        val currentSettings = latinIME.mSettings.current ?: return null
        if (currentSettings.mIncognitoModeEnabled) return null
        if (KeyboardSensitiveFieldGuard.isSensitiveEditor(editorInfo)) return null
        if (typedToken.isNullOrBlank() || typedToken.any { it.isWhitespace() }) return null
        return clipboardDao?.findByShortcut(typedToken)
    }

    private fun clearDeletedSuppressionForRestoredEntry(entry: ClipboardHistoryEntry) {
        val text = entry.text
        synchronized(deletedClipFingerprints) {
            if (!text.isNullOrEmpty()) {
                val exact = "text:$text"
                val prefix = "text:$text|"
                deletedClipFingerprints.removeAll { it == exact || it.startsWith(prefix) }
            }
        }
    }

    /**
     * Batch-deletes all unpinned entries matching [ids], suppresses active system clipboard
     * ghosting if any deleted item matches `clipboardManager.primaryClip`, and returns the number
     * of entries deleted.
     */
    fun removeEntriesByIds(ids: Set<Long>): Int {
        if (ids.isEmpty()) return 0
        val removed = clipboardDao?.deleteEntriesByIds(ids) ?: emptyList()
        if (removed.isNotEmpty()) {
            suppressAndClearMatchingPrimaryClip(removed, forceClearPrimaryClip = false)
        }
        return removed.size
    }

    private fun suppressAndClearMatchingPrimaryClip(
        removedEntries: List<ClipboardHistoryEntry>,
        forceClearPrimaryClip: Boolean,
    ) {
        if (!::clipboardManager.isInitialized) {
            if (forceClearPrimaryClip) dismissCurrentClipboardSuggestion()
            return
        }
        val primaryClip = runCatching { clipboardManager.primaryClip }.getOrNull()
        var matchedPrimary = forceClearPrimaryClip

        if (primaryClip != null && primaryClip.itemCount > 0) {
            val item = primaryClip.getItemAt(0)
            val desc = primaryClip.description
            val osTs = ClipboardManagerCompat.getClipTimestampOrZero(primaryClip)
            val isText = desc?.hasMimeType("text/*") == true
            val primaryText = if (isText) item?.coerceToText(latinIME)?.toString() else null
            val primaryUri = item?.uri

            for (entry in removedEntries) {
                val textMatches = isText && !primaryText.isNullOrEmpty() && entry.filename == null && entry.text == primaryText
                val tsMatches = osTs > 0L && entry.timeStamp == osTs
                val uriMatches = primaryUri != null && entry.filename != null &&
                    (tsMatches || desc?.hasMimeType("image/*") == true && entry.timeStamp == resolveEffectiveImageTimestamp(primaryClip, primaryUri))
                if (textMatches || tsMatches || uriMatches) {
                    matchedPrimary = true
                    break
                }
            }

            if (matchedPrimary) {
                if (isText && !primaryText.isNullOrEmpty()) {
                    recordDeletedClipFingerprint(buildDeletedTextFingerprint(primaryText, osTs))
                }
                if (primaryUri != null) {
                    val imgTs = resolveEffectiveImageTimestamp(primaryClip, primaryUri)
                    val imgFp = buildImageClipFingerprint(primaryUri, imgTs)
                    recordDeletedClipFingerprint(imgFp)
                    recordConsumedImageFingerprint(imgFp)
                }
            }
        }

        if (matchedPrimary) {
            tempPrimaryClip = true
            try {
                runCatching { ClipboardManagerCompat.clearPrimaryClip(clipboardManager) }
            } finally {
                tempPrimaryClip = false
            }
            dismissCurrentClipboardSuggestion()
            removeClipboardSuggestion()
        }
    }

    private fun buildDeletedTextFingerprint(text: String, osTimestamp: Long): String =
        if (osTimestamp > 0L) "text:$text|$osTimestamp" else "text:$text"

    private fun isDeletedPrimaryClip(clipData: ClipData): Boolean {
        if (clipData.itemCount == 0) return false
        val item = clipData.getItemAt(0) ?: return false
        val desc = clipData.description ?: return false
        val osTs = ClipboardManagerCompat.getClipTimestampOrZero(clipData)
        if (desc.hasMimeType("text/*")) {
            val text = item.coerceToText(latinIME)?.toString().orEmpty()
            if (text.isEmpty()) return true
            val exactFp = buildDeletedTextFingerprint(text, osTs)
            if (isDeletedClipFingerprint(exactFp)) return true
            if (osTs == 0L && isDeletedClipFingerprint("text:$text")) return true
        }
        val uri = item.uri
        if (uri != null) {
            val imgTs = resolveEffectiveImageTimestamp(clipData, uri)
            if (isDeletedClipFingerprint(buildImageClipFingerprint(uri, imgTs))) return true
        }
        return false
    }

    private fun recordDeletedClipFingerprint(fingerprint: String) {
        synchronized(deletedClipFingerprints) {
            deletedClipFingerprints.remove(fingerprint)
            deletedClipFingerprints.add(fingerprint)
            while (deletedClipFingerprints.size > MAX_FINGERPRINT_HISTORY) {
                val oldest = deletedClipFingerprints.firstOrNull() ?: break
                deletedClipFingerprints.remove(oldest)
            }
        }
    }

    private fun isDeletedClipFingerprint(fingerprint: String): Boolean =
        synchronized(deletedClipFingerprints) { fingerprint in deletedClipFingerprints }

    private fun recordConsumedImageFingerprint(fingerprint: String) {
        synchronized(consumedImageFingerprints) {
            consumedImageFingerprints.remove(fingerprint)
            consumedImageFingerprints.add(fingerprint)
            while (consumedImageFingerprints.size > MAX_FINGERPRINT_HISTORY) {
                val oldest = consumedImageFingerprints.firstOrNull() ?: break
                consumedImageFingerprints.remove(oldest)
            }
        }
    }

    internal fun isImageFingerprintConsumed(fingerprint: String): Boolean =
        synchronized(consumedImageFingerprints) { fingerprint in consumedImageFingerprints }

    private fun recordConsumedImageKeys(
        uri: Uri?,
        timestampMs: Long,
        mediaId: Long = 0L,
        extraFingerprint: String? = null,
    ) {
        if (extraFingerprint != null) {
            recordConsumedImageFingerprint(extraFingerprint)
        }
        if (uri != null) {
            if (timestampMs > 0L) {
                recordConsumedImageFingerprint(buildImageClipFingerprint(uri, timestampMs))
            }
            recordConsumedImageFingerprint(buildCanonicalUriKey(uri))
        }
        if (mediaId > 0L) {
            recordConsumedImageFingerprint(buildMediaIdKey(mediaId))
        }
    }

    private fun isImageConsumed(uri: Uri, timestampMs: Long, mediaId: Long = 0L): Boolean {
        if (isImageFingerprintConsumed(buildImageClipFingerprint(uri, timestampMs))) return true
        if (isImageFingerprintConsumed(buildCanonicalUriKey(uri))) return true
        if (mediaId > 0L && isImageFingerprintConsumed(buildMediaIdKey(mediaId))) return true
        return false
    }

    fun sortHistoryEntries() {
        clipboardDao?.sort()
    }

    // We do not want to update history while user is visualizing it, so we check retention only
    // when history is about to be shown
    fun prepareClipboardHistory() = clipboardDao?.clearOldClips(true)

    fun getHistorySize() = clipboardDao?.count() ?: 0

    fun getHistoryEntry(position: Int) = clipboardDao?.getAt(position)

    fun getHistoryEntryContent(id: Long) = clipboardDao?.get(id)

    fun setHistoryChangeListener(listener: ClipboardDao.Listener?) {
        clipboardDao?.listener = listener
    }

    internal fun isClipSensitive(inputType: Int): Boolean {
        val description = if (::clipboardManager.isInitialized) {
            runCatching { clipboardManager.primaryClip?.description }.getOrNull()
        } else {
            null
        }
        if (ClipboardManagerCompat.getClipSensitivity(description) == true) return true
        return InputTypeUtils.isAnyPasswordInputType(inputType)
    }

    fun getClipboardSuggestionView(editorInfo: EditorInfo?, parent: ViewGroup?): View? {
        clipboardSuggestionView = null
        activeSuggestedImageFingerprint = null
        activeSuggestedImageUri = null

        val currentSettings = latinIME.mSettings.current ?: return null
        if (!currentSettings.mSuggestClipboardContent) return null
        if (currentSettings.mIncognitoModeEnabled) return null
        if (KeyboardSensitiveFieldGuard.isSensitiveEditor(editorInfo)) return null
        if (dontShowCurrentSuggestion) return null
        if (parent == null) return null

        val inputType = editorInfo?.inputType ?: InputType.TYPE_NULL
        val now = System.currentTimeMillis()

        // Evaluate active primary clip first, then fall back to ephemeral MediaStore screenshot if fresh.
        val rawClipData = if (::clipboardManager.isInitialized) {
            runCatching { clipboardManager.primaryClip }.getOrNull()
        } else {
            null
        }
        // Suppress sensitive clips from suggestion pills completely (never reveal secret length or 1-tap paste into normal fields).
        val clipData = if (ClipboardManagerCompat.getClipSensitivity(rawClipData?.description) == true) {
            null
        } else {
            rawClipData
        }
        val clipItem = if (clipData != null && clipData.itemCount > 0) clipData.getItemAt(0) else null
        val clipUri = clipItem?.uri
        val isClipImage = clipData != null && clipUri != null && clipData.description?.hasMimeType("image/*") == true
        val clipTimestamp = when {
            clipData == null -> 0L
            isClipImage -> resolveEffectiveImageTimestamp(clipData, clipUri)
            else -> resolveEffectiveClipTimestamp(clipData)
        }
        val isClipRecent = clipData != null && clipItem != null &&
            !isDeletedPrimaryClip(clipData) &&
            (now - clipTimestamp) <= RECENT_TIME_MILLIS

        val clipImageFingerprint = if (isClipImage) {
            buildImageClipFingerprint(clipUri, clipTimestamp)
        } else {
            null
        }
        val clipHasImage = isClipRecent && isClipImage &&
            clipImageFingerprint != null &&
            !isImageConsumed(clipUri, clipTimestamp)
        val clipHasText = isClipRecent && clipData.description?.hasMimeType("text/*") == true

        val screenshotUri = ephemeralScreenshotUri
        val screenshotFingerprint = screenshotUri?.let {
            buildImageClipFingerprint(it, ephemeralScreenshotTimestampMs)
        }
        val hasFreshEphemeralScreenshot = screenshotUri != null &&
            screenshotFingerprint != null &&
            !isImageConsumed(screenshotUri, ephemeralScreenshotTimestampMs, ephemeralScreenshotMediaId) &&
            (now - ephemeralScreenshotTimestampMs) <= EPHEMERAL_SCREENSHOT_TTL_MS &&
            (!clipHasImage || ephemeralScreenshotTimestampMs > clipTimestamp)

        val useEphemeralScreenshot = hasFreshEphemeralScreenshot &&
            (!isClipRecent || (!clipHasText && !clipHasImage) || ephemeralScreenshotTimestampMs >= clipTimestamp)

        val useImage = useEphemeralScreenshot || clipHasImage
        val useText = !useImage && clipHasText

        if (!useImage && !useText) return null

        val imageUri: Uri? = if (useEphemeralScreenshot) screenshotUri else clipUri
        val imageMimeType: String = if (useEphemeralScreenshot) {
            ephemeralScreenshotMimeType
        } else {
            resolvePrimaryImageMimeType(clipData?.description)
        }
        val imageDescription: ClipDescription? = if (useEphemeralScreenshot) {
            ClipDescription("screenshot", arrayOf(imageMimeType))
        } else {
            clipData?.description
        }
        val imageFingerprint: String? = if (useEphemeralScreenshot) screenshotFingerprint else clipImageFingerprint

        val textContent: CharSequence? = if (useText) {
            clipItem.coerceToText(latinIME)
        } else {
            null
        }
        if (useText) {
            if (TextUtils.isEmpty(textContent)) return null
            if (InputTypeUtils.isNumberInputType(inputType) && !textContent!!.isValidNumber()) return null
        } else if (useImage) {
            // Strict double-gate: fail-closed sensitive field guard + explicit image/* MIME acceptance.
            if (InputTypeUtils.isNumberInputType(inputType)) return null
            if (imageUri == null || imageFingerprint == null) return null
            if (!isImageEditorAllowed(editorInfo, imageMimeType)) return null
            activeSuggestedImageFingerprint = imageFingerprint
            activeSuggestedImageUri = imageUri
        }

        val binding = ClipboardSuggestionBinding.inflate(LayoutInflater.from(latinIME), parent, false)
        val textView = binding.clipboardSuggestionText
        val clipIcon = KeyboardIconsSet.instance.getIconDrawable(ToolbarKey.PASTE.name.lowercase())?.mutate()
        val iconSize = (18f * latinIME.resources.displayMetrics.density).toInt().coerceAtLeast(16)
        clipIcon?.setBounds(0, 0, iconSize, iconSize)
        textView.setCompoundDrawablesRelative(clipIcon, null, null, null)

        if (useText && textContent != null) {
            val trimmed = textContent.toString().trim()
            if (trimmed.isEmpty()) return null
            val shortenedContent = trimmed.take(200) // for display only
            KeyboardTypeface.applyToTextView(textView)
            textView.text = if (isClipSensitive(inputType)) SENSITIVE_CLIP_MASK else shortenedContent
        }

        val onClickListener = View.OnClickListener {
            dontShowCurrentSuggestion = true
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
            if (useText && textContent != null) {
                latinIME.onTextInput(textContent.toString())
                binding.root.isGone = true
                latinIME.removeExternalSuggestions()
            } else if (useImage && imageUri != null && imageFingerprint != null) {
                // Immediate discard of chip & in-memory state + consume fingerprint, URI, and media ID so it never re-pops.
                val mediaIdToConsume = if (useEphemeralScreenshot) ephemeralScreenshotMediaId else 0L
                val tsToConsume = if (useEphemeralScreenshot) ephemeralScreenshotTimestampMs else clipTimestamp
                recordConsumedImageKeys(
                    uri = imageUri,
                    timestampMs = tsToConsume,
                    mediaId = mediaIdToConsume,
                    extraFingerprint = imageFingerprint,
                )
                activeSuggestedImageFingerprint = null
                activeSuggestedImageUri = null
                clearEphemeralScreenshot()
                binding.root.isGone = true
                dismissCurrentClipboardSuggestion()
                latinIME.removeExternalSuggestions()

                // Privacy-first staging ONLY on tap (never passively on detection).
                stageAndCommitEphemeralImageOnTap(
                    sourceUri = imageUri,
                    mimeType = imageMimeType,
                    description = imageDescription ?: ClipDescription("screenshot", arrayOf(imageMimeType)),
                    targetEditorInfo = editorInfo,
                )
            }
        }
        textView.setOnClickListener(onClickListener)

        if (useImage && imageUri != null) {
            val thumbSizePx = (48f * latinIME.resources.displayMetrics.density).toInt().coerceAtLeast(48)
            val thumbnail = decodeRoundedThumbnail(imageUri, thumbSizePx)
            val imageView = binding.clipboardSuggestionImage
            if (thumbnail != null) {
                imageView.isVisible = true
                imageView.setImageDrawable(thumbnail)
                textView.setCompoundDrawablesRelative(null, null, null, null)
                textView.setPadding(0, textView.paddingTop, textView.paddingEnd, textView.paddingBottom)
                imageView.setOnClickListener(onClickListener)
            } else {
                // Graceful fallback: keep clipboard icon + "Paste" even when thumbnail decoding fails.
                imageView.isGone = true
                textView.setCompoundDrawablesRelative(clipIcon, null, null, null)
            }
            KeyboardTypeface.applyToTextView(textView)
            textView.text = latinIME.getString(R.string.kb_paste_label)
        }

        val closeButton = binding.clipboardSuggestionClose
        closeButton.isGone = true

        val colors = latinIME.mSettings.current.mColors
        textView.setTextColor(colors.get(ColorType.KEY_TEXT))
        clipIcon?.let { colors.setColor(it, ColorType.CLIPBOARD_SUGGESTION_ICON) }
        colors.setColor(closeButton, ColorType.REMOVE_SUGGESTION_ICON)
        colors.setBackground(binding.root, ColorType.CLIPBOARD_SUGGESTION_BACKGROUND)

        clipboardSuggestionView = binding.root
        return clipboardSuggestionView
    }

    private fun stageAndCommitEphemeralImageOnTap(
        sourceUri: Uri,
        mimeType: String,
        description: ClipDescription,
        targetEditorInfo: EditorInfo?,
    ) {
        if (targetEditorInfo == null) return
        val job = ephemeralIoScope.launch {
            val staged = copyImageToEphemeralCache(sourceUri, mimeType) ?: return@launch
            val (stagedFile, sha256) = staged
            recordConsumedImageFingerprint("hash:$sha256")

            val contentUri = runCatching {
                FileProvider.getUriForFile(
                    latinIME,
                    "${latinIME.packageName}.keyboard.clipboard",
                    stagedFile,
                )
            }.getOrNull()

            if (contentUri == null) {
                stagedFile.delete()
                return@launch
            }

            observerHandler.post {
                val ic = latinIME.currentInputConnection
                val committed = if (ic != null) {
                    runCatching { latinIME.mInputLogic.finishComposingTextForExternalEdit() }
                    runCatching {
                        InputConnectionCompat.commitContent(
                            ic,
                            targetEditorInfo,
                            InputContentInfoCompat(contentUri, description, null),
                            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                            null,
                        )
                    }.getOrDefault(false)
                } else {
                    false
                }
                if (!committed) {
                    runCatching { stagedFile.delete() }
                }
            }

            // Schedule cleanup on Dispatchers.IO after ~12s (not tracked in awaitEphemeralStagingForTest).
            ephemeralIoScope.launch {
                delay(EPHEMERAL_CLEANUP_DELAY_MS)
                runCatching { stagedFile.delete() }
            }
        }
        pendingStagingJobs.add(job)
        job.invokeOnCompletion { pendingStagingJobs.remove(job) }
    }

    internal fun copyImageToEphemeralCache(sourceUri: Uri, mimeType: String): Pair<File, String>? {
        val normalizedMime = mimeType.trim().lowercase(Locale.ROOT)
        if (!normalizedMime.startsWith("image/")) return null
        val dir = ephemeralPasteDir(latinIME)
        if (!dir.exists() && !dir.mkdirs()) return null
        val ext = MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(normalizedMime)
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf { SAFE_EPHEMERAL_EXT_REGEX.matches(it) }
            ?: "png"
        val tempFile = File(dir, "ephemeral_${System.currentTimeMillis()}_${UUID.randomUUID()}.$ext")
        val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        val canonicalTarget = runCatching { tempFile.canonicalFile }.getOrNull() ?: return null
        if (canonicalTarget.parentFile != canonicalDir) return null
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            val opened = latinIME.contentResolver.openInputStream(sourceUri) ?: return null
            opened.use { input ->
                FileOutputStream(canonicalTarget).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes > MAX_EPHEMERAL_IMAGE_BYTES) {
                            canonicalTarget.delete()
                            return null
                        }
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (totalBytes <= 0L) {
                canonicalTarget.delete()
                return null
            }
            val hexHash = digest.digest().joinToString("") { "%02x".format(it) }
            canonicalTarget to hexHash
        } catch (e: Exception) {
            Log.w(TAG, "Failed staging ephemeral screenshot on tap", e)
            canonicalTarget.delete()
            null
        }
    }

    internal fun awaitEphemeralStagingForTest() {
        runBlocking {
            while (true) {
                val snapshot = synchronized(pendingStagingJobs) { pendingStagingJobs.toList() }
                if (snapshot.isEmpty()) break
                snapshot.forEach { it.join() }
            }
        }
    }

    internal fun awaitMediaStoreQueryForTest() {
        runBlocking {
            while (true) {
                val snapshot = synchronized(pendingMediaStoreQueryJobs) { pendingMediaStoreQueryJobs.toList() }
                if (snapshot.isEmpty()) break
                snapshot.forEach { it.join() }
            }
        }
    }

    internal fun resolveEffectiveClipTimestamp(clipData: ClipData): Long {
        val osTs = ClipboardManagerCompat.getClipTimestampOrZero(clipData)
        val now = System.currentTimeMillis()
        if (lastPrimaryClipTimestampMs > 0L && (now - lastPrimaryClipTimestampMs) < RECENT_TIME_MILLIS) {
            return maxOf(osTs, lastPrimaryClipTimestampMs)
        }
        if (osTs > 0L) return osTs
        if (lastPrimaryClipTimestampMs > 0L) return lastPrimaryClipTimestampMs
        return now
    }

    private fun resolveEffectiveImageTimestamp(
        clipData: ClipData,
        uri: Uri,
        fallbackNowMs: Long = System.currentTimeMillis(),
    ): Long {
        val osTs = ClipboardManagerCompat.getClipTimestampOrZero(clipData)
        if (osTs >= MIN_VALID_EPOCH_MS) {
            if (lastPrimaryClipTimestampMs > 0L && (fallbackNowMs - lastPrimaryClipTimestampMs) < RECENT_TIME_MILLIS) {
                return maxOf(osTs, lastPrimaryClipTimestampMs)
            }
            return osTs
        }
        // OS or OEM clipboard returned 0 or non-epoch uptime timestamp: anchor to first-seen wall time
        // so recency checks succeed and repeated focuses share a stable deduplication fingerprint.
        val key = "${uri}|$osTs"
        synchronized(firstSeenImageUriTimestamps) {
            firstSeenImageUriTimestamps[key]?.let { return it }
            firstSeenImageUriTimestamps[key] = fallbackNowMs
            while (firstSeenImageUriTimestamps.size > MAX_FINGERPRINT_HISTORY) {
                val oldestKey = firstSeenImageUriTimestamps.keys.firstOrNull() ?: break
                firstSeenImageUriTimestamps.remove(oldestKey)
            }
            return fallbackNowMs
        }
    }

    private fun decodeRoundedThumbnail(uri: Uri, targetPx: Int): RoundedBitmapDrawable? = try {
        val resolver = latinIME.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        var sampleSize = 1
        while ((bounds.outWidth / sampleSize) > targetPx * 2 || (bounds.outHeight / sampleSize) > targetPx * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        } ?: return null
        RoundedBitmapDrawableFactory.create(latinIME.resources, bitmap).apply {
            cornerRadius = 6f * latinIME.resources.displayMetrics.density
            setAntiAlias(true)
        }
    } catch (e: Exception) {
        Log.w(TAG, "error decoding ephemeral clipboard thumbnail", e)
        null
    }

    fun dismissCurrentClipboardSuggestion() {
        dontShowCurrentSuggestion = true
        val activeUri = activeSuggestedImageUri
        val activeFp = activeSuggestedImageFingerprint
        if (activeUri != null || activeFp != null) {
            recordConsumedImageKeys(
                uri = activeUri,
                timestampMs = 0L,
                extraFingerprint = activeFp,
            )
        }
        activeSuggestedImageFingerprint = null
        activeSuggestedImageUri = null
        ephemeralScreenshotUri?.let { uri ->
            recordConsumedImageKeys(
                uri = uri,
                timestampMs = ephemeralScreenshotTimestampMs,
                mediaId = ephemeralScreenshotMediaId,
            )
        }
        clearEphemeralScreenshot()
        clipboardSuggestionView?.isGone = true
    }

    private fun removeClipboardSuggestion() {
        dontShowCurrentSuggestion = true
        clearEphemeralScreenshot()
        val csv = clipboardSuggestionView ?: return
        if (csv.parent != null && !csv.isGone) {
            latinIME.removeExternalSuggestions()
        }
        csv.isGone = true
    }

    companion object {
        private val TAG = "ClipboardHistoryManager"

        // avoid showing the current suggestion because it has been dismissed or pasted
        private var dontShowCurrentSuggestion: Boolean = false

        const val RECENT_TIME_MILLIS = 3 * 60 * 1000L // 3 minutes (for clipboard suggestions)
        const val EPHEMERAL_SCREENSHOT_TTL_MS = 30_000L
        const val EPHEMERAL_PASTE_DIR = "ephemeral_paste"
        const val MAX_EPHEMERAL_IMAGE_BYTES = 12L * 1024L * 1024L // 12 MB
        private const val EPHEMERAL_CLEANUP_DELAY_MS = 12_000L
        private const val CLIPBOARD_IMAGE_PRIORITY_MS = 5_000L
        private const val SCREENSHOT_DEBOUNCE_MS = 250L
        private const val HIDDEN_MEDIA_CHANGE_RETRY_WINDOW_MS = 3_000L
        internal const val MAX_PENDING_SCREENSHOT_RETRIES = 2
        private val PENDING_SCREENSHOT_RETRY_DELAYS_MS = longArrayOf(600L, 1200L)
        private const val IMAGE_FLUSH_RECHECK_MS = 350L
        private const val MAX_FINGERPRINT_HISTORY = 64
        private const val MIN_VALID_EPOCH_MS = 1_577_836_800_000L // 2020-01-01T00:00:00Z
        private const val SENSITIVE_CLIP_MASK = "••••••"
        private val SAFE_EPHEMERAL_EXT_REGEX = Regex("^[a-z0-9]{1,8}$")

        internal fun resetSuggestionDismissedForTest() {
            dontShowCurrentSuggestion = false
        }

        internal fun buildImageClipFingerprint(uri: Uri, effectiveTimestamp: Long): String =
            "${uri}|$effectiveTimestamp"

        internal fun buildCanonicalUriKey(uri: Uri): String =
            "uri:${uri.toString().substringBefore('?')}"

        internal fun buildMediaIdKey(mediaId: Long): String =
            "media:$mediaId"

        internal fun isScreenshotMediaRow(
            displayName: String?,
            relativePathOrData: String?,
            bucketDisplayName: String?,
        ): Boolean {
            val name = displayName.orEmpty()
            val path = relativePathOrData.orEmpty().replace('\\', '/')
            val bucket = bucketDisplayName.orEmpty()
            return path.contains("DCIM/Screenshots", ignoreCase = true) ||
                path.contains("Pictures/Screenshots", ignoreCase = true) ||
                name.contains("screenshot", ignoreCase = true) ||
                path.contains("screenshot", ignoreCase = true) ||
                bucket.contains("screenshot", ignoreCase = true)
        }

        internal fun resolvePrimaryImageMimeType(description: ClipDescription?): String {
            if (description != null) {
                for (i in 0 until description.mimeTypeCount) {
                    val mime = description.getMimeType(i)
                    if (mime.startsWith("image/", ignoreCase = true) && mime != "image/*") {
                        return mime
                    }
                }
            }
            return "image/png"
        }

        /**
         * Strict double-gate for ephemeral screenshot/image chips:
         * 1) Must NOT be a sensitive field (password, PIN, OTP/2FA, CVV, incognito/no-learning, or null), AND
         * 2) [EditorInfoCompat.getContentMimeTypes] must explicitly accept wildcard or matching image MIME types.
         */
        @JvmStatic
        fun isImageEditorAllowed(editorInfo: EditorInfo?, clipMimeType: String?): Boolean {
            if (KeyboardSensitiveFieldGuard.isSensitiveEditor(editorInfo)) return false
            val ei = editorInfo ?: return false
            val accepted = EditorInfoCompat.getContentMimeTypes(ei)
            if (accepted.isEmpty()) return false
            val targetMime = clipMimeType?.lowercase(Locale.ROOT)?.takeIf { it.startsWith("image/") } ?: "image/*"
            return accepted.any { rawPattern ->
                val pattern = rawPattern.trim().lowercase(Locale.ROOT)
                pattern == "*/*" ||
                    pattern == "image/*" ||
                    pattern == targetMime ||
                    (pattern.endsWith("/*") && targetMime.startsWith(pattern.removeSuffix("*")))
            }
        }

        internal fun ephemeralPasteDir(context: Context): File = File(context.cacheDir, EPHEMERAL_PASTE_DIR)

        internal fun sweepEphemeralPasteDir(context: Context) {
            runCatching {
                val dir = ephemeralPasteDir(context)
                if (dir.exists()) {
                    dir.listFiles()?.forEach { file -> runCatching { file.deleteRecursively() } }
                }
            }
        }

        private fun maySaveFromUri(uri: Uri?, description: ClipDescription?, context: Context): Boolean {
            val maxSize = context.prefs()
                .getInt(Settings.PREF_CLIPBOARD_FILES_SIZE_LIMIT, Defaults.PREF_CLIPBOARD_FILES_SIZE_LIMIT)
                .coerceAtLeast(1)
            val maxBytes = maxSize * 1_000_000L
            val saveUriData = context.prefs().getBoolean(Settings.PREF_CLIPBOARD_USE_FILES, Defaults.PREF_CLIPBOARD_USE_FILES)
            if (uri == null || !saveUriData) return false
            if (ClipboardDao.resolveSafeImageMimeAndExtension(description) == null) return false
            try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null).use { cursor ->
                    if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                        val size = cursor.getLong(0)
                        if (size > maxBytes) return false
                    }
                }
                // Even if OpenableColumns.SIZE is null/0/unavailable, ClipboardDao.addClipUri enforces
                // the real maxBytes cap during streaming copy.
                return true
            } catch (e: Exception) {
                Log.w(TAG, "error checking clip size", e) // happens with SecurityException: Permission Denial
                return false
            }
        }
    }
}
