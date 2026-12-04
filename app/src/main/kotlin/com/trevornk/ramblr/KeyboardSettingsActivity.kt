package com.trevornk.ramblr

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.yeshua.rhemacadence.keyboard.AutoCorrectConfidenceTier
import com.yeshua.rhemacadence.keyboard.CustomThemeColors
import com.yeshua.rhemacadence.keyboard.EmojiSizeTier
import com.yeshua.rhemacadence.keyboard.HighContrastPalette
import com.yeshua.rhemacadence.keyboard.KeyVibrationLevel
import com.yeshua.rhemacadence.keyboard.KeyboardPrefsMigration
import com.yeshua.rhemacadence.keyboard.KeyboardRuntimeInit
import com.yeshua.rhemacadence.keyboard.KeyboardSettingsController
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import com.yeshua.rhemacadence.keyboard.LandscapeKeyboardMode
import com.yeshua.rhemacadence.keyboard.OneUiKeyCapStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardPalettes
import com.yeshua.rhemacadence.keyboard.OneUiPaletteSpec
import com.yeshua.rhemacadence.keyboard.OneUiThemeMode
import com.yeshua.rhemacadence.keyboard.PortraitKeyboardMode
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import com.yeshua.rhemacadence.keyboard.RhemaLatinIME
import com.yeshua.rhemacadence.keyboard.ScreenshotAccessState
import com.yeshua.rhemacadence.keyboard.ScreenshotPermissionHelper
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.ToolbarKey
import kotlin.math.roundToInt

/**
 * Dedicated Rhema Cadence Keyboard Settings screen in `:app` (flat `#000000` hairline architecture).
 *
 * All preferences delegate to `:keyboard`'s [KeyboardSettingsController] and trigger live IME
 * reloads via [RhemaLatinIME.requestLiveReload].
 */
class KeyboardSettingsActivity : BaseSettingsActivity() {

    internal enum class Page(val title: String) {
        ROOT("Keyboard settings"),
        TEXT_SHORTCUTS("Text shortcuts"),
        MORE_TYPING_OPTIONS("More typing options"),
        TOOLBAR("Keyboard toolbar"),
        HIGH_CONTRAST("High contrast keyboard"),
        THEME("Theme"),
        MODE("Mode"),
        SIZE_AND_TRANSPARENCY("Size and transparency"),
        LAYOUT("Layout"),
        FONT_SIZE("Font size"),
        SWIPE_CONTROLS("Keyboard swipe controls"),
        RESET("Reset to default settings"),
    }

    internal var currentPage: Page = Page.ROOT
        private set
    internal var rootScrollY: Int = 0
        private set
    internal var renderCount: Int = 0
        private set

    private var selectedThemeTab: Int = 0
    private var hasRenderedCurrentPage: Boolean = false
    private var skipNextOnResumeRefresh: Boolean = false
    private var pendingRootScrollRestore: Boolean = false
    private var hasRequestedScreenshotPermission: Boolean = false
    private var pendingEnableScreenshotAfterSettings: Boolean = false
    private var activeDialog: AlertDialog? = null
    private var activeSheet: BottomSheetDialog? = null
    private var sizeTestStripView: View? = null
    private var sizeResizeInput: EditText? = null
    private var sizeStyleSelectorHandle: KeyboardSettingsPickers.StyleSelectorHandle? = null

