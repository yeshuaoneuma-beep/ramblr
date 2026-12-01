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
import androidx.core.graphics.drawable.RoundedBitmapDrawable
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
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
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ClipboardHistoryManager(
    private val latinIME: LatinIME,
) : ClipboardManager.OnPrimaryClipChangedListener {

    private lateinit var clipboardManager: ClipboardManager
    private var clipboardSuggestionView: View? = null
    private var clipboardDao: ClipboardDao? = null
    private var tempPrimaryClip = false
    private var lastPrimaryClipTimestampMs: Long = 0L
    private var lastClipboardImageTimestampMs: Long = 0L

    // Ephemeral in-memory screenshot candidate (NEVER written to ClipboardDao).
    private var ephemeralScreenshotUri: Uri? = null
    private var ephemeralScreenshotMimeType: String = "image/png"
    private var ephemeralScreenshotTimestampMs: Long = 0L

    private val observerHandler = Handler(Looper.getMainLooper())
    private var screenshotObserver: ContentObserver? = null
    private var isScreenshotObserverRegistered = false

    private val pushLiveSuggestionRunnable = Runnable {
        pushLiveClipboardSuggestionNow()
    }
    private val imageRecheckRunnable = Runnable {
        pushLiveClipboardSuggestionNow()
    }
    private val screenshotQueryRunnable = Runnable {
        checkLatestMediaStoreScreenshot()
    }

    fun onCreate() {
        clipboardManager = latinIME.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.addPrimaryClipChangedListener(this)
        clipboardDao = ClipboardDao.getInstance(latinIME)
        if (latinIME.mSettings.current.mClipboardHistoryEnabled) {
            fetchPrimaryClip()
        }
        registerScreenshotObserver()
    }

    fun onDestroy() {
        observerHandler.removeCallbacksAndMessages(null)
        if (::clipboardManager.isInitialized) {
            runCatching { clipboardManager.removePrimaryClipChangedListener(this) }
        }
        unregisterScreenshotObserver()
        clearEphemeralScreenshot()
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

    private fun onScreenshotMediaChanged() {
        observerHandler.removeCallbacks(screenshotQueryRunnable)
        observerHandler.postDelayed(screenshotQueryRunnable, SCREENSHOT_DEBOUNCE_MS)
    }

    private fun checkLatestMediaStoreScreenshot() {
        val currentSettings = latinIME.mSettings.current ?: return
        if (!currentSettings.mSuggestClipboardContent) return
        if (!latinIME.isInputViewShown) return
        val now = System.currentTimeMillis()
        if (lastClipboardImageTimestampMs > 0L && (now - lastClipboardImageTimestampMs) <= CLIPBOARD_IMAGE_PRIORITY_MS) {
            return
        }
        val candidate = queryLatestScreenshotCandidate(now) ?: return
        setEphemeralScreenshotCandidate(candidate.first, candidate.second, now)
    }

    private fun queryLatestScreenshotCandidate(nowMs: Long): Pair<Uri, String>? = runCatching {
        val resolver = latinIME.contentResolver
        val cutoffSeconds = (nowMs - EPHEMERAL_SCREENSHOT_TTL_MS) / 1000L
        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.MIME_TYPE)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        val selection = "${MediaStore.Images.Media.DATE_ADDED} >= ? OR ${MediaStore.Images.Media.DATE_MODIFIED} >= ?"
        val selectionArgs = arrayOf(cutoffSeconds.toString(), cutoffSeconds.toString())
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(MediaStore.Images.Media._ID)
            val nameIdx = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
            val pathIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                cursor.getColumnIndex(MediaStore.Images.Media.DATA)
            }
            var inspected = 0
            while (cursor.moveToNext() && inspected < 8) {
                inspected++
                val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                val path = if (pathIdx >= 0) cursor.getString(pathIdx).orEmpty() else ""
                if (name.contains("screenshot", ignoreCase = true) ||
                    path.contains("screenshot", ignoreCase = true)
                ) {
                    if (idIdx >= 0) {
                        val id = cursor.getLong(idIdx)
                        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        val mime = (if (mimeIdx >= 0) cursor.getString(mimeIdx) else null)
                            ?.takeIf { it.startsWith("image/") } ?: "image/png"
                        return@runCatching uri to mime
                    }
                }
            }
            null
        }
    }.getOrNull()

    internal fun setEphemeralScreenshotCandidate(uri: Uri, mimeType: String = "image/png", timestampMs: Long = System.currentTimeMillis()) {
        ephemeralScreenshotUri = uri
        ephemeralScreenshotMimeType = mimeType
        ephemeralScreenshotTimestampMs = timestampMs
        dontShowCurrentSuggestion = false
        observerHandler.removeCallbacks(pushLiveSuggestionRunnable)
        observerHandler.post(pushLiveSuggestionRunnable)
    }

    internal fun clearEphemeralScreenshot() {
        ephemeralScreenshotUri = null
        ephemeralScreenshotTimestampMs = 0L
    }

    internal fun hasEphemeralScreenshot(): Boolean = ephemeralScreenshotUri != null

    override fun onPrimaryClipChanged() {
        val currentSettings = latinIME.mSettings.current ?: return
        // Persist primary clip only when history saving is enabled; always allow ephemeral suggestion pill reset.
        if (currentSettings.mClipboardHistoryEnabled) {
            fetchPrimaryClip()
        }
        if (currentSettings.mSuggestClipboardContent) {
            val now = System.currentTimeMillis()
            dontShowCurrentSuggestion = false
            lastPrimaryClipTimestampMs = now
            val clipData = runCatching { clipboardManager.primaryClip }.getOrNull()
            val isImageClip = clipData?.description?.hasMimeType("image/*") == true
            if (isImageClip) {
                lastClipboardImageTimestampMs = now
                clearEphemeralScreenshot()
            }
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
        if (!latinIME.isInputViewShown || !latinIME.hasSuggestionStripView()) return
        if (latinIME.mInputLogic.composingLength > 0) return
        latinIME.onLiveClipboardSuggestionAvailable()
    }

    // todo for later
    //  setting whether to store sensitive clip data?
    //  care about other clip items than first?
    private fun fetchPrimaryClip() {
        if (tempPrimaryClip) return // avoid updating history
        val clipData = clipboardManager.primaryClip ?: return
        if (clipData.itemCount == 0) return
        val clipItem = clipData.getItemAt(0) ?: return
        val description = clipData.description ?: return
        val timeStamp = ClipboardManagerCompat.getClipTimestamp(clipData)

        if (description.hasMimeType("text/*")) {
            val content = clipItem.coerceToText(latinIME)
            if (TextUtils.isEmpty(content)) return
            clipboardDao?.addClip(timeStamp, false, content.toString())
        } else if (maySaveFromUri(clipItem.uri, latinIME)) {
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
        val tempClip = ClipData(content.description, ClipData.Item(content.contentUri))
        tempPrimaryClip = true
        clipboardManager.setPrimaryClip(tempClip)
        latinIME.onEvent(Event.createSoftwareKeypressEvent(KeyCode.CLIPBOARD_PASTE, 0,
            Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false))
        tempPrimaryClip = false
        if (primaryClip == null)
            return
        // we need to wait a little before switching back to the original primary clip
        GlobalScope.launch {
            delay(500)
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
        }
    }

    fun toggleClipPinned(id: Long) {
        clipboardDao?.togglePinned(id)
    }

    fun clearHistory() {
        clipboardDao?.clearNonPinned()
        ClipboardManagerCompat.clearPrimaryClip(clipboardManager)
        removeClipboardSuggestion()
    }

    fun canRemove(index: Int) = clipboardDao?.isPinned(index) == false

    fun removeEntry(index: Int) {
        if (canRemove(index))
            clipboardDao?.deleteClipAt(index)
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

    private fun isClipSensitive(inputType: Int): Boolean {
        ClipboardManagerCompat.getClipSensitivity(clipboardManager.primaryClip?.description)?.let { return it }
        return InputTypeUtils.isPasswordInputType(inputType)
    }

    fun getClipboardSuggestionView(editorInfo: EditorInfo?, parent: ViewGroup?): View? {
        clipboardSuggestionView = null

        if (!latinIME.mSettings.current.mSuggestClipboardContent) return null
        if (dontShowCurrentSuggestion) return null
        if (parent == null) return null

        val inputType = editorInfo?.inputType ?: InputType.TYPE_NULL
        val now = System.currentTimeMillis()

        // Evaluate active primary clip first, then fall back to ephemeral MediaStore screenshot if fresh.
        val clipData = if (::clipboardManager.isInitialized) clipboardManager.primaryClip else null
        val clipItem = if (clipData != null && clipData.itemCount > 0) clipData.getItemAt(0) else null
        val clipTimestamp = if (clipData != null) resolveEffectiveClipTimestamp(clipData) else 0L
        val isClipRecent = clipData != null && clipItem != null && (now - clipTimestamp) <= RECENT_TIME_MILLIS

        val clipHasImage = isClipRecent && clipData.description?.hasMimeType("image/*") == true && clipItem.uri != null
        val clipHasText = isClipRecent && clipData.description?.hasMimeType("text/*") == true

        val screenshotUri = ephemeralScreenshotUri
        val hasFreshEphemeralScreenshot = screenshotUri != null &&
            (now - ephemeralScreenshotTimestampMs) <= EPHEMERAL_SCREENSHOT_TTL_MS &&
            (!clipHasImage || ephemeralScreenshotTimestampMs > clipTimestamp)

        val useEphemeralScreenshot = hasFreshEphemeralScreenshot &&
            (!isClipRecent || (!clipHasText && !clipHasImage) || ephemeralScreenshotTimestampMs >= clipTimestamp)

        val useImage = useEphemeralScreenshot || clipHasImage
        val useText = !useImage && clipHasText

        if (!useImage && !useText) return null

        val imageUri: Uri? = if (useEphemeralScreenshot) screenshotUri else clipItem?.uri
        val imageDescription: ClipDescription? = if (useEphemeralScreenshot) {
            ClipDescription("screenshot", arrayOf(ephemeralScreenshotMimeType))
        } else {
            clipData?.description
        }

        val textContent: CharSequence? = if (useText) {
            clipItem.coerceToText(latinIME)
        } else {
            null
        }
        if (useText) {
            if (TextUtils.isEmpty(textContent)) return null
            if (InputTypeUtils.isNumberInputType(inputType) && !textContent!!.isValidNumber()) return null
        } else if (useImage) {
            if (InputTypeUtils.isNumberInputType(inputType)) return null
            if (imageUri == null) return null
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
            textView.text = if (isClipSensitive(inputType)) "*".repeat(shortenedContent.length) else shortenedContent
        }

        val onClickListener = View.OnClickListener {
            dontShowCurrentSuggestion = true
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
            if (useText && textContent != null) {
                latinIME.onTextInput(textContent.toString())
            } else if (useImage && imageUri != null) {
                val ic = latinIME.currentInputConnection
                val committed = if (imageDescription != null && ic != null && editorInfo != null) {
                    runCatching {
                        InputConnectionCompat.commitContent(
                            ic,
                            editorInfo,
                            InputContentInfoCompat(imageUri, imageDescription, null),
                            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                            null,
                        )
                    }.getOrDefault(false)
                } else {
                    false
                }
                if (useEphemeralScreenshot) {
                    clearEphemeralScreenshot()
                }
                if (!committed && !useEphemeralScreenshot) {
                    latinIME.onEvent(
                        Event.createSoftwareKeypressEvent(
                            KeyCode.CLIPBOARD_PASTE,
                            0,
                            Constants.NOT_A_COORDINATE,
                            Constants.NOT_A_COORDINATE,
                            false,
                        ),
                    )
                }
            }
            binding.root.isGone = true
            latinIME.removeExternalSuggestions()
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
        private const val CLIPBOARD_IMAGE_PRIORITY_MS = 5_000L
        private const val SCREENSHOT_DEBOUNCE_MS = 250L
        private const val IMAGE_FLUSH_RECHECK_MS = 350L

        internal fun resetSuggestionDismissedForTest() {
            dontShowCurrentSuggestion = false
        }

        private fun maySaveFromUri(uri: Uri?, context: Context): Boolean {
            val maxSize = context.prefs().getInt(Settings.PREF_CLIPBOARD_FILES_SIZE_LIMIT, Defaults.PREF_CLIPBOARD_FILES_SIZE_LIMIT)
            val saveUriData = context.prefs().getBoolean(Settings.PREF_CLIPBOARD_USE_FILES, Defaults.PREF_CLIPBOARD_USE_FILES)
            if (uri == null || !saveUriData) return false
            try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null).use {
                    if (it?.moveToFirst() != true) return false
                    val size = it.getLong(0)
                    return size <= maxSize * 1000000 // maxSize is megabytes
                }
            } catch (e: Exception) {
                Log.w(TAG, "error checking clip size", e) // happens with SecurityException: Permission Denial
                return false
            }
        }
    }
}