    private val screenshotPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        handleScreenshotPermissionResult()
    }

    private val transparencyStylePrefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == Settings.PREF_TRANSPARENCY_STYLE && currentPage == Page.SIZE_AND_TRANSPARENCY) {
                val style = KeyboardSettingsController.getTransparencyStyle(this)
                runOnUiThread {
                    sizeStyleSelectorHandle?.setSelectedSilently?.invoke(style)
                }
            }
        }

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            navigateBack()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KeyboardRuntimeInit.ensureInitialized(applicationContext)
        KeyboardPrefsMigration.migrateIfNeeded(applicationContext)

        onBackPressedDispatcher.addCallback(this, backCallback)
        val restored = savedInstanceState?.getString(STATE_PAGE)
            ?.let { name -> Page.entries.firstOrNull { it.name == name } }
        currentPage = restored ?: Page.ROOT
        selectedThemeTab = savedInstanceState?.getInt(STATE_THEME_TAB, 0) ?: 0
        rootScrollY = savedInstanceState?.getInt(STATE_ROOT_SCROLL_Y, 0) ?: 0
        hasRequestedScreenshotPermission =
            savedInstanceState?.getBoolean(STATE_HAS_REQUESTED_SCREENSHOT_PERMISSION, false) ?: false
        pendingEnableScreenshotAfterSettings =
            savedInstanceState?.getBoolean(STATE_PENDING_ENABLE_SCREENSHOT_AFTER_SETTINGS, false) ?: false
        renderPage(currentPage, restoreRootScroll = (currentPage == Page.ROOT && rootScrollY > 0))
        skipNextOnResumeRefresh = true
    }

    override fun onStart() {
        super.onStart()
        DeviceProtectedUtils.getSharedPreferences(applicationContext)
            .registerOnSharedPreferenceChangeListener(transparencyStylePrefListener)
    }

    override fun onStop() {
        DeviceProtectedUtils.getSharedPreferences(applicationContext)
            .unregisterOnSharedPreferenceChangeListener(transparencyStylePrefListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (pendingEnableScreenshotAfterSettings) {
            pendingEnableScreenshotAfterSettings = false
            if (ScreenshotPermissionHelper.hasFullAccess(this)) {
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, true)
                toast("Auto-detect screenshots enabled")
            }
        }
        if (skipNextOnResumeRefresh) {
            skipNextOnResumeRefresh = false
            return
        }
        if (!hasRenderedCurrentPage) {
            renderPage(currentPage, restoreRootScroll = (currentPage == Page.ROOT && rootScrollY > 0))
        } else if (currentPage == Page.ROOT) {
            // Preserve exact scroll offset while refreshing root subtitles/engine status on resume.
            captureRootScrollY()
            renderPage(Page.ROOT, restoreRootScroll = true)
        } else if (currentPage == Page.SIZE_AND_TRANSPARENCY) {
            sizeStyleSelectorHandle?.setSelectedSilently?.invoke(
                KeyboardSettingsController.getTransparencyStyle(this),
            )
        }
    }

    override fun onPause() {
        captureRootScrollY()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        captureRootScrollY()
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PAGE, currentPage.name)
        outState.putInt(STATE_THEME_TAB, selectedThemeTab)
        outState.putInt(STATE_ROOT_SCROLL_Y, rootScrollY)
        outState.putBoolean(STATE_HAS_REQUESTED_SCREENSHOT_PERMISSION, hasRequestedScreenshotPermission)
        outState.putBoolean(STATE_PENDING_ENABLE_SCREENSHOT_AFTER_SETTINGS, pendingEnableScreenshotAfterSettings)
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        activeDialog = null
        activeSheet?.dismiss()
        activeSheet = null
        super.onDestroy()
    }

    private fun captureRootScrollY() {
        if (currentPage == Page.ROOT && !pendingRootScrollRestore) {
            activeOneUiScrollView?.let { sv ->
                if (sv.height > 0 || sv.scrollY > 0) {
                    rootScrollY = sv.scrollY
                }
            }
        }
    }

    private fun navigateTo(page: Page) {
        if (currentPage == Page.ROOT && page != Page.ROOT) {
            captureRootScrollY()
        }
        currentPage = page
        renderPage(page, restoreRootScroll = false)
    }

    internal fun navigateBack() {
        if (currentPage != Page.ROOT) {
            if (currentPage == Page.SIZE_AND_TRANSPARENCY) {
                RhemaLatinIME.requestResizeMode(false)
            }
            currentPage = Page.ROOT
            renderPage(Page.ROOT, restoreRootScroll = true)
        } else {
            finish()
        }
    }

    private fun showManagedDialog(dialog: AlertDialog) {
        activeDialog?.dismiss()
        activeDialog = dialog
    }

    private fun showManagedSheet(sheet: BottomSheetDialog) {
        activeSheet?.dismiss()
        activeSheet = sheet
    }

    private fun isSystemNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun addFlatRows(container: LinearLayout, rows: List<View>) {
        rows.forEachIndexed { idx, row ->
            container.addView(row)
            if (idx < rows.lastIndex) {
                container.addView(hairlineDivider(24, 24))
            }
        }
    }

    private fun renderPage(page: Page, restoreRootScroll: Boolean = false) {
        backCallback.isEnabled = (page != Page.ROOT)
        renderCount++
        hasRenderedCurrentPage = true

        if (page == Page.SIZE_AND_TRANSPARENCY) {
            window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED,
            )
        } else {
            sizeTestStripView = null
            sizeResizeInput = null
            sizeStyleSelectorHandle = null
            window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN,
            )
        }

        val content: View = when (page) {
            Page.ROOT -> buildRootContent()
            Page.TEXT_SHORTCUTS -> buildTextShortcutsContent()
            Page.MORE_TYPING_OPTIONS -> buildMoreTypingOptionsContent()
            Page.TOOLBAR -> buildToolbarContent()
            Page.HIGH_CONTRAST -> buildHighContrastContent()
            Page.THEME -> buildThemeContent()
            Page.MODE -> buildModeContent()
            Page.SIZE_AND_TRANSPARENCY -> buildSizeAndTransparencyContent()
            Page.LAYOUT -> buildLayoutContent()
            Page.FONT_SIZE -> buildFontSizeContent()
            Page.SWIPE_CONTROLS -> buildSwipeControlsContent()
            Page.RESET -> buildResetContent()
        }

        val stickyBottomBar: View? = when (page) {
            Page.HIGH_CONTRAST, Page.THEME, Page.FONT_SIZE ->
                KeyboardSettingsPickers.buildStickyTestKeyboardBar(this)
            Page.SIZE_AND_TRANSPARENCY -> buildSizeBottomShowKeyboardBar()
            else -> null
        }

        setOneUiScreenContent(
            title = page.title,
            showBack = true,
            icon = if (page == Page.ROOT) R.drawable.ic_settings_keyboard else null,
            content = content,
            onBack = { navigateBack() },
            bottomBar = stickyBottomBar,
        )

        if (page == Page.ROOT && restoreRootScroll && rootScrollY > 0) {
            val savedY = rootScrollY
            pendingRootScrollRestore = true
            activeOneUiScrollView?.let { sv ->
                fun applySavedScroll(): Boolean {
                    if (sv.childCount > 0 && sv.getChildAt(0).height > 0) {
                        sv.scrollTo(0, savedY)
                        pendingRootScrollRestore = false
                        return true
                    }
                    return false
                }
                sv.post { applySavedScroll() }
                sv.viewTreeObserver.addOnGlobalLayoutListener(
                    object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                        override fun onGlobalLayout() {
                            if (applySavedScroll() && sv.viewTreeObserver.isAlive) {
                                sv.viewTreeObserver.removeOnGlobalLayoutListener(this)
                            }
                        }
                    },
                )
            }
        } else {
            pendingRootScrollRestore = false
        }
    }

    // ---- Root screen (flat #000000 hairline architecture matching MainActivity & CloudProviderActivity) ----

    private fun buildRootContent(): LinearLayout {
        val root = vertical(0, 0)

        // 1. Languages and types
        root.addView(sectionHeader("Languages and types"))
        val langHandles = linkedMapOf<String, KeyboardSettingsPickers.SelectableRowHandle>()
        val activeLang = KeyboardSettingsController.getActiveLanguageTag(this)
        val languages = listOf("en-GB", "en-US")

        val langRows = languages.map { tag ->
            val selected = tag.equals(activeLang, ignoreCase = true)
            val handle = KeyboardSettingsPickers.selectableRowWithHandle(
                context = this,
                title = KeyboardSettingsPolicy.languageLabel(tag),
                subtitle = "QWERTY",
                selected = selected,
                icon = R.drawable.ic_kb_settings_language,
            ) {
                KeyboardSettingsController.setActiveLanguageTag(this, tag)
                langHandles.forEach { (k, h) ->
                    h.setSelectedState(k.equals(tag, ignoreCase = true))
                }
            }
            langHandles[tag] = handle
            handle.row
        }
        addFlatRows(root, langRows)

        // 2. Smart typing
        root.addView(sectionHeader("Smart typing"))
        val (predictiveRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Predictive text",
            subtitle = "Show word suggestions above the keyboard while typing",
            checked = KeyboardSettingsController.isShowSuggestionsEnabled(this),
            icon = R.drawable.ic_settings_auto_awesome,
            switchTag = TAG_PREDICTIVE_TEXT_SWITCH,
        ) { enabled ->
            KeyboardSettingsController.setShowSuggestionsEnabled(this, enabled)
        }

        val (autoReplaceRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Auto replace",
            subtitle = "Automatically replace mistyped words when pressing Space",
            checked = KeyboardSettingsController.isAutoCorrectEnabled(this),
            icon = R.drawable.ic_kb_settings_autocorrect,
            switchTag = TAG_AUTO_REPLACE_SWITCH,
        ) { enabled ->
            KeyboardSettingsController.setAutoCorrectEnabled(this, enabled)
        }

        val (nextWordRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Next-word predictions",
            subtitle = "Suggest the next word based on previous words",
            checked = KeyboardSettingsController.isNextWordPredictionEnabled(this),
            icon = R.drawable.ic_kb_settings_next_word,
        ) { enabled ->
            KeyboardSettingsController.setNextWordPredictionEnabled(this, enabled)
        }

        val (suggestEmojiRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Suggest emojis",
            subtitle = "Offer matching emojis in the suggestion strip",
            checked = KeyboardSettingsController.isSuggestEmojisEnabled(this),
            icon = R.drawable.ic_kb_settings_emoji,
        ) { enabled ->
            KeyboardSettingsController.setSuggestEmojisEnabled(this, enabled)
        }

        val shortcutsRow = settingsRow(
            title = "Text shortcuts",
            subtitle = "Manage personal words and expansion shortcuts",
            icon = R.drawable.ic_settings_menu_book,
        ) {
            navigateTo(Page.TEXT_SHORTCUTS)
        }

        val confidenceLabel = KeyboardSettingsPolicy.autoCorrectConfidenceLabel(
            KeyboardSettingsController.getAutoCorrectConfidenceTier(this),
        )
        val moreTypingRow = settingsRow(
            title = "More typing options",
            subtitle = "Confidence: $confidenceLabel \u00b7 Backspace undo, auto capitalise, auto spacing",
            icon = R.drawable.ic_settings_tune,
        ) {
            navigateTo(Page.MORE_TYPING_OPTIONS)
        }

        val (aiIdleWritingCheckRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "AI writing check while typing",
            subtitle = "Quietly check paused drafts for grammar and clarity using your cloud AI provider",
            checked = KeyboardSettingsController.isAiIdleWritingCheckEnabled(this),
            icon = R.drawable.ic_settings_auto_awesome,
            switchTag = TAG_AI_IDLE_WRITING_CHECK_TOGGLE,
        ) { enabled ->
            KeyboardSettingsController.setAiIdleWritingCheckEnabled(this, enabled)
        }

        val retentionOptions = listOf(
            KeyboardSettingsController.CLIPBOARD_RETENTION_KEEP_FOREVER to "Keep until cleared",
            KeyboardSettingsController.CLIPBOARD_RETENTION_1_HOUR to "1 hour",
            KeyboardSettingsController.CLIPBOARD_RETENTION_24_HOURS to "24 hours",
            KeyboardSettingsController.CLIPBOARD_RETENTION_7_DAYS to "7 days",
        )
        lateinit var clipboardRetentionRow: LinearLayout
        clipboardRetentionRow = settingsRow(
            title = "Clipboard retention",
            subtitle = KeyboardSettingsPolicy.clipboardRetentionLabel(
                KeyboardSettingsController.getClipboardRetentionMinutes(this),
            ),
            icon = R.drawable.ic_settings_history,
        ) {
            val currentMinutes = KeyboardSettingsController.getClipboardRetentionMinutes(this)
            val checkedIndex = retentionOptions.indexOfFirst { it.first == currentMinutes }
                .takeIf { it >= 0 } ?: 0
            showManagedDialog(
                OneUiComponents.flatSingleChoiceDialog(
                    context = this,
                    title = "Clipboard retention",
                    items = retentionOptions.map { it.second },
                    checkedIndex = checkedIndex,
                ) { index ->
                    val chosen = retentionOptions[index]
                    KeyboardSettingsController.setClipboardRetentionMinutes(this, chosen.first)
                    clipboardRetentionRow.findViewWithTag<TextView>("subtitle")?.text = chosen.second
                },
            )
        }

        val screenshotAccessState = KeyboardSettingsController.getScreenshotAccessState(this)
        val screenshotOptIn = KeyboardSettingsController.isScreenshotAutoCaptureEnabled(this)
        val screenshotActive = KeyboardSettingsController.isScreenshotAutoCaptureActive(this)
        lateinit var screenshotAutoCaptureRow: LinearLayout
        lateinit var screenshotAutoCaptureToggle: OneUiComponents.CobaltRingToggleView
        val builtScreenshotPair = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Auto-detect screenshots",
            subtitle = KeyboardSettingsPolicy.screenshotAutoCaptureSubtitle(screenshotOptIn, screenshotAccessState),
            checked = screenshotActive,
            icon = R.drawable.ic_settings_shield,
            switchTag = TAG_SCREENSHOT_AUTO_CAPTURE_TOGGLE,
        ) { requestedEnabled ->
            onScreenshotAutoCaptureToggled(
                requestedEnabled = requestedEnabled,
                row = screenshotAutoCaptureRow,
                toggle = screenshotAutoCaptureToggle,
            )
        }
        screenshotAutoCaptureRow = builtScreenshotPair.first.apply {
            tag = TAG_SCREENSHOT_AUTO_CAPTURE_ROW
        }
        screenshotAutoCaptureToggle = builtScreenshotPair.second

        val smartTypingRows = mutableListOf<View>(
            predictiveRow,
            autoReplaceRow,
            nextWordRow,
            suggestEmojiRow,
            shortcutsRow,
            moreTypingRow,
            aiIdleWritingCheckRow,
            clipboardRetentionRow,
            screenshotAutoCaptureRow,
        )
        if (KeyboardSettingsPolicy.shouldShowPartialScreenshotWarning(screenshotAccessState)) {
            val partialWarningRow = settingsRow(
                title = "Limited photo access enabled",
                subtitle = "Selected-photos access will not auto-detect future screenshots. Tap to allow all photos in App Settings.",
                icon = R.drawable.ic_settings_notifications,
            ) {
                showScreenshotPartialAccessDialog()
            }.apply {
                tag = TAG_SCREENSHOT_PARTIAL_WARNING_ROW
            }
            smartTypingRows.add(partialWarningRow)
        }

        addFlatRows(root, smartTypingRows)

        // 3. Style and layout
        root.addView(sectionHeader("Style and layout"))

        fun toolbarSubtitle(): String {
            val enabled = KeyboardSettingsController.isToolbarEnabled(this)
            val count = KeyboardSettingsController.getToolbarKeys(this).size
            return if (enabled) "On \u00b7 $count / $MAX_TOOLBAR_ICONS icons" else "Off"
        }

        lateinit var toolbarRow: LinearLayout
        val (builtToolbarRow, _) = KeyboardSettingsPickers.splitSwitchRow(
            context = this,
            title = "Keyboard toolbar",
            subtitle = toolbarSubtitle(),
            checked = KeyboardSettingsController.isToolbarEnabled(this),
            icon = R.drawable.ic_kb_settings_toolbar,
            onRowClick = { navigateTo(Page.TOOLBAR) },
            onToggle = { enabled ->
                KeyboardSettingsController.setToolbarEnabled(this, enabled)
                toolbarRow.findViewWithTag<TextView>("subtitle")?.text = toolbarSubtitle()
            },
        )
        toolbarRow = builtToolbarRow

        fun highContrastSubtitle(): String {
            val enabled = KeyboardSettingsController.isHighContrastEnabled(this)
            val palette = KeyboardSettingsController.getHighContrastPalette(this)
            return if (enabled) {
                "On \u00b7 ${KeyboardSettingsPolicy.highContrastPaletteLabel(palette)}"
            } else {
                "Off"
            }
        }

        lateinit var themeRow: LinearLayout
        fun refreshThemeRow() {
            val hcEnabled = KeyboardSettingsController.isHighContrastEnabled(this)
            val mode = KeyboardSettingsController.getThemeMode(this)
            val themeEnabled = KeyboardSettingsPolicy.isThemeSelectionEnabled(hcEnabled)
            themeRow.findViewWithTag<TextView>("subtitle")?.text =
                KeyboardSettingsPolicy.themeRowSubtitle(hcEnabled, mode)
            setRowEnabled(themeRow, themeEnabled)
        }

        lateinit var hcRow: LinearLayout
        val (builtHcRow, _) = KeyboardSettingsPickers.splitSwitchRow(
            context = this,
            title = "High contrast keyboard",
            subtitle = highContrastSubtitle(),
            checked = KeyboardSettingsController.isHighContrastEnabled(this),
            icon = R.drawable.ic_kb_settings_contrast,
            switchTag = TAG_HIGH_CONTRAST_SWITCH,
            onRowClick = { navigateTo(Page.HIGH_CONTRAST) },
            onToggle = { enabled ->
                KeyboardSettingsController.setHighContrastEnabled(this, enabled)
                hcRow.findViewWithTag<TextView>("subtitle")?.text = highContrastSubtitle()
                refreshThemeRow()
            },
        )
        hcRow = builtHcRow

        themeRow = settingsRow(
            title = "Theme",
            subtitle = KeyboardSettingsPolicy.themeRowSubtitle(
                KeyboardSettingsController.isHighContrastEnabled(this),
                KeyboardSettingsController.getThemeMode(this),
            ),
            icon = R.drawable.ic_kb_settings_theme,
        ) {
            if (KeyboardSettingsController.isHighContrastEnabled(this)) return@settingsRow
            navigateTo(Page.THEME)
        }.apply {
            tag = TAG_THEME_ROW
        }
        refreshThemeRow()

        val portraitMode = KeyboardSettingsController.getPortraitMode(this)
        val landscapeMode = KeyboardSettingsController.getLandscapeMode(this)
        val modeRow = settingsRow(
            title = "Mode",
            subtitle = "${KeyboardSettingsPolicy.portraitModeLabel(portraitMode)} / ${KeyboardSettingsPolicy.landscapeModeLabel(landscapeMode)}",
            icon = R.drawable.ic_kb_settings_mode,
        ) {
            navigateTo(Page.MODE)
        }

        val heightPct = (KeyboardSettingsController.getKeyboardHeightScale(this) * 100f).roundToInt()
        val glassAlphaPct = KeyboardSettingsController.getFloatingAlphaPercent(this)
        val transparencyStyle = KeyboardSettingsController.getTransparencyStyle(this)
        val transparencySummary = if (transparencyStyle == KeyboardTransparencyStyle.FROSTED) {
            "Frosted $glassAlphaPct%"
        } else {
            KeyboardSettingsPolicy.transparencyStyleLabel(transparencyStyle)
        }
        val sizeRow = settingsRow(
            title = "Size and transparency",
            subtitle = "Height $heightPct% \u00b7 $transparencySummary",
            icon = R.drawable.ic_kb_settings_size,
        ) {
            navigateTo(Page.SIZE_AND_TRANSPARENCY)
        }

        val numRowLabel = if (KeyboardSettingsController.isNumberRowEnabled(this)) "Number keys on" else "Number keys off"
        val bordersLabel = if (KeyboardSettingsController.isKeyBordersEnabled(this)) "Borders on" else "Borders off"
        val layoutRow = settingsRow(
            title = "Layout",
            subtitle = "$numRowLabel \u00b7 $bordersLabel",
            icon = R.drawable.ic_kb_settings_layout,
        ) {
            navigateTo(Page.LAYOUT)
        }

        val fontPct = (KeyboardSettingsController.getFontSizeScale(this) * 100f).roundToInt()
        val emojiTier = KeyboardSettingsController.getEmojiSizeTier(this)
        val fontSizeRow = settingsRow(
            title = "Font size",
            subtitle = "$fontPct% \u00b7 Emoji: ${emojiTier.label}",
            icon = R.drawable.ic_kb_settings_font_size,
        ) {
            navigateTo(Page.FONT_SIZE)
        }

        addFlatRows(
            root,
            listOf(toolbarRow, hcRow, themeRow, modeRow, sizeRow, layoutRow, fontSizeRow),
        )

        // 4. Swipe, touch, and feedback
        root.addView(sectionHeader("Swipe, touch, and feedback"))

        val swipeSubtitle = if (KeyboardSettingsController.isSpacebarCursorControlEnabled(this)) {
            "Cursor control"
        } else {
            "None"
        }
        val swipeRow = settingsRow(
            title = "Keyboard swipe controls",
            subtitle = swipeSubtitle,
            icon = R.drawable.ic_kb_settings_swipe,
        ) {
            navigateTo(Page.SWIPE_CONTROLS)
        }

        val delayOptions = listOf(
            200 to "Short (0.2 seconds)",
            300 to "Medium (0.3 seconds)",
            500 to "Long (0.5 seconds)",
        )
        lateinit var delayRow: LinearLayout
        delayRow = settingsRow(
            title = "Touch and hold delay",
            subtitle = KeyboardSettingsPolicy.touchAndHoldLabel(
                KeyboardSettingsController.getTouchAndHoldDelayMs(this),
            ),
            icon = R.drawable.ic_settings_touch_app,
        ) {
            val currentDelay = KeyboardSettingsController.getTouchAndHoldDelayMs(this)
            val checkedIndex = when {
                currentDelay <= 250 -> 0
                currentDelay <= 400 -> 1
                else -> 2
            }
            showManagedDialog(
                OneUiComponents.flatSingleChoiceDialog(
                    context = this,
                    title = "Touch and hold delay",
                    items = delayOptions.map { it.second },
                    checkedIndex = checkedIndex,
                ) { index ->
                    val chosen = delayOptions[index]
                    KeyboardSettingsController.setTouchAndHoldDelayMs(this, chosen.first)
                    delayRow.findViewWithTag<TextView>("subtitle")?.text = chosen.second
                },
            )
        }

        val vibrationLevels = KeyVibrationLevel.entries
        lateinit var vibrateRow: LinearLayout
        vibrateRow = settingsRow(
            title = "Key-press vibration",
            subtitle = KeyboardSettingsPolicy.vibrationLevelLabel(
                KeyboardSettingsController.getKeyVibrationLevel(this),
            ),
            icon = R.drawable.ic_kb_settings_vibration,
        ) {
            val currentLevel = KeyboardSettingsController.getKeyVibrationLevel(this)
            val checkedIndex = vibrationLevels.indexOf(currentLevel).coerceAtLeast(0)
            showManagedDialog(
                OneUiComponents.flatSingleChoiceDialog(
                    context = this,
                    title = "Key-press vibration",
                    items = vibrationLevels.map { KeyboardSettingsPolicy.vibrationLevelLabel(it) },
                    checkedIndex = checkedIndex,
                ) { index ->
                    val chosen = vibrationLevels[index]
                    KeyboardSettingsController.setKeyVibrationLevel(this, chosen)
                    AudioAndHapticFeedbackManager.getInstance().previewVibrationLevel(this, chosen)
                    vibrateRow.findViewWithTag<TextView>("subtitle")?.text =
                        KeyboardSettingsPolicy.vibrationLevelLabel(chosen)
                },
            )
        }.apply {
            tag = TAG_VIBRATION_LEVEL_ROW
        }

        val (soundRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Key-press sound",
            subtitle = "Play sound when tapping keys",
            checked = KeyboardSettingsController.isSoundEnabled(this),
            icon = R.drawable.ic_kb_settings_sound,
        ) { enabled ->
            KeyboardSettingsController.setSoundEnabled(this, enabled)
        }

        addFlatRows(root, listOf(swipeRow, delayRow, vibrateRow, soundRow))

        // 5. Voice & AI engines cross-link
        root.addView(sectionHeader("Voice & AI"))
        val voiceAiEnginesRow = settingsRow(
            title = "Voice & AI engines",
            subtitle = "Speech recognition, AI cleanup, and provider settings",
            icon = R.drawable.ic_settings_auto_awesome,
        ) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }.apply {
            tag = TAG_VOICE_AI_ENGINES_ROW
        }
        addFlatRows(root, listOf(voiceAiEnginesRow))

        // 6. Reset & elevated Keyboard engine status row
        root.addView(sectionHeader("Reset"))
        val resetRow = settingsRow(
            title = "Reset to default settings",
            subtitle = "Restore keyboard preferences or erase learned words",
            icon = R.drawable.ic_kb_settings_reset,
        ) {
            navigateTo(Page.RESET)
        }

        val engineRow = KeyboardSettingsPickers.buildEngineStatusRow(
            context = this,
            status = RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus(),
        ) {
            showManagedDialog(
                KeyboardSettingsPickers.showEngineStatusDialog(
                    this@KeyboardSettingsActivity,
                    RhemaKeyboardBridgeRegistry.get().getLatestEngineStatus(),
                ),
            )
        }

        addFlatRows(root, listOf(resetRow, engineRow))

        return root
    }

    // ---- Sub-pages ----

    private fun buildTextShortcutsContent(): LinearLayout {
        val root = vertical(0, 0)
        root.addView(
            explainer("Words and shortcuts saved here appear in suggestions across your apps."),
        )

        root.addView(
            OneUiComponents.flatActionRow(
                context = this,
                label = "+ Add text shortcut",
                subtitle = "Save a word or expansion shortcut to your personal dictionary",
                titleTag = true,
            ) {
                showManagedDialog(
                    KeyboardSettingsPickers.showAddTextShortcutDialog(this) { word, shortcut ->
                        val ok = PersonalDictionaryHelper.addEntry(
                            context = this,
                            word = word,
                            shortcut = shortcut,
                            localeTag = KeyboardSettingsController.getActiveLanguageTag(this),
                        )
                        toast(if (ok) "Saved \"$word\"" else "Personal dictionary is unavailable on this device")
                        renderPage(Page.TEXT_SHORTCUTS)
                    },
                )
            },
        )

        root.addView(sectionHeader("Saved entries"))
        when (val result = PersonalDictionaryHelper.loadEntries(this)) {
            is PersonalDictionaryHelper.DictionaryResult.Unavailable -> {
                root.addView(
                    settingsRow(
                        title = "Personal dictionary unavailable",
                        subtitle = result.reason,
                    ),
                )
            }
            is PersonalDictionaryHelper.DictionaryResult.Loaded -> {
                if (result.entries.isEmpty()) {
                    root.addView(
                        settingsRow(
                            title = "No text shortcuts yet",
                            subtitle = "Tap \"+ Add text shortcut\" above to create one.",
                        ),
                    )
                } else {
                    val entryRows = result.entries.map { entry ->
                        val sub = buildString {
                            if (!entry.shortcut.isNullOrBlank()) {
                                append("Shortcut: ${entry.shortcut}")
                            } else {
                                append("Personal word")
                            }
                            if (!entry.locale.isNullOrBlank()) {
                                append(" \u00b7 ${entry.locale}")
                            }
                        }
                        settingsRow(
                            title = entry.word,
                            subtitle = sub,
                        ) {
                            val dialog = AlertDialog.Builder(this)
                                .setTitle("Delete shortcut?")
                                .setMessage("Remove \"${entry.word}\" from your personal dictionary?")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Delete") { _, _ ->
                                    val deleted = PersonalDictionaryHelper.deleteEntry(this, entry)
                                    toast(if (deleted) "Deleted \"${entry.word}\"" else "Could not delete entry")
                                    renderPage(Page.TEXT_SHORTCUTS)
                                }
                                .show()
                            showManagedDialog(dialog)
                        }
                    }
                    addFlatRows(root, entryRows)
                }
            }
        }
        return root
    }

    private fun buildMoreTypingOptionsContent(): LinearLayout {
        val root = vertical(0, 0)

        // K2.4A: 3-tier Auto-correction confidence (Modest / Balanced / Aggressive)
        root.addView(sectionHeader("Auto-correction confidence"))
        val activeTier = KeyboardSettingsController.getAutoCorrectConfidenceTier(this)
        val tierHandles = linkedMapOf<AutoCorrectConfidenceTier, KeyboardSettingsPickers.SelectableRowHandle>()
        val tierRows = AutoCorrectConfidenceTier.entries.map { tier ->
            val handle = KeyboardSettingsPickers.selectableRowWithHandle(
                context = this,
                title = KeyboardSettingsPolicy.autoCorrectConfidenceLabel(tier),
                subtitle = KeyboardSettingsPolicy.autoCorrectConfidenceDescription(tier),
                selected = tier == activeTier,
            ) {
                KeyboardSettingsController.setAutoCorrectConfidenceTier(this, tier)
                tierHandles.forEach { (t, h) -> h.setSelectedState(t == tier) }
            }
            tierHandles[tier] = handle
            handle.row
        }
        addFlatRows(root, tierRows)

        root.addView(sectionHeader("Typing behaviour"))

        val (backspaceRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Backspace reverts autocorrect",
            subtitle = "Press Backspace immediately after an auto-replacement to restore what you typed",
            checked = KeyboardSettingsController.isBackspaceRevertsAutocorrectEnabled(this),
            switchTag = TAG_BACKSPACE_REVERTS_SWITCH,
        ) { enabled ->
            KeyboardSettingsController.setBackspaceRevertsAutocorrectEnabled(this, enabled)
        }

        val (autoCapRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Auto capitalise",
            subtitle = "Capitalise the first letter of each sentence",
            checked = KeyboardSettingsController.isAutoCapEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setAutoCapEnabled(this, enabled)
        }

        val (doubleSpaceRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Double tap space bar to add full stop",
            subtitle = "Insert a full stop followed by a space when double-tapping Space",
            checked = KeyboardSettingsController.isDoubleSpacePeriodEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setDoubleSpacePeriodEnabled(this, enabled)
        }

        val (autoSpaceRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Auto spacing",
            subtitle = "Insert spaces automatically after accepted suggestions and punctuation",
            checked = KeyboardSettingsController.isAutoSpacingEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setAutoSpacingEnabled(this, enabled)
        }

        addFlatRows(root, listOf(backspaceRow, autoCapRow, doubleSpaceRow, autoSpaceRow))
        return root
    }

    private fun buildToolbarContent(): LinearLayout {
        val root = vertical(0, 0)
        val (masterRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Show keyboard toolbar",
            subtitle = "Display quick-access tool icons beside the left Tools pill",
            checked = KeyboardSettingsController.isToolbarEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setToolbarEnabled(this, enabled)
        }
        root.addView(masterRow)

        val selectedKeys = KeyboardSettingsController.getToolbarKeys(this).toMutableList()
        val counterHeader = sectionHeader("Toolbar icons (${selectedKeys.size} / $MAX_TOOLBAR_ICONS selected)")
        root.addView(counterHeader)

        val available = KeyboardSettingsController.getAvailableToolbarKeys()
        val keyRows = available.map { key ->
            lateinit var handle: KeyboardSettingsPickers.SelectableRowHandle
            handle = KeyboardSettingsPickers.selectableRowWithHandle(
                context = this,
                title = KeyboardSettingsPolicy.toolbarKeyLabel(key),
                subtitle = null,
                selected = key in selectedKeys,
            ) {
                val nowSelected: Boolean
                if (key in selectedKeys) {
                    selectedKeys.remove(key)
                    nowSelected = false
                } else {
                    if (selectedKeys.size >= MAX_TOOLBAR_ICONS) {
                        toast("You can select up to $MAX_TOOLBAR_ICONS toolbar icons.")
                        return@selectableRowWithHandle
                    }
                    selectedKeys.add(key)
                    nowSelected = true
                }
                KeyboardSettingsController.setToolbarKeys(this, selectedKeys)
                counterHeader.text = "Toolbar icons (${selectedKeys.size} / $MAX_TOOLBAR_ICONS selected)"
                handle.setSelectedState(nowSelected)
            }
            handle.row
        }
        addFlatRows(root, keyRows)
        return root
    }

    private fun buildHighContrastContent(): LinearLayout {
        val root = vertical(0, 0)

        val (hcRow, hcToggle) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "High contrast keyboard",
            subtitle = "Override theme colors with high-visibility key palettes",
            checked = KeyboardSettingsController.isHighContrastEnabled(this),
            switchTag = TAG_HIGH_CONTRAST_SWITCH,
        ) { enabled ->
            // In-place update only: never call renderPage() so an open test keyboard never closes.
            KeyboardSettingsController.setHighContrastEnabled(this, enabled)
        }
        root.addView(hcRow)

        root.addView(sectionHeader("High-contrast palettes"))
        val currentPalette = KeyboardSettingsController.getHighContrastPalette(this)
        val palettes = HighContrastPalette.entries
        val tileHandles = linkedMapOf<HighContrastPalette, KeyboardSettingsPickers.HighContrastTileHandle>()

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
                bottomMargin = dp(12)
            }
        }
        var idx = 0
        while (idx < palettes.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                    bottomMargin = dp(10)
                }
            }
            for (col in 0 until 2) {
                if (idx < palettes.size) {
                    val palette = palettes[idx]
                    val handle = KeyboardSettingsPickers.buildHighContrastTileWithHandle(
                        context = this,
                        palette = palette,
                        spec = OneUiKeyboardPalettes.highContrastSpec(palette),
                        selected = palette == currentPalette,
                    ) {
                        // In-place selection update: never calls renderPage() so open IME stays visible.
                        KeyboardSettingsController.setHighContrastPalette(this, palette)
                        if (!hcToggle.isChecked) {
                            hcToggle.isChecked = true
                            KeyboardSettingsController.setHighContrastEnabled(this, true)
                        }
                        tileHandles.forEach { (p, h) -> h.updateSelected(p == palette) }
                    }
                    tileHandles[palette] = handle
                    handle.tile.layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                        if (col == 0) marginEnd = dp(10)
                    }
                    row.addView(handle.tile)
                    idx++
                }
            }
            grid.addView(row)
        }
        root.addView(grid)
        return root
    }

    private fun buildThemeContent(): LinearLayout {
        val root = vertical(0, 0)

        val previewHost = FrameLayout(this)
        val tileHandles = linkedMapOf<OneUiThemeMode, KeyboardSettingsPickers.ThemeModeTileHandle>()
        lateinit var refreshPreview: () -> Unit
        var refreshSavedSlots: () -> Unit = {}

        fun resolvedPreviewSpec(): OneUiPaletteSpec {
            val mode = KeyboardSettingsController.getThemeMode(this)
            val custom = KeyboardSettingsController.getCustomThemeColors(this)
            val alpha = KeyboardSettingsController.getKeyFillAlphaPercent(this)
            return OneUiKeyboardPalettes.oneUiSpec(
                mode = mode,
                isSystemNight = isSystemNight(),
                customColors = custom,
                keyCapStyle = custom.keyCapStyle,
                keyFillAlphaPercent = alpha,
            )
        }

        fun updateThemeTileSelection(selectedMode: OneUiThemeMode) {
            tileHandles.forEach { (mode, handle) ->
                handle.updateSelected(mode == selectedMode)
            }
        }

        /**
         * Ensures any Custom Studio edit smart-seeds untouched custom slots from the currently
         * active stock preset (if not yet customized), activates OneUiThemeMode.CUSTOM, updates
         * the 6 visual theme tiles directly, and live-refreshes the miniature preview.
         */
        fun editCustomStudio(transform: (CustomThemeColors) -> CustomThemeColors) {
            val activeMode = KeyboardSettingsController.getThemeMode(this)
            val baseCustom = KeyboardSettingsPolicy.seedCustomColorsFromPreset(
                activeMode = activeMode,
                isSystemNight = isSystemNight(),
                currentCustom = KeyboardSettingsController.getCustomThemeColors(this),
            )
            val updated = transform(baseCustom).normalized()
            KeyboardSettingsController.setCustomThemeColors(this, updated)
            if (KeyboardSettingsController.getThemeMode(this) != OneUiThemeMode.CUSTOM) {
                KeyboardSettingsController.setThemeMode(this, OneUiThemeMode.CUSTOM)
            }
            updateThemeTileSelection(OneUiThemeMode.CUSTOM)
            refreshPreview()
        }

        // 3x2 visual theme mode tile grid (all 6 OneUiThemeMode values, zero orphans)
        root.addView(sectionHeader("Themes"))
        val modes = OneUiThemeMode.entries
        val activeMode = KeyboardSettingsController.getThemeMode(this)
        val currentCustom = KeyboardSettingsController.getCustomThemeColors(this)
        val currentAlpha = KeyboardSettingsController.getKeyFillAlphaPercent(this)

        val tileGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
                bottomMargin = dp(8)
            }
        }
        var mIdx = 0
        while (mIdx < modes.size) {
            val gridRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                    bottomMargin = dp(10)
                }
            }
            for (col in 0 until 2) {
                if (mIdx < modes.size) {
                    val mode = modes[mIdx]
                    val tileSpec = OneUiKeyboardPalettes.oneUiSpec(
                        mode = mode,
                        isSystemNight = isSystemNight(),
                        customColors = currentCustom,
                        keyCapStyle = currentCustom.keyCapStyle,
                        keyFillAlphaPercent = currentAlpha,
                    )
                    val handle = KeyboardSettingsPickers.buildThemeModeTile(
                        context = this,
                        mode = mode,
                        spec = tileSpec,
                        selected = mode == activeMode,
                    ) {
                        KeyboardSettingsController.setThemeMode(this, mode)
                        updateThemeTileSelection(mode)
                        refreshPreview()
                        refreshSavedSlots()
                    }
                    tileHandles[mode] = handle
                    handle.tile.layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                        if (col == 0) marginEnd = dp(10)
                    }
                    gridRow.addView(handle.tile)
                    mIdx++
                }
            }
            tileGrid.addView(gridRow)
        }
        root.addView(tileGrid)

        // Flagship Theme Park Color Blending Studio
        root.addView(sectionHeader("Theme Park Color Studio"))
        root.addView(previewHost)

        val tabHost = FrameLayout(this)
        val editorHost = FrameLayout(this)

        refreshPreview = {
            previewHost.removeAllViews()
            previewHost.addView(
                KeyboardSettingsPickers.buildThemePreviewCard(
                    context = this,
                    spec = resolvedPreviewSpec(),
                    hasBorders = KeyboardSettingsController.isKeyBordersEnabled(this),
                ),
            )
        }

        lateinit var renderEditorTab: () -> Unit

        // Horizontal 1-tap quick-starter palette strip
        val starterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(20), dp(2), dp(20), dp(10))
        }
        KeyboardSettingsPolicy.QUICK_PALETTE_PRESETS.forEachIndexed { idx, preset ->
            val chip = KeyboardSettingsPickers.buildQuickPaletteChip(this, preset) {
                KeyboardSettingsController.setCustomThemeColors(this, preset.colors)
                KeyboardSettingsController.setThemeMode(this, OneUiThemeMode.CUSTOM)
                updateThemeTileSelection(OneUiThemeMode.CUSTOM)
                refreshPreview()
                renderEditorTab()
                refreshSavedSlots()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply {
                    if (idx < KeyboardSettingsPolicy.QUICK_PALETTE_PRESETS.lastIndex) {
                        marginEnd = dp(8)
                    }
                }
            }
            starterRow.addView(chip)
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(starterRow)
        })

        fun currentPaletteForSlotSave(): CustomThemeColors =
            KeyboardSettingsPolicy.seedCustomColorsFromPreset(
                activeMode = KeyboardSettingsController.getThemeMode(this),
                isSystemNight = isSystemNight(),
                currentCustom = KeyboardSettingsController.getCustomThemeColors(this),
            ).normalized()

        fun saveCurrentToSlot(slotIndex: Int) {
            val colorsToSave = currentPaletteForSlotSave()
            KeyboardSettingsController.saveCustomThemeSlot(this, slotIndex, colorsToSave)
            KeyboardSettingsController.setCustomThemeColors(this, colorsToSave)
            if (KeyboardSettingsController.getThemeMode(this) != OneUiThemeMode.CUSTOM) {
                KeyboardSettingsController.setThemeMode(this, OneUiThemeMode.CUSTOM)
            }
            updateThemeTileSelection(OneUiThemeMode.CUSTOM)
            refreshPreview()
            renderEditorTab()
            refreshSavedSlots()
            toast("Saved to Slot ${slotIndex + 1}")
        }

        val savedSlotsHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(4), dp(20), dp(6))
        }
        savedSlotsHeader.addView(TextView(this).apply {
            text = "Saved slots"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(attrColor(android.R.attr.textColorSecondary))
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        })
        val saveCurrentBtn = KeyboardSettingsPickers.buildPillButton(
            context = this,
            label = "Save current",
            primary = false,
        ) {
            val slots = KeyboardSettingsController.getCustomThemeSlots(this)
            val activeSlot = KeyboardSettingsController.getActiveCustomThemeSlot(this)
            val items = (0 until KeyboardSettingsController.CUSTOM_THEME_SLOT_COUNT).map { idx ->
                val stateLabel = if (slots[idx] != null) "Saved" else "Empty"
                "Slot ${idx + 1} ($stateLabel)"
            }
            showManagedDialog(
                OneUiComponents.flatSingleChoiceDialog(
                    context = this,
                    title = "Save current theme",
                    items = items,
                    checkedIndex = if (activeSlot in 0 until KeyboardSettingsController.CUSTOM_THEME_SLOT_COUNT) activeSlot else 0,
                ) { chosenIndex ->
                    saveCurrentToSlot(chosenIndex)
                },
            )
        }.apply {
            tag = TAG_SAVE_CUSTOM_SLOT_BTN
            setPadding(dp(14), dp(6), dp(14), dp(6))
            textSize = 12.5f
        }
        savedSlotsHeader.addView(saveCurrentBtn)
        root.addView(savedSlotsHeader)

        val savedSlotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(20), 0, dp(20), dp(10))
        }
        refreshSavedSlots = {
            savedSlotsRow.removeAllViews()
            val slots = KeyboardSettingsController.getCustomThemeSlots(this)
            val activeSlot = if (KeyboardSettingsController.getThemeMode(this) == OneUiThemeMode.CUSTOM) {
                KeyboardSettingsController.getActiveCustomThemeSlot(this)
            } else {
                -1
            }
            for (slotIdx in 0 until KeyboardSettingsController.CUSTOM_THEME_SLOT_COUNT) {
                val slot = slots.getOrNull(slotIdx)
                val chip = KeyboardSettingsPickers.buildCustomThemeSlotChip(
                    context = this,
                    slotIndex = slotIdx,
                    slot = slot,
                    active = (slot != null && slotIdx == activeSlot),
                    onClick = {
                        if (slot == null) {
                            saveCurrentToSlot(slotIdx)
                        } else {
                            KeyboardSettingsController.loadCustomThemeSlot(this, slotIdx)
                            updateThemeTileSelection(OneUiThemeMode.CUSTOM)
                            refreshPreview()
                            renderEditorTab()
                            refreshSavedSlots()
                        }
                    },
                    onLongClick = if (slot != null) {
                        {
                            val dialog = AlertDialog.Builder(this)
                                .setTitle("Slot ${slotIdx + 1}")
                                .setItems(arrayOf("Overwrite with current", "Clear slot")) { _, which ->
                                    when (which) {
                                        0 -> saveCurrentToSlot(slotIdx)
                                        1 -> {
                                            KeyboardSettingsController.clearCustomThemeSlot(this, slotIdx)
                                            refreshSavedSlots()
                                            toast("Cleared Slot ${slotIdx + 1}")
                                        }
                                    }
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                            showManagedDialog(dialog)
                        }
                    } else {
                        null
                    },
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                        if (slotIdx < KeyboardSettingsController.CUSTOM_THEME_SLOT_COUNT - 1) {
                            marginEnd = dp(6)
                        }
                    }
                }
                savedSlotsRow.addView(chip)
            }
        }
        root.addView(savedSlotsRow)
        refreshSavedSlots()

        // Auto-balance contrast toggle row with visible circular CobaltRingToggleView
        lateinit var autoBalanceToggleRef: OneUiComponents.CobaltRingToggleView
        val (autoBalanceRow, autoBalanceToggle) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Auto-balance contrast",
            subtitle = "Auto-tune label, functional key, and border readability for your surface & keys",
            checked = KeyboardSettingsController.isAutoBalanceContrastEnabled(this),
            switchTag = TAG_AUTO_BALANCE_CONTRAST_TOGGLE,
        ) { enabled ->
            KeyboardSettingsController.setAutoBalanceContrastEnabled(this, enabled)
            autoBalanceToggleRef.isChecked = KeyboardSettingsController.isAutoBalanceContrastEnabled(this)
            if (enabled) {
                editCustomStudio { base -> KeyboardSettingsPolicy.autoBalanceContrast(base) }
                renderEditorTab()
                autoBalanceToggleRef.isChecked = KeyboardSettingsController.isAutoBalanceContrastEnabled(this)
                toast("Contrast auto-balanced for readability")
            }
        }
        autoBalanceToggleRef = autoBalanceToggle
        autoBalanceRow.tag = TAG_AUTO_BALANCE_CONTRAST
        root.addView(autoBalanceRow)
        root.addView(hairlineDivider(24, 24))
        root.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(10)) })

        renderEditorTab = {
            autoBalanceToggle.isChecked = KeyboardSettingsController.isAutoBalanceContrastEnabled(this)
            tabHost.removeAllViews()
            tabHost.addView(
                KeyboardSettingsPickers.buildTwoPillTabToggle(
                    context = this,
                    leftLabel = "Color",
                    rightLabel = "Key Style",
                    selectedIndex = selectedThemeTab,
                ) { nextTab ->
                    if (selectedThemeTab != nextTab) {
                        selectedThemeTab = nextTab
                        renderEditorTab()
                    }
                },
            )

            editorHost.removeAllViews()
            if (selectedThemeTab == 0) {
                val colorList = vertical(0, 0)
                val custom = KeyboardSettingsController.getCustomThemeColors(this)

                data class ColorSlotSpec(
                    val label: String,
                    val color: Int,
                    val supportsGradient: Boolean,
                    val endColor: Int,
                    val gradientEnabled: Boolean,
                    val applyResult: (CustomThemeColors, KeyboardColorStudioSheet.ColorStudioResult) -> CustomThemeColors,
                )

                val slots = listOf(
                    ColorSlotSpec(
                        label = "Surface",
                        color = custom.surface,
                        supportsGradient = true,
                        endColor = custom.surfaceEndColor,
                        gradientEnabled = custom.surfaceGradientEnabled,
                    ) { c, r ->
                        c.copy(
                            surface = r.color,
                            surfaceEndColor = if (r.gradientEnabled) r.endColor else r.color,
                            surfaceGradientEnabled = r.gradientEnabled,
                            gradientAngleDegrees = if (r.gradientEnabled) r.gradientAngleDegrees else c.gradientAngleDegrees,
                        )
                    },
                    ColorSlotSpec(
                        label = "Key fill",
                        color = custom.keyFill,
                        supportsGradient = true,
                        endColor = custom.keyFillEndColor,
                        gradientEnabled = custom.keyFillGradientEnabled,
                    ) { c, r ->
                        c.copy(
                            keyFill = r.color,
                            keyFillEndColor = if (r.gradientEnabled) r.endColor else r.color,
                            keyFillGradientEnabled = r.gradientEnabled,
                            gradientAngleDegrees = if (r.gradientEnabled) r.gradientAngleDegrees else c.gradientAngleDegrees,
                        )
                    },
                    ColorSlotSpec(
                        label = "Label",
                        color = custom.label,
                        supportsGradient = false,
                        endColor = custom.label,
                        gradientEnabled = false,
                    ) { c, r -> c.copy(label = r.color) },
                    ColorSlotSpec(
                        label = "Functional key",
                        color = custom.functionalKey,
                        supportsGradient = false,
                        endColor = custom.functionalKey,
                        gradientEnabled = false,
                    ) { c, r -> c.copy(functionalKey = r.color) },
                    ColorSlotSpec(
                        label = "Border",
                        color = custom.border,
                        supportsGradient = false,
                        endColor = custom.border,
                        gradientEnabled = false,
                    ) { c, r -> c.copy(border = r.color) },
                    ColorSlotSpec(
                        label = "Accent",
                        color = custom.accent,
                        supportsGradient = false,
                        endColor = custom.accent,
                        gradientEnabled = false,
                    ) { c, r -> c.copy(accent = r.color) },
                )

                val slotViews = slots.map { slot ->
                    KeyboardSettingsPickers.buildColorSwatchRow(
                        context = this,
                        label = slot.label,
                        colorInt = slot.color,
                        gradientEndColor = if (slot.gradientEnabled) slot.endColor else null,
                        gradientAngleDegrees = custom.gradientAngleDegrees,
                    ) {
                        val latest = KeyboardSettingsPolicy.seedCustomColorsFromPreset(
                            activeMode = KeyboardSettingsController.getThemeMode(this),
                            isSystemNight = isSystemNight(),
                            currentCustom = KeyboardSettingsController.getCustomThemeColors(this),
                        )
                        val initialColor = when (slot.label) {
                            "Surface" -> latest.surface
                            "Key fill" -> latest.keyFill
                            "Label" -> latest.label
                            "Functional key" -> latest.functionalKey
                            "Border" -> latest.border
                            else -> latest.accent
                        }
                        val initialEnd = when (slot.label) {
                            "Surface" -> latest.surfaceEndColor
                            "Key fill" -> latest.keyFillEndColor
                            else -> initialColor
                        }
                        val initialGradOn = when (slot.label) {
                            "Surface" -> latest.surfaceGradientEnabled
                            "Key fill" -> latest.keyFillGradientEnabled
                            else -> false
                        }
                        showManagedSheet(
                            KeyboardColorStudioSheet.show(
                                context = this,
                                title = "${slot.label} color",
                                initialColor = initialColor,
                                supportsGradient = slot.supportsGradient,
                                initialEndColor = initialEnd,
                                initialGradientEnabled = initialGradOn,
                                initialGradientAngleDegrees = latest.gradientAngleDegrees,
                            ) { result ->
                                val isAutoBalanceOn = KeyboardSettingsController.isAutoBalanceContrastEnabled(this)
                                val manualContrastOverride = slot.label == "Label" ||
                                    slot.label == "Functional key" ||
                                    slot.label == "Border"
                                val surfaceOrKeyEdited = slot.label == "Surface" || slot.label == "Key fill"
                                if (isAutoBalanceOn && manualContrastOverride) {
                                    KeyboardSettingsController.setAutoBalanceContrastEnabled(this, false)
                                    autoBalanceToggle.isChecked = false
                                }
                                editCustomStudio { base ->
                                    val edited = slot.applyResult(base, result)
                                    if (isAutoBalanceOn && surfaceOrKeyEdited) {
                                        KeyboardSettingsPolicy.autoBalanceContrast(edited)
                                    } else {
                                        edited
                                    }
                                }
                                renderEditorTab()
                            },
                        )
                    }
                }
                addFlatRows(colorList, slotViews)
                editorHost.addView(colorList)
            } else {
                val styleHost = vertical(0, 0)
                val currentStyle = KeyboardSettingsController.getKeyCapStyle(this)
                val previewSpec = resolvedPreviewSpec()
                val chipGrid = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                        marginStart = dp(20)
                        marginEnd = dp(20)
                        bottomMargin = dp(8)
                    }
                }
                val styles = OneUiKeyCapStyle.entries
                var sIdx = 0
                while (sIdx < styles.size) {
                    val remaining = styles.size - sIdx
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                            bottomMargin = dp(8)
                        }
                    }
                    if (remaining == 1) {
                        // Span the 7th tile (Outlined pill) cleanly full-width across the bottom row (zero orphan gap).
                        val style = styles[sIdx]
                        row.addView(
                            KeyboardSettingsPickers.buildKeyCapStyleChip(
                                context = this,
                                style = style,
                                spec = previewSpec,
                                selected = style == currentStyle,
                            ) {
                                editCustomStudio { base -> base.copy(keyCapStyle = style) }
                                renderEditorTab()
                            }.apply {
                                layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
                            },
                        )
                        sIdx++
                    } else {
                        for (col in 0 until 2) {
                            val style = styles[sIdx]
                            row.addView(
                                KeyboardSettingsPickers.buildKeyCapStyleChip(
                                    context = this,
                                    style = style,
                                    spec = previewSpec,
                                    selected = style == currentStyle,
                                ) {
                                    editCustomStudio { base -> base.copy(keyCapStyle = style) }
                                    renderEditorTab()
                                }.apply {
                                    layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                                        if (col == 0) marginEnd = dp(8)
                                    }
                                },
                            )
                            sIdx++
                        }
                    }
                    chipGrid.addView(row)
                }
                styleHost.addView(chipGrid)

                styleHost.addView(hairlineDivider(24, 24))
                val currentAlphaVal = KeyboardSettingsController.getKeyFillAlphaPercent(this)
                styleHost.addView(
                    KeyboardSettingsPickers.buildSliderControl(
                        context = this,
                        label = "Key fill transparency",
                        valueText = "$currentAlphaVal%",
                        min = CustomThemeColors.MIN_ALPHA_PERCENT,
                        max = CustomThemeColors.MAX_ALPHA_PERCENT,
                        current = currentAlphaVal,
                        enabled = true,
                        stepDelta = 5,
                    ) { nextAlpha ->
                        editCustomStudio { base -> base.copy(keyFillAlphaPercent = nextAlpha) }
                    },
                )
                styleHost.addView(hairlineDivider(24, 24))
                val (glowRow, _) = KeyboardSettingsPickers.switchRow(
                    context = this,
                    title = "Key-press accent glow",
                    subtitle = "Add a subtle accent glow around keys when pressed",
                    checked = KeyboardSettingsController.isKeyPressAccentGlowEnabled(this),
                    switchTag = TAG_KEY_PRESS_ACCENT_GLOW_TOGGLE,
                ) { enabled ->
                    KeyboardSettingsController.setKeyPressAccentGlowEnabled(this, enabled)
                }
                glowRow.tag = TAG_KEY_PRESS_ACCENT_GLOW_ROW
                styleHost.addView(glowRow)
                editorHost.addView(styleHost)
            }
        }

        refreshPreview()
        renderEditorTab()
        root.addView(tabHost)
        root.addView(editorHost)
        return root
    }

    private fun buildModeContent(): LinearLayout {
        val root = vertical(0, 0)

        root.addView(sectionHeader("Portrait view"))
        val currentPortrait = KeyboardSettingsController.getPortraitMode(this)
        val portraitHandles = linkedMapOf<PortraitKeyboardMode, KeyboardSettingsPickers.SelectableRowHandle>()
        val portraitRows = PortraitKeyboardMode.entries.map { mode ->
            val handle = KeyboardSettingsPickers.selectableRowWithHandle(
                context = this,
                title = KeyboardSettingsPolicy.portraitModeLabel(mode),
                selected = mode == currentPortrait,
            ) {
                KeyboardSettingsController.setPortraitMode(this, mode)
                portraitHandles.forEach { (m, h) -> h.setSelectedState(m == mode) }
            }
            portraitHandles[mode] = handle
            handle.row
        }
        addFlatRows(root, portraitRows)

        root.addView(sectionHeader("Landscape view"))
        val currentLandscape = KeyboardSettingsController.getLandscapeMode(this)
        val landscapeHandles = linkedMapOf<LandscapeKeyboardMode, KeyboardSettingsPickers.SelectableRowHandle>()
        val landscapeRows = LandscapeKeyboardMode.entries.map { mode ->
            val handle = KeyboardSettingsPickers.selectableRowWithHandle(
                context = this,
                title = KeyboardSettingsPolicy.landscapeModeLabel(mode),
                selected = mode == currentLandscape,
            ) {
                KeyboardSettingsController.setLandscapeMode(this, mode)
                landscapeHandles.forEach { (m, h) -> h.setSelectedState(m == mode) }
            }
            landscapeHandles[mode] = handle
            handle.row
        }
        addFlatRows(root, landscapeRows)
        return root
    }

    private fun buildSizeAndTransparencyContent(): LinearLayout {
        val root = vertical(0, 0)

        root.addView(
            explainer(
                "Choose a transparency style below, tap Show keyboard to adjust size and transparency directly on the keyboard, and freely drag Floating or Full float keyboards over the TEST bar by their bottom handle.",
            ),
        )

        root.addView(sectionHeader("Transparency style"))
        val styleSelectorHandle = KeyboardSettingsPickers.buildThreePillStyleSelectorWithHandle(
            context = this,
            selected = KeyboardSettingsController.getTransparencyStyle(this),
        ) { style ->
            // In-place update only: never call renderPage() so an open keyboard stays visible.
            KeyboardSettingsController.setTransparencyStyle(this, style)
        }
        sizeStyleSelectorHandle = styleSelectorHandle
        root.addView(styleSelectorHandle.container)
        root.addView(hairlineDivider(24, 24))

        val testStrip = KeyboardSettingsPickers.buildSizeTestStrip(this)
        sizeTestStripView = testStrip
        root.addView(testStrip)

        return root
    }

    private fun buildSizeBottomShowKeyboardBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(OneUiComponents.resColor(this@KeyboardSettingsActivity, R.color.oneui_canvas))
            setPadding(dp(24), dp(10), dp(24), dp(14))
        }

        // Hidden 1x1 focusable EditText so tapping "Show keyboard" or "Activate" reliably opens the live IME.
        val resizeTargetInput = EditText(this).apply {
            tag = TAG_SIZE_RESIZE_INPUT
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(Color.TRANSPARENT)
            isCursorVisible = false
            layoutParams = LinearLayout.LayoutParams(1, 1)
        }
        sizeResizeInput = resizeTargetInput
        bar.addView(resizeTargetInput)

        val showKeyboardBtn = KeyboardSettingsPickers.buildPillButton(
            context = this,
            label = "Show keyboard",
            primary = false,
        ) {
            RhemaLatinIME.requestResizeMode(true)
            openSizeResizeKeyboard()
        }.apply {
            tag = TAG_SHOW_RESIZE_KEYBOARD_BTN
        }
        bar.addView(showKeyboardBtn)
        return bar
    }

    private fun openSizeResizeKeyboard() {
        val input = sizeResizeInput ?: return
        input.requestFocus()
        runCatching {
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun buildLayoutContent(): LinearLayout {
        val root = vertical(0, 0)

        val (numberRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Number keys (1\u20130 row)",
            subtitle = "Show a dedicated number row above the letters",
            checked = KeyboardSettingsController.isNumberRowEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setNumberRowEnabled(this, enabled)
        }

        val (bordersRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Key borders",
            subtitle = "Show distinct outlines around keys",
            checked = KeyboardSettingsController.isKeyBordersEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setKeyBordersEnabled(this, enabled)
        }

        val (hintsRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Show key hints",
            subtitle = "Display secondary symbols on key corners",
            checked = KeyboardSettingsController.isKeyHintsEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setKeyHintsEnabled(this, enabled)
        }

        addFlatRows(root, listOf(numberRow, bordersRow, hintsRow))
        return root
    }

    private fun buildFontSizeContent(): LinearLayout {
        val root = vertical(0, 0)
        val fontPct = (KeyboardSettingsController.getFontSizeScale(this) * 100f).roundToInt()
        val initialEmojiTier = KeyboardSettingsController.getEmojiSizeTier(this)

        val sampleText = TextView(this).apply {
            text = "Aa Bb Cc 123"
            textSize = 18f * (fontPct / 100f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(attrColor(android.R.attr.textColorPrimary))
            setPadding(dp(24), dp(24), dp(24), dp(12))
        }
        root.addView(sampleText)
        root.addView(hairlineDivider(24, 24))

        val fontSliderHandle = KeyboardSettingsPickers.buildSliderControlWithHandle(
            context = this,
            label = "Font size",
            valueText = "$fontPct%",
            min = 80,
            max = 130,
            current = fontPct,
            enabled = true,
            stepDelta = 5,
        ) { pct ->
            sampleText.textSize = 18f * (pct / 100f)
            KeyboardSettingsController.setFontSizeScale(this, pct / 100f)
        }
        root.addView(fontSliderHandle.container)
        root.addView(hairlineDivider(24, 24))

        root.addView(sectionHeader("Emoji size"))
        val emojiSampleText = TextView(this).apply {
            tag = TAG_EMOJI_SIZE_PREVIEW
            text = "\uD83D\uDE00  \uD83C\uDF89  \u2764\uFE0F  \uD83D\uDD25"
            textSize = 22f * initialEmojiTier.scale
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        root.addView(emojiSampleText)

        val emojiSizeHandle = KeyboardSettingsPickers.buildFourPillEmojiSizeSelectorWithHandle(
            context = this,
            selected = initialEmojiTier,
        ) { tier ->
            emojiSampleText.textSize = 22f * tier.scale
            KeyboardSettingsController.setEmojiSizeTier(this, tier)
        }
        root.addView(emojiSizeHandle.container)
        root.addView(hairlineDivider(24, 24))

        // Inline non-closing Reset: updates slider, emoji pills, and previews IN-PLACE so open IME never dismisses.
        val resetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(24), dp(14), dp(24), dp(16))
        }
        resetRow.addView(
            KeyboardSettingsPickers.buildPillButton(this, "Reset") {
                KeyboardSettingsController.setFontSizeScale(this, 1.0f)
                KeyboardSettingsController.setEmojiSizeTier(this, EmojiSizeTier.DEFAULT)
                sampleText.textSize = 18f
                fontSliderHandle.setValueSilently(100)
                emojiSampleText.textSize = 22f * EmojiSizeTier.DEFAULT.scale
                emojiSizeHandle.setSelectedSilently(EmojiSizeTier.DEFAULT)
            }.apply {
                tag = TAG_FONT_SIZE_RESET_BTN
            },
        )
        root.addView(resetRow)
        return root
    }

    private fun buildSwipeControlsContent(): LinearLayout {
        val root = vertical(0, 0)
        root.addView(
            explainer("Glide typing is disabled. Choose how swiping across the space bar behaves."),
        )

        val cursorEnabled = KeyboardSettingsController.isSpacebarCursorControlEnabled(this)
        lateinit var cursorHandle: KeyboardSettingsPickers.SelectableRowHandle
        lateinit var noneHandle: KeyboardSettingsPickers.SelectableRowHandle

        cursorHandle = KeyboardSettingsPickers.selectableRowWithHandle(
            context = this,
            title = "Cursor control",
            subtitle = "Swipe across the space bar to move the cursor",
            selected = cursorEnabled,
        ) {
            KeyboardSettingsController.setSpacebarCursorControlEnabled(this, true)
            cursorHandle.setSelectedState(true)
            noneHandle.setSelectedState(false)
        }
        noneHandle = KeyboardSettingsPickers.selectableRowWithHandle(
            context = this,
            title = "None",
            subtitle = "Disable swipe gestures",
            selected = !cursorEnabled,
        ) {
            KeyboardSettingsController.setSpacebarCursorControlEnabled(this, false)
            cursorHandle.setSelectedState(false)
            noneHandle.setSelectedState(true)
        }

        addFlatRows(root, listOf(cursorHandle.row, noneHandle.row))
        return root
    }

    private fun buildResetContent(): LinearLayout {
        val root = vertical(0, 0)

        val resetSettingsRow = settingsRow(
            title = "Reset keyboard settings",
            subtitle = "Restore Rhema Cadence theme, toolbar, layout, and typing defaults",
        ) {
            val dialog = AlertDialog.Builder(this)
                .setTitle("Reset keyboard settings?")
                .setMessage("All keyboard themes, toolbar icons, size, and typing options will return to their defaults.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset") { _, _ ->
                    KeyboardSettingsController.resetKeyboardSettings(this)
                    toast("Keyboard settings reset to defaults")
                    navigateBack()
                }
                .show()
            showManagedDialog(dialog)
        }

        val eraseRow = settingsRow(
            title = "Erase personalised predictions",
            subtitle = "Delete learned words and typing history from this device",
        ) {
            val dialog = AlertDialog.Builder(this)
                .setTitle("Erase personalised predictions?")
                .setMessage("All learned words and typing history used for predictions will be permanently erased.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Erase") { _, _ ->
                    KeyboardSettingsController.erasePersonalizedPredictions(this)
                    toast("Personalised predictions erased")
                }
                .show()
            showManagedDialog(dialog)
        }

        addFlatRows(root, listOf(resetSettingsRow, eraseRow))
        return root
    }

    private fun onScreenshotAutoCaptureToggled(
        requestedEnabled: Boolean,
        row: LinearLayout,
        toggle: OneUiComponents.CobaltRingToggleView,
    ) {
        if (!requestedEnabled) {
            KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, false)
            val state = ScreenshotPermissionHelper.getAccessState(this)
            row.findViewWithTag<TextView>("subtitle")?.text =
                KeyboardSettingsPolicy.screenshotAutoCaptureSubtitle(false, state)
            return
        }

        when (val state = ScreenshotPermissionHelper.getAccessState(this)) {
            ScreenshotAccessState.FULL_GRANTED -> {
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, true)
                toggle.isChecked = true
                row.findViewWithTag<TextView>("subtitle")?.text =
                    KeyboardSettingsPolicy.screenshotAutoCaptureSubtitle(true, state)
            }
            ScreenshotAccessState.PARTIAL_LIMITED -> {
                toggle.isChecked = false
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, false)
                row.findViewWithTag<TextView>("subtitle")?.text =
                    KeyboardSettingsPolicy.screenshotAutoCaptureSubtitle(false, state)
                showScreenshotPartialAccessDialog()
            }
            ScreenshotAccessState.DENIED -> {
                toggle.isChecked = false
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, false)
                val required = ScreenshotPermissionHelper.requiredRuntimePermissions()
                val shouldShowRationale = required.any {
                    ActivityCompat.shouldShowRequestPermissionRationale(this, it)
                }
                if (hasRequestedScreenshotPermission && !shouldShowRationale) {
                    showScreenshotDeniedSettingsDialog()
                } else {
                    hasRequestedScreenshotPermission = true
                    screenshotPermissionLauncher.launch(required)
                }
            }
        }
    }

    internal fun handleScreenshotPermissionResult() {
        when (ScreenshotPermissionHelper.getAccessState(this)) {
            ScreenshotAccessState.FULL_GRANTED -> {
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, true)
                toast("Auto-detect screenshots enabled")
                refreshRootScreenPreservingScroll()
            }
            ScreenshotAccessState.PARTIAL_LIMITED -> {
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, false)
                refreshRootScreenPreservingScroll()
                showScreenshotPartialAccessDialog()
            }
            ScreenshotAccessState.DENIED -> {
                hasRequestedScreenshotPermission = true
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, false)
                refreshRootScreenPreservingScroll()
            }
        }
    }

    private fun refreshRootScreenPreservingScroll() {
        if (currentPage == Page.ROOT) {
            captureRootScrollY()
            renderPage(Page.ROOT, restoreRootScroll = true)
        }
    }

    private fun showScreenshotPartialAccessDialog() {
        val dialog = AlertDialog.Builder(this)
            .setTitle("Allow all photos for screenshots")
            .setMessage(
                "Android's limited photo access only exposes already-selected items and will not auto-detect future screenshots.\n\n" +
                    "Open App Settings and choose Permissions \u2192 Photos and videos \u2192 Always allow all.",
            )
            .setPositiveButton("Open App Settings") { _, _ ->
                openAppDetailsSettingsForScreenshot()
            }
            .setNeutralButton("Manage access") { _, _ ->
                hasRequestedScreenshotPermission = true
                screenshotPermissionLauncher.launch(ScreenshotPermissionHelper.requiredRuntimePermissions())
            }
            .setNegativeButton("Cancel", null)
            .show()
        showManagedDialog(dialog)
    }

    private fun showScreenshotDeniedSettingsDialog() {
        val dialog = AlertDialog.Builder(this)
            .setTitle("Photos permission required")
            .setMessage(
                "To auto-detect new screenshots for 1-tap Paste, open App Settings and allow Photos and videos access.",
            )
            .setPositiveButton("Open App Settings") { _, _ ->
                openAppDetailsSettingsForScreenshot()
            }
            .setNegativeButton("Cancel", null)
            .show()
        showManagedDialog(dialog)
    }

    private fun openAppDetailsSettingsForScreenshot() {
        pendingEnableScreenshotAfterSettings = true
        val intent = Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
        runCatching { startActivity(intent) }
    }

    companion object {
        private const val STATE_PAGE = "keyboard_settings_page"
        private const val STATE_THEME_TAB = "keyboard_settings_theme_tab"
        private const val STATE_ROOT_SCROLL_Y = "keyboard_settings_root_scroll_y"
        private const val STATE_HAS_REQUESTED_SCREENSHOT_PERMISSION = "keyboard_settings_has_requested_screenshot_perm"
        private const val STATE_PENDING_ENABLE_SCREENSHOT_AFTER_SETTINGS = "keyboard_settings_pending_enable_screenshot"

        const val TAG_ENGINE_STATUS_FOOTER = "keyboard_engine_status_footer"
        const val TAG_THEME_ROW = "keyboard_theme_row"
        const val TAG_HIGH_CONTRAST_SWITCH = "keyboard_hc_switch"
        const val TAG_PREDICTIVE_TEXT_SWITCH = "keyboard_predictive_switch"
        const val TAG_AUTO_REPLACE_SWITCH = "keyboard_auto_replace_switch"
        const val TAG_BACKSPACE_REVERTS_SWITCH = "keyboard_backspace_reverts_switch"
        const val TAG_SCREENSHOT_AUTO_CAPTURE_ROW = "keyboard_screenshot_auto_capture_row"
        const val TAG_SCREENSHOT_AUTO_CAPTURE_TOGGLE = "keyboard_screenshot_auto_capture_toggle"
        const val TAG_AI_IDLE_WRITING_CHECK_TOGGLE = "keyboard_ai_idle_writing_check_toggle"
        const val TAG_SCREENSHOT_PARTIAL_WARNING_ROW = "keyboard_screenshot_partial_warning_row"
        const val TAG_SHOW_RESIZE_KEYBOARD_BTN = "keyboard_show_resize_btn"
        const val TAG_SIZE_RESIZE_INPUT = "keyboard_size_resize_input"
        const val TAG_SIZE_TRANSPARENCY_STYLE_SELECTOR = "keyboard_size_transparency_style_selector"
        const val TAG_SIZE_STYLE_FROSTED = "keyboard_size_style_frosted"
        const val TAG_SIZE_STYLE_OUTLINED = "keyboard_size_style_outlined"
        const val TAG_SIZE_STYLE_MINIMAL = "keyboard_size_style_minimal"
        const val TAG_SIZE_TEST_STRIP = "keyboard_size_test_strip"
        const val TAG_SIZE_RESET_BTN = "keyboard_size_reset_btn"
        const val TAG_FONT_SIZE_RESET_BTN = "keyboard_font_size_reset_btn"
        const val TAG_EMOJI_SIZE_SELECTOR = "keyboard_emoji_size_selector"
        const val TAG_EMOJI_SIZE_PREVIEW = "keyboard_emoji_size_preview"
        const val TAG_EMOJI_SIZE_SMALL = "keyboard_emoji_size_small"
        const val TAG_EMOJI_SIZE_DEFAULT = "keyboard_emoji_size_default"
        const val TAG_EMOJI_SIZE_LARGE = "keyboard_emoji_size_large"
        const val TAG_EMOJI_SIZE_XL = "keyboard_emoji_size_xl"
        const val TAG_STICKY_TEST_BAR = "keyboard_sticky_test_bar"
        const val TAG_STICKY_TEST_INPUT = "keyboard_sticky_test_input"
        const val TAG_AUTO_BALANCE_CONTRAST = "keyboard_auto_balance_contrast"
        const val TAG_AUTO_BALANCE_CONTRAST_TOGGLE = "keyboard_auto_balance_contrast_toggle"
        const val TAG_VIBRATION_LEVEL_ROW = "keyboard_vibration_level_row"
        const val TAG_SAVE_CUSTOM_SLOT_BTN = "keyboard_save_custom_slot_btn"
        const val TAG_CUSTOM_SLOT_PREFIX = "keyboard_custom_slot_"
        const val TAG_KEY_PRESS_ACCENT_GLOW_ROW = "keyboard_key_press_accent_glow_row"
        const val TAG_KEY_PRESS_ACCENT_GLOW_TOGGLE = "keyboard_key_press_accent_glow_toggle"
        const val TAG_PREVIEW_TOOLBAR_SPACER = "keyboard_preview_toolbar_spacer"
        const val TAG_VOICE_AI_ENGINES_ROW = "keyboard_voice_ai_engines_row"

        fun mainRowSubtitle(context: Context): String = runCatching {
            val lang = KeyboardSettingsPolicy.languageLabel(
                KeyboardSettingsController.getActiveLanguageTag(context),
            )
            val styleSummary = if (KeyboardSettingsController.isHighContrastEnabled(context)) {
                val palette = KeyboardSettingsPolicy.highContrastPaletteLabel(
                    KeyboardSettingsController.getHighContrastPalette(context),
                )
                "High contrast ($palette)"
            } else {
                KeyboardSettingsPolicy.themeModeLabel(
                    KeyboardSettingsController.getThemeMode(context),
                )
            }
            "$lang \u00b7 $styleSummary"
        }.getOrElse {
            "Themes, layout, toolbar, and smart typing"
        }
    }
}
