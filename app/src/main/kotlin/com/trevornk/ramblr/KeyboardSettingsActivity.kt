package com.trevornk.ramblr

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.yeshua.rhemacadence.keyboard.AutoCorrectConfidenceTier
import com.yeshua.rhemacadence.keyboard.ClipboardClipItem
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
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import com.yeshua.rhemacadence.keyboard.RhemaLatinIME
import com.yeshua.rhemacadence.keyboard.ScreenshotAccessState
import com.yeshua.rhemacadence.keyboard.ScreenshotPermissionHelper
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.MAX_MINIMAL_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.ToolbarKey
import kotlin.math.roundToInt

/**
 * Pure-OLED Monochrome minimalist Keyboard Settings hub in `:app` with a persistent global
 * floating squircle "Try out your setup" / "Try now" FAB, filter-chip Theme Gallery, Theme Park
 * Color Studio, and full Clipboard & Text Shortcuts Manager.
 *
 * All preferences delegate to `:keyboard`'s [KeyboardSettingsController] and trigger live IME
 * reloads via [RhemaLatinIME.requestLiveReload].
 */
class KeyboardSettingsActivity : BaseSettingsActivity() {

    internal enum class Page(val title: String) {
        ROOT("Keyboard settings"),
        LANGUAGES("Languages"),
        THEME("Themes"),
        THEME_STUDIO("Create theme"),
        TYPING("Typing"),
        TEXT_SHORTCUTS("Text shortcuts"),
        MORE_TYPING_OPTIONS("More typing options"),
        SWIPE_CONTROLS("Keyboard swipe controls"),
        EMOJI("Emoji"),
        LAYOUT_AND_KEYS("Layout & keys"),
        TOOLBAR("Keyboard toolbar"),
        MODE("Mode"),
        SIZE_AND_TRANSPARENCY("Size and transparency"),
        FONT_SIZE("Font size"),
        CLIPBOARD("Clipboard"),
        SOUND_AND_VIBRATION("Sound & vibration"),
        RESET("Reset"),
    }

    internal var currentPage: Page = Page.ROOT
        private set
    internal var rootScrollY: Int = 0
        private set
    internal var renderCount: Int = 0
        private set
    internal var isTryBarOpen: Boolean = false
        private set
    internal var selectedThemeFilter: KeyboardSettingsPolicy.ThemeGalleryFilter =
        KeyboardSettingsPolicy.ThemeGalleryFilter.ALL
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

    // Persistent outer frame + global Try FAB & inline bar
    private lateinit var persistentHost: FrameLayout
    private lateinit var pageSlot: FrameLayout
    private lateinit var tryBar: LinearLayout
    private lateinit var tryInput: EditText
    private lateinit var tryFab: LinearLayout
    private lateinit var tryFabIcon: ImageView
    private lateinit var tryFabLabel: TextView
    private var latestNavBottomInsetPx: Int = 0
    private var latestImeBottomInsetPx: Int = 0

    // Clipboard Undo delete state
    private val clipboardUndoHandler = Handler(Looper.getMainLooper())
    private var pendingDeletedClip: ClipboardClipItem? = null
    private var clipboardUndoBar: LinearLayout? = null
    private var clipboardUndoRunnable: Runnable? = null
    private var clipboardListRefresher: (() -> Unit)? = null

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
        setupPersistentHost()

        val restored = savedInstanceState?.getString(STATE_PAGE)
            ?.let { name -> Page.entries.firstOrNull { it.name == name } }
        val initialFromIntent = resolveInitialPageFromIntent(intent)
        currentPage = restored ?: initialFromIntent ?: Page.ROOT
        selectedThemeTab = savedInstanceState?.getInt(STATE_THEME_TAB, 0) ?: 0
        selectedThemeFilter = savedInstanceState?.getString(STATE_THEME_FILTER)
            ?.let { key -> KeyboardSettingsPolicy.ThemeGalleryFilter.entries.firstOrNull { it.key == key } }
            ?: KeyboardSettingsPolicy.ThemeGalleryFilter.ALL
        rootScrollY = savedInstanceState?.getInt(STATE_ROOT_SCROLL_Y, 0) ?: 0
        hasRequestedScreenshotPermission =
            savedInstanceState?.getBoolean(STATE_HAS_REQUESTED_SCREENSHOT_PERMISSION, false) ?: false
        pendingEnableScreenshotAfterSettings =
            savedInstanceState?.getBoolean(STATE_PENDING_ENABLE_SCREENSHOT_AFTER_SETTINGS, false) ?: false
        val restoredTryText = savedInstanceState?.getString(STATE_TRY_BAR_TEXT)
        if (!restoredTryText.isNullOrEmpty()) {
            tryInput.setText(restoredTryText)
            tryInput.setSelection(restoredTryText.length)
        }
        val restoredTryOpen = savedInstanceState?.getBoolean(STATE_TRY_BAR_OPEN, false) ?: false
        if (restoredTryOpen) {
            isTryBarOpen = true
            tryBar.visibility = View.VISIBLE
        }

        renderPage(currentPage, restoreRootScroll = (currentPage == Page.ROOT && rootScrollY > 0))
        skipNextOnResumeRefresh = true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val target = resolveInitialPageFromIntent(intent) ?: return
        if (target != currentPage) {
            currentPage = target
            renderPage(target, restoreRootScroll = false)
        }
    }

    private fun resolveInitialPageFromIntent(intent: Intent?): Page? {
        val key = intent?.getStringExtra(EXTRA_INITIAL_PAGE)?.trim()?.lowercase() ?: return null
        return when (key) {
            RhemaKeyboardBridge.SETTINGS_PAGE_CLIPBOARD -> Page.CLIPBOARD
            RhemaKeyboardBridge.SETTINGS_PAGE_LANGUAGES -> Page.LANGUAGES
            RhemaKeyboardBridge.SETTINGS_PAGE_THEME, "themes" -> Page.THEME
            "theme_studio" -> Page.THEME_STUDIO
            else -> null
        }
    }

    private fun setupPersistentHost() {
        val canvasColor = ContextCompat.getColor(this, R.color.oneui_canvas)
        val topBarColor = ContextCompat.getColor(this, R.color.oneui_topbar_surface)
        val fabColor = ContextCompat.getColor(this, R.color.oneui_fab_squircle)
        val primaryText = attrColor(android.R.attr.textColorPrimary)
        val secondaryText = attrColor(android.R.attr.textColorSecondary)

        persistentHost = FrameLayout(this).apply {
            setBackgroundColor(canvasColor)
            layoutParams = ViewGroup.LayoutParams(LP_MATCH, LP_MATCH)
        }

        pageSlot = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(LP_MATCH, LP_MATCH)
        }
        persistentHost.addView(pageSlot)

        // Slide-up inline "Try out your setup" bar
        tryBar = LinearLayout(this).apply {
            tag = TAG_TRY_BAR
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(topBarColor)
            visibility = View.GONE
            elevation = dp(8).toFloat()
            layoutParams = FrameLayout.LayoutParams(LP_MATCH, LP_WRAP, Gravity.BOTTOM)
        }
        tryBar.addView(OneUiComponents.hairlineDivider(this, insetStartDp = 0, insetEndDp = 0))
        val barInner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(12))
        }
        tryInput = EditText(this).apply {
            tag = TAG_TRY_INPUT
            hint = "Try out your setup"
            textSize = 15f
            isSingleLine = true
            setTextColor(primaryText)
            setHintTextColor(secondaryText)
            background = OneUiComponents.flatUnderlineBg(this@KeyboardSettingsActivity)
            setPadding(dp(4), dp(8), dp(4), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        }
        barInner.addView(tryInput)
        tryBar.addView(barInner)
        persistentHost.addView(tryBar)

        // Global Floating Squircle FAB ("Try out your setup" / "Try now" on Page.THEME / down-chevron when open)
        tryFab = LinearLayout(this).apply {
            tag = TAG_TRY_FAB
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = dp(6).toFloat()
            background = OneUiComponents.roundedBg(
                fillColor = fabColor,
                radiusPx = dp(16).toFloat(),
            )
            layoutParams = FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(20)
                bottomMargin = dp(20)
            }
            setOnClickListener {
                UiTapHaptics.tick(this)
                if (isTryBarOpen) {
                    closeTryBar()
                } else {
                    openTryBar()
                }
            }
        }
        tryFabIcon = ImageView(this).apply {
            tag = TAG_TRY_FAB_ICON
            setImageResource(R.drawable.ic_kb_settings_try_keyboard)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        tryFabLabel = TextView(this).apply {
            tag = TAG_TRY_FAB_LABEL
            text = "Try now"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply {
                marginStart = dp(8)
            }
        }
        tryFab.addView(tryFabIcon)
        tryFab.addView(tryFabLabel)
        persistentHost.addView(tryFab)

        setRawContentView(persistentHost)

        ViewCompat.setOnApplyWindowInsetsListener(persistentHost) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            latestNavBottomInsetPx = bars.bottom
            latestImeBottomInsetPx = ime.bottom
            updateTryOverlayGeometry()
            insets
        }
        ViewCompat.requestApplyInsets(persistentHost)
    }

    private fun updateTryOverlayGeometry() {
        val bottomInset = maxOf(latestImeBottomInsetPx, latestNavBottomInsetPx)
        (tryBar.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.bottomMargin != bottomInset) {
                lp.bottomMargin = bottomInset
                tryBar.layoutParams = lp
            }
        }
        val fabLp = tryFab.layoutParams as? FrameLayout.LayoutParams ?: return
        val extendedPill = !isTryBarOpen && currentPage == Page.THEME
        val targetWidth = when {
            isTryBarOpen -> dp(48)
            extendedPill -> LP_WRAP
            else -> dp(56)
        }
        val targetHeight = if (isTryBarOpen) dp(48) else dp(56)
        val targetBottomMargin = when {
            isTryBarOpen -> bottomInset + dp(72)
            currentPage == Page.SIZE_AND_TRANSPARENCY -> latestNavBottomInsetPx + dp(76)
            else -> latestNavBottomInsetPx + dp(20)
        }
        fabLp.width = targetWidth
        fabLp.height = targetHeight
        fabLp.marginEnd = dp(20)
        fabLp.bottomMargin = targetBottomMargin
        tryFab.layoutParams = fabLp
        val padH = if (extendedPill) dp(18) else 0
        tryFab.setPadding(padH, 0, padH, 0)
        tryFabLabel.visibility = if (extendedPill) View.VISIBLE else View.GONE
        tryFabIcon.setImageResource(
            if (isTryBarOpen) R.drawable.ic_kb_settings_chevron_down else R.drawable.ic_kb_settings_try_keyboard,
        )
        tryFab.contentDescription = when {
            isTryBarOpen -> "Close test keyboard"
            extendedPill -> "Try now"
            else -> "Try out your setup"
        }
    }

    private fun openTryBar() {
        if (isTryBarOpen) return
        isTryBarOpen = true
        updateBackCallbackEnabled()
        tryBar.animate().cancel()
        tryFab.animate().cancel()

        tryBar.visibility = View.VISIBLE
        tryBar.bringToFront()
        tryFab.bringToFront()
        updateTryOverlayGeometry()
        tryFabIcon.animate().cancel()
        if (OneUiComponents.areAnimationsEnabled(this)) {
            tryBar.translationY = dp(72).toFloat()
            tryBar.alpha = 0f
            tryBar.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(OneUiComponents.DURATION_BAR_ENTER_MS)
                .setInterpolator(OneUiComponents.ENTER_INTERPOLATOR)
                .start()

            tryFab.scaleX = 0.88f
            tryFab.scaleY = 0.88f
            tryFab.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(OneUiComponents.DURATION_FAB_MORPH_MS)
                .setInterpolator(OneUiComponents.ENTER_INTERPOLATOR)
                .start()

            tryFabIcon.rotation = -90f
            tryFabIcon.animate()
                .rotation(0f)
                .setDuration(DURATION_FAB_ICON_MORPH_MS)
                .setInterpolator(OneUiComponents.ENTER_INTERPOLATOR)
                .start()
        } else {
            tryBar.translationY = 0f
            tryBar.alpha = 1f
            tryFab.scaleX = 1f
            tryFab.scaleY = 1f
            tryFabIcon.rotation = 0f
        }

        tryInput.requestFocus()
        runCatching {
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(tryInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun closeTryBar(immediate: Boolean = false) {
        if (!isTryBarOpen && tryBar.visibility != View.VISIBLE) return
        isTryBarOpen = false
        updateBackCallbackEnabled()
        tryBar.animate().cancel()
        tryFab.animate().cancel()

        runCatching {
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(tryInput.windowToken, 0)
        }
        tryInput.clearFocus()
        updateTryOverlayGeometry()
        tryFabIcon.animate().cancel()

        if (!immediate && OneUiComponents.areAnimationsEnabled(this)) {
            tryBar.animate()
                .translationY(dp(72).toFloat())
                .alpha(0f)
                .setDuration(OneUiComponents.DURATION_BAR_EXIT_MS)
                .setInterpolator(OneUiComponents.EXIT_INTERPOLATOR)
                .withEndAction {
                    tryBar.visibility = View.GONE
                    tryBar.translationY = 0f
                    tryBar.alpha = 1f
                }
                .start()

            tryFab.scaleX = 0.90f
            tryFab.scaleY = 0.90f
            tryFab.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(OneUiComponents.DURATION_FAB_MORPH_MS)
                .setInterpolator(OneUiComponents.ENTER_INTERPOLATOR)
                .start()

            tryFabIcon.rotation = 90f
            tryFabIcon.animate()
                .rotation(0f)
                .setDuration(DURATION_FAB_ICON_MORPH_MS)
                .setInterpolator(OneUiComponents.ENTER_INTERPOLATOR)
                .start()
        } else {
            tryBar.visibility = View.GONE
            tryBar.translationY = 0f
            tryBar.alpha = 1f
            tryFab.scaleX = 1f
            tryFab.scaleY = 1f
            tryFabIcon.rotation = 0f
        }
    }

    private fun updateBackCallbackEnabled() {
        backCallback.isEnabled = isTryBarOpen || (currentPage != Page.ROOT)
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
            captureRootScrollY()
            renderPage(Page.ROOT, restoreRootScroll = true)
        } else if (currentPage == Page.CLIPBOARD) {
            renderPage(Page.CLIPBOARD, restoreRootScroll = false)
        } else if (currentPage == Page.SIZE_AND_TRANSPARENCY) {
            sizeStyleSelectorHandle?.setSelectedSilently?.invoke(
                KeyboardSettingsController.getTransparencyStyle(this),
            )
        }
    }

    override fun onPause() {
        captureRootScrollY()
        tryBar.animate().cancel()
        tryFab.animate().cancel()
        dismissClipboardUndoImmediate(finalizePending = true)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        captureRootScrollY()
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PAGE, currentPage.name)
        outState.putInt(STATE_THEME_TAB, selectedThemeTab)
        outState.putString(STATE_THEME_FILTER, selectedThemeFilter.key)
        outState.putInt(STATE_ROOT_SCROLL_Y, rootScrollY)
        outState.putBoolean(STATE_HAS_REQUESTED_SCREENSHOT_PERMISSION, hasRequestedScreenshotPermission)
        outState.putBoolean(STATE_PENDING_ENABLE_SCREENSHOT_AFTER_SETTINGS, pendingEnableScreenshotAfterSettings)
        outState.putBoolean(STATE_TRY_BAR_OPEN, isTryBarOpen)
        outState.putString(STATE_TRY_BAR_TEXT, tryInput.text?.toString().orEmpty())
    }

    override fun onDestroy() {
        tryBar.animate().cancel()
        tryFab.animate().cancel()
        dismissClipboardUndoImmediate(finalizePending = true)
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

    internal fun navigateTo(page: Page) {
        if (currentPage == Page.ROOT && page != Page.ROOT) {
            captureRootScrollY()
        }
        if (currentPage == Page.CLIPBOARD && page != Page.CLIPBOARD) {
            dismissClipboardUndoImmediate(finalizePending = true)
        }
        currentPage = page
        renderPage(page, restoreRootScroll = false)
    }

    private fun parentPageOf(page: Page): Page? = when (page) {
        Page.ROOT -> null
        Page.THEME_STUDIO -> Page.THEME
        Page.TEXT_SHORTCUTS, Page.MORE_TYPING_OPTIONS, Page.SWIPE_CONTROLS -> Page.TYPING
        Page.TOOLBAR, Page.MODE, Page.SIZE_AND_TRANSPARENCY, Page.FONT_SIZE -> Page.LAYOUT_AND_KEYS
        Page.LANGUAGES,
        Page.THEME,
        Page.TYPING,
        Page.EMOJI,
        Page.LAYOUT_AND_KEYS,
        Page.SOUND_AND_VIBRATION,
        Page.CLIPBOARD,
        Page.RESET,
        -> Page.ROOT
    }

    internal fun navigateUp() {
        val parent = parentPageOf(currentPage)
        if (parent != null) {
            if (currentPage == Page.SIZE_AND_TRANSPARENCY) {
                RhemaLatinIME.requestResizeMode(false)
            }
            if (currentPage == Page.CLIPBOARD) {
                dismissClipboardUndoImmediate(finalizePending = true)
            }
            currentPage = parent
            renderPage(parent, restoreRootScroll = (parent == Page.ROOT))
        } else {
            finish()
        }
    }

    internal fun navigateBack() {
        if (isTryBarOpen) {
            closeTryBar()
            return
        }
        navigateUp()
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

    /** Borderless OLED list rhythm: adds rows without decorative inter-row dividers. */
    private fun addFlatRows(container: LinearLayout, rows: List<View>) {
        rows.forEach { row -> container.addView(row) }
    }

    private fun renderPage(page: Page, restoreRootScroll: Boolean = false) {
        updateBackCallbackEnabled()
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
            val imeState = if (isTryBarOpen) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
            }
            window.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or imeState,
            )
        }

        if (page != Page.CLIPBOARD) {
            clipboardUndoBar = null
            clipboardListRefresher = null
        }

        val content: View = when (page) {
            Page.ROOT -> buildRootContent()
            Page.LANGUAGES -> buildLanguagesContent()
            Page.THEME -> buildThemeGalleryContent()
            Page.THEME_STUDIO -> buildThemeStudioContent()
            Page.TYPING -> buildTypingContent()
            Page.TEXT_SHORTCUTS -> buildTextShortcutsContent()
            Page.MORE_TYPING_OPTIONS -> buildMoreTypingOptionsContent()
            Page.SWIPE_CONTROLS -> buildSwipeControlsContent()
            Page.EMOJI -> buildEmojiContent()
            Page.LAYOUT_AND_KEYS -> buildLayoutAndKeysContent()
            Page.TOOLBAR -> buildToolbarContent()
            Page.MODE -> buildModeContent()
            Page.SIZE_AND_TRANSPARENCY -> buildSizeAndTransparencyContent()
            Page.FONT_SIZE -> buildFontSizeContent()
            Page.CLIPBOARD -> buildClipboardContent()
            Page.SOUND_AND_VIBRATION -> buildSoundAndVibrationContent()
            Page.RESET -> buildResetContent()
        }

        val trailingAction: View? = if (page == Page.THEME) {
            KeyboardSettingsPickers.buildPillButton(
                context = this,
                label = "Create",
                primary = false,
            ) {
                navigateTo(Page.THEME_STUDIO)
            }.apply {
                tag = TAG_THEME_CREATE_BTN
                setPadding(dp(14), dp(6), dp(14), dp(6))
                textSize = 13f
            }
        } else {
            null
        }

        val bottomBar: View? = if (page == Page.SIZE_AND_TRANSPARENCY) {
            buildSizeBottomShowKeyboardBar()
        } else {
            null
        }

        val screenView = buildOneUiScreenView(
            title = page.title,
            showBack = true,
            icon = if (page == Page.ROOT) R.drawable.ic_settings_keyboard else null,
            trailingAction = trailingAction,
            content = content,
            onBack = { navigateUp() },
            bottomBar = bottomBar,
            scrollBottomPaddingDp = 96,
        )
        pageSlot.removeAllViews()
        pageSlot.addView(screenView)
        ViewCompat.requestApplyInsets(screenView)
        if (isTryBarOpen) {
            tryBar.visibility = View.VISIBLE
            tryBar.bringToFront()
            tryFab.bringToFront()
            if (!tryInput.hasFocus()) {
                tryInput.requestFocus()
            }
        }
        updateTryOverlayGeometry()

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

    // ---- Pure-OLED Monochrome Category Hub (Page.ROOT) ----

    private fun buildRootContent(): LinearLayout {
        val root = vertical(0, 0)

        // Elevated top Keyboard engine status header + ONE functional hairline directly below it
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
        root.addView(engineRow)
        root.addView(hairlineDivider(24, 24))

        val activeLang = KeyboardSettingsPolicy.languageLabel(
            KeyboardSettingsController.getActiveLanguageTag(this),
        )
        val languagesRow = settingsRow(
            title = "Languages",
            subtitle = "$activeLang \u00b7 QWERTY",
            icon = R.drawable.ic_kb_settings_language,
        ) {
            navigateTo(Page.LANGUAGES)
        }

        val themeSubtitle = if (KeyboardSettingsController.isHighContrastEnabled(this)) {
            "High contrast \u00b7 ${KeyboardSettingsPolicy.highContrastPaletteLabel(KeyboardSettingsController.getHighContrastPalette(this))}"
        } else {
            KeyboardSettingsPolicy.themeModeLabel(KeyboardSettingsController.getThemeMode(this))
        }
        val themesRow = settingsRow(
            title = "Themes",
            subtitle = themeSubtitle,
            icon = R.drawable.ic_kb_settings_theme,
        ) {
            navigateTo(Page.THEME)
        }.apply {
            tag = TAG_THEME_ROW
        }

        val typingRow = settingsRow(
            title = "Typing",
            subtitle = "Predictive text, auto replace, shortcuts, swipe",
            icon = R.drawable.ic_kb_settings_autocorrect,
        ) {
            navigateTo(Page.TYPING)
        }

        val emojiTier = KeyboardSettingsController.getEmojiSizeTier(this)
        val emojiRow = settingsRow(
            title = "Emoji",
            subtitle = "Suggestions \u00b7 Size: ${emojiTier.label}",
            icon = R.drawable.ic_kb_settings_emoji,
        ) {
            navigateTo(Page.EMOJI)
        }

        val voiceAiRow = settingsRow(
            title = "Voice & AI",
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

        val layoutKeysRow = settingsRow(
            title = "Layout & keys",
            subtitle = "Toolbar, mode, size, borders, font size",
            icon = R.drawable.ic_kb_settings_layout,
        ) {
            navigateTo(Page.LAYOUT_AND_KEYS)
        }

        val vibLabel = KeyboardSettingsPolicy.vibrationLevelLabel(
            KeyboardSettingsController.getKeyVibrationLevel(this),
        )
        val soundLabel = if (KeyboardSettingsController.isSoundEnabled(this)) "On" else "Off"
        val soundVibRow = settingsRow(
            title = "Sound & vibration",
            subtitle = "Vibration: $vibLabel \u00b7 Sound: $soundLabel",
            icon = R.drawable.ic_kb_settings_vibration,
        ) {
            navigateTo(Page.SOUND_AND_VIBRATION)
        }

        val historyOn = KeyboardSettingsController.isClipboardHistoryEnabled(this)
        val clipCount = KeyboardSettingsController.getClipboardClips(this).size
        val retentionLabel = KeyboardSettingsPolicy.clipboardRetentionLabel(
            KeyboardSettingsController.getClipboardRetentionMinutes(this),
        )
        val clipboardRow = settingsRow(
            title = "Clipboard",
            subtitle = "${if (historyOn) "On" else "Off"} \u00b7 $clipCount saved \u00b7 $retentionLabel",
            icon = R.drawable.ic_kb_settings_clipboard,
        ) {
            navigateTo(Page.CLIPBOARD)
        }

        val resetRow = settingsRow(
            title = "Reset",
            subtitle = "Restore keyboard defaults or erase predictions",
            icon = R.drawable.ic_kb_settings_reset,
        ) {
            navigateTo(Page.RESET)
        }

        addFlatRows(
            root,
            listOf(
                languagesRow,
                themesRow,
                typingRow,
                emojiRow,
                voiceAiRow,
                layoutKeysRow,
                soundVibRow,
                clipboardRow,
                resetRow,
            ),
        )
        return root
    }

    // ---- Languages (Page.LANGUAGES) ----

    private fun buildLanguagesContent(): LinearLayout {
        val root = vertical(0, 0)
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
        return root
    }

    // ---- Pure-OLED Filter-Chip Theme Gallery (Page.THEME) ----

    private fun buildThemeGalleryContent(): LinearLayout {
        val root = vertical(0, 0)
        val filterBarHost = FrameLayout(this)
        val galleryHost = vertical(0, 0)

        root.addView(filterBarHost)
        root.addView(galleryHost)

        val mountedRefreshers = mutableListOf<() -> Unit>()
        var hcToggleRef: OneUiComponents.CobaltRingToggleView? = null

        fun refreshAllGallerySelections() {
            val hcOn = KeyboardSettingsController.isHighContrastEnabled(this)
            hcToggleRef?.isChecked = hcOn
            mountedRefreshers.forEach { it() }
        }

        fun addTwoColumnCards(container: LinearLayout, cards: List<View>) {
            val grid = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                    marginStart = dp(16)
                    marginEnd = dp(16)
                    bottomMargin = dp(8)
                }
            }
            var i = 0
            while (i < cards.size) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                        bottomMargin = dp(10)
                    }
                }
                val left = cards[i]
                left.layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                    marginEnd = dp(10)
                }
                row.addView(left)
                if (i + 1 < cards.size) {
                    val right = cards[i + 1]
                    right.layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
                    row.addView(right)
                } else {
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    })
                }
                grid.addView(row)
                i += 2
            }
            container.addView(grid)
        }

        fun makeStockModeCard(mode: OneUiThemeMode): View {
            val custom = KeyboardSettingsController.getCustomThemeColors(this)
            val alpha = KeyboardSettingsController.getKeyFillAlphaPercent(this)
            val spec = OneUiKeyboardPalettes.oneUiSpec(
                mode = mode,
                isSystemNight = isSystemNight(),
                customColors = custom,
                keyCapStyle = custom.keyCapStyle,
                keyFillAlphaPercent = alpha,
            )
            val lightSpec = if (mode == OneUiThemeMode.SYSTEM) {
                OneUiKeyboardPalettes.oneUiSpec(
                    mode = OneUiThemeMode.LIGHT,
                    isSystemNight = false,
                    customColors = custom,
                    keyCapStyle = custom.keyCapStyle,
                    keyFillAlphaPercent = alpha,
                )
            } else {
                null
            }
            val darkSpec = if (mode == OneUiThemeMode.SYSTEM) {
                OneUiKeyboardPalettes.oneUiSpec(
                    mode = OneUiThemeMode.DARK,
                    isSystemNight = true,
                    customColors = custom,
                    keyCapStyle = custom.keyCapStyle,
                    keyFillAlphaPercent = alpha,
                )
            } else {
                null
            }
            val initialSelected = KeyboardSettingsPolicy.isThemeCardActive(
                highContrastEnabled = KeyboardSettingsController.isHighContrastEnabled(this),
                activeMode = KeyboardSettingsController.getThemeMode(this),
                cardMode = mode,
            )
            val handle = KeyboardSettingsPickers.buildRichThemeGalleryCard(
                context = this,
                title = KeyboardSettingsPolicy.themeModeLabel(mode),
                spec = spec,
                splitSystemPreview = (mode == OneUiThemeMode.SYSTEM),
                lightSpec = lightSpec,
                darkSpec = darkSpec,
                selected = initialSelected,
                cardTag = "theme_tile_${mode.key}",
            ) {
                // Non-HC card automatically exits High Contrast & updates in-place (keeps Try keyboard open).
                if (KeyboardSettingsController.isHighContrastEnabled(this)) {
                    KeyboardSettingsController.setHighContrastEnabled(this, false)
                }
                KeyboardSettingsController.setThemeMode(this, mode)
                refreshAllGallerySelections()
            }
            mountedRefreshers += {
                handle.updateSelected(
                    KeyboardSettingsPolicy.isThemeCardActive(
                        highContrastEnabled = KeyboardSettingsController.isHighContrastEnabled(this),
                        activeMode = KeyboardSettingsController.getThemeMode(this),
                        cardMode = mode,
                    ),
                )
            }
            return handle.card
        }

        fun makeHighContrastCard(palette: HighContrastPalette): View {
            val spec = OneUiKeyboardPalettes.highContrastSpec(palette)
            val initialSelected = KeyboardSettingsPolicy.isHighContrastCardActive(
                highContrastEnabled = KeyboardSettingsController.isHighContrastEnabled(this),
                activePalette = KeyboardSettingsController.getHighContrastPalette(this),
                cardPalette = palette,
            )
            val handle = KeyboardSettingsPickers.buildRichThemeGalleryCard(
                context = this,
                title = KeyboardSettingsPolicy.highContrastPaletteLabel(palette),
                spec = spec,
                selected = initialSelected,
                cardTag = "hc_tile_${palette.key}",
            ) {
                // HC card enables High Contrast WITHOUT overwriting underlying OneUiThemeMode!
                KeyboardSettingsController.setHighContrastPalette(this, palette)
                if (!KeyboardSettingsController.isHighContrastEnabled(this)) {
                    KeyboardSettingsController.setHighContrastEnabled(this, true)
                }
                refreshAllGallerySelections()
            }
            mountedRefreshers += {
                handle.updateSelected(
                    KeyboardSettingsPolicy.isHighContrastCardActive(
                        highContrastEnabled = KeyboardSettingsController.isHighContrastEnabled(this),
                        activePalette = KeyboardSettingsController.getHighContrastPalette(this),
                        cardPalette = palette,
                    ),
                )
            }
            return handle.card
        }

        fun makeSpotlightCard(preset: KeyboardSettingsPolicy.SpotlightPreset): View {
            val spec = OneUiKeyboardPalettes.oneUiSpec(
                mode = OneUiThemeMode.CUSTOM,
                isSystemNight = isSystemNight(),
                customColors = preset.colors,
                keyCapStyle = preset.colors.keyCapStyle,
                keyFillAlphaPercent = preset.colors.keyFillAlphaPercent,
            )
            val initialSelected = KeyboardSettingsPolicy.isSpotlightPresetActive(
                highContrastEnabled = KeyboardSettingsController.isHighContrastEnabled(this),
                activeMode = KeyboardSettingsController.getThemeMode(this),
                activeCustom = KeyboardSettingsController.getCustomThemeColors(this),
                preset = preset,
            )
            val handle = KeyboardSettingsPickers.buildRichThemeGalleryCard(
                context = this,
                title = preset.name,
                spec = spec,
                selected = initialSelected,
                cardTag = "spotlight_tile_${preset.id}",
            ) {
                if (KeyboardSettingsController.isHighContrastEnabled(this)) {
                    KeyboardSettingsController.setHighContrastEnabled(this, false)
                }
                KeyboardSettingsController.setCustomThemeColors(this, preset.colors)
                KeyboardSettingsController.setThemeMode(this, OneUiThemeMode.CUSTOM)
                refreshAllGallerySelections()
            }
            mountedRefreshers += {
                handle.updateSelected(
                    KeyboardSettingsPolicy.isSpotlightPresetActive(
                        highContrastEnabled = KeyboardSettingsController.isHighContrastEnabled(this),
                        activeMode = KeyboardSettingsController.getThemeMode(this),
                        activeCustom = KeyboardSettingsController.getCustomThemeColors(this),
                        preset = preset,
                    ),
                )
            }
            return handle.card
        }

        fun buildYoursCards(): List<View> {
            val cards = mutableListOf<View>()
            val slots = KeyboardSettingsController.getCustomThemeSlots(this)
            slots.forEachIndexed { idx, slot ->
                if (slot != null) {
                    val spec = OneUiKeyboardPalettes.oneUiSpec(
                        mode = OneUiThemeMode.CUSTOM,
                        isSystemNight = isSystemNight(),
                        customColors = slot.colors,
                        keyCapStyle = slot.colors.keyCapStyle,
                        keyFillAlphaPercent = slot.colors.keyFillAlphaPercent,
                    )
                    val initialSelected = KeyboardSettingsPolicy.isCustomSlotCardActive(
                        highContrastEnabled = KeyboardSettingsController.isHighContrastEnabled(this),
                        activeMode = KeyboardSettingsController.getThemeMode(this),
                        activeSlot = KeyboardSettingsController.getActiveCustomThemeSlot(this),
                        slotIndex = idx,
                    )
                    val handle = KeyboardSettingsPickers.buildRichThemeGalleryCard(
                        context = this,
                        title = slot.name,
                        spec = spec,
                        selected = initialSelected,
                        cardTag = "yours_slot_$idx",
                    ) {
                        if (KeyboardSettingsController.isHighContrastEnabled(this)) {
                            KeyboardSettingsController.setHighContrastEnabled(this, false)
                        }
                        KeyboardSettingsController.loadCustomThemeSlot(this, idx)
                        refreshAllGallerySelections()
                    }
                    mountedRefreshers += {
                        handle.updateSelected(
                            KeyboardSettingsPolicy.isCustomSlotCardActive(
                                highContrastEnabled = KeyboardSettingsController.isHighContrastEnabled(this),
                                activeMode = KeyboardSettingsController.getThemeMode(this),
                                activeSlot = KeyboardSettingsController.getActiveCustomThemeSlot(this),
                                slotIndex = idx,
                            ),
                        )
                    }
                    cards += handle.card
                }
            }
            cards += KeyboardSettingsPickers.buildCreateCustomThemeCard(this) {
                navigateTo(Page.THEME_STUDIO)
            }
            return cards
        }

        lateinit var renderFilteredGallery: () -> Unit
        renderFilteredGallery = {
            filterBarHost.removeAllViews()
            filterBarHost.addView(
                KeyboardSettingsPickers.buildThemeFilterBar(
                    context = this,
                    selectedFilter = selectedThemeFilter,
                    onOpenFilterSheet = {
                        showManagedSheet(
                            KeyboardSettingsPickers.showThemeFilterSheet(
                                context = this,
                                currentFilter = selectedThemeFilter,
                            ) { nextFilter ->
                                selectedThemeFilter = nextFilter
                                renderFilteredGallery()
                            },
                        )
                    },
                    onSelectFilter = { nextFilter ->
                        if (selectedThemeFilter != nextFilter) {
                            selectedThemeFilter = nextFilter
                            renderFilteredGallery()
                        }
                    },
                ),
            )

            galleryHost.removeAllViews()
            mountedRefreshers.clear()
            hcToggleRef = null

            val minimalModes = listOf(
                OneUiThemeMode.SYSTEM,
                OneUiThemeMode.DARK,
                OneUiThemeMode.SOLID_DARK,
                OneUiThemeMode.LIGHT,
                OneUiThemeMode.SOLID_LIGHT,
            )

            when (selectedThemeFilter) {
                KeyboardSettingsPolicy.ThemeGalleryFilter.ALL -> {
                    galleryHost.addView(sectionHeader("Yours"))
                    addTwoColumnCards(galleryHost, buildYoursCards())

                    galleryHost.addView(sectionHeader("System & Minimal"))
                    addTwoColumnCards(galleryHost, minimalModes.map(::makeStockModeCard))

                    galleryHost.addView(sectionHeader("High Contrast"))
                    addTwoColumnCards(galleryHost, HighContrastPalette.entries.map(::makeHighContrastCard))

                    galleryHost.addView(sectionHeader("Spotlight"))
                    addTwoColumnCards(galleryHost, KeyboardSettingsPolicy.SPOTLIGHT_PRESETS.map(::makeSpotlightCard))
                }
                KeyboardSettingsPolicy.ThemeGalleryFilter.YOURS -> {
                    galleryHost.addView(sectionHeader("Yours"))
                    addTwoColumnCards(galleryHost, buildYoursCards())
                }
                KeyboardSettingsPolicy.ThemeGalleryFilter.MINIMAL -> {
                    galleryHost.addView(sectionHeader("System & Minimal"))
                    addTwoColumnCards(galleryHost, minimalModes.map(::makeStockModeCard))
                }
                KeyboardSettingsPolicy.ThemeGalleryFilter.DARK -> {
                    galleryHost.addView(sectionHeader("Dark"))
                    val darkCards = listOf(
                        makeStockModeCard(OneUiThemeMode.DARK),
                        makeStockModeCard(OneUiThemeMode.SOLID_DARK),
                    ) + KeyboardSettingsPolicy.SPOTLIGHT_PRESETS.filter { it.isDark }.map(::makeSpotlightCard)
                    addTwoColumnCards(galleryHost, darkCards)
                }
                KeyboardSettingsPolicy.ThemeGalleryFilter.LIGHT -> {
                    galleryHost.addView(sectionHeader("Light"))
                    val lightCards = listOf(
                        makeStockModeCard(OneUiThemeMode.LIGHT),
                        makeStockModeCard(OneUiThemeMode.SOLID_LIGHT),
                    ) + KeyboardSettingsPolicy.SPOTLIGHT_PRESETS.filter { !it.isDark }.map(::makeSpotlightCard)
                    addTwoColumnCards(galleryHost, lightCards)
                }
                KeyboardSettingsPolicy.ThemeGalleryFilter.HIGH_CONTRAST -> {
                    val (hcRow, hcToggle) = KeyboardSettingsPickers.switchRow(
                        context = this,
                        title = "High contrast keyboard",
                        subtitle = "Override theme colors with high-visibility key palettes",
                        checked = KeyboardSettingsController.isHighContrastEnabled(this),
                        switchTag = TAG_HIGH_CONTRAST_SWITCH,
                    ) { enabled ->
                        KeyboardSettingsController.setHighContrastEnabled(this, enabled)
                        refreshAllGallerySelections()
                    }
                    hcToggleRef = hcToggle
                    galleryHost.addView(hcRow)
                    galleryHost.addView(sectionHeader("High-contrast palettes"))
                    addTwoColumnCards(galleryHost, HighContrastPalette.entries.map(::makeHighContrastCard))
                }
                KeyboardSettingsPolicy.ThemeGalleryFilter.SPOTLIGHT -> {
                    galleryHost.addView(sectionHeader("Spotlight"))
                    addTwoColumnCards(galleryHost, KeyboardSettingsPolicy.SPOTLIGHT_PRESETS.map(::makeSpotlightCard))
                }
            }
        }

        renderFilteredGallery()
        return root
    }

    // ---- Theme Park Color Studio (Page.THEME_STUDIO) ----

    private fun buildThemeStudioContent(): LinearLayout {
        val root = vertical(0, 0)
        val previewHost = FrameLayout(this)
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

        fun editCustomStudio(transform: (CustomThemeColors) -> CustomThemeColors) {
            if (KeyboardSettingsController.isHighContrastEnabled(this)) {
                KeyboardSettingsController.setHighContrastEnabled(this, false)
            }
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
            refreshPreview()
        }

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
                if (KeyboardSettingsController.isHighContrastEnabled(this)) {
                    KeyboardSettingsController.setHighContrastEnabled(this, false)
                }
                KeyboardSettingsController.setCustomThemeColors(this, preset.colors)
                KeyboardSettingsController.setThemeMode(this, OneUiThemeMode.CUSTOM)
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
            if (KeyboardSettingsController.isHighContrastEnabled(this)) {
                KeyboardSettingsController.setHighContrastEnabled(this, false)
            }
            val colorsToSave = currentPaletteForSlotSave()
            KeyboardSettingsController.saveCustomThemeSlot(this, slotIndex, colorsToSave)
            KeyboardSettingsController.setCustomThemeColors(this, colorsToSave)
            if (KeyboardSettingsController.getThemeMode(this) != OneUiThemeMode.CUSTOM) {
                KeyboardSettingsController.setThemeMode(this, OneUiThemeMode.CUSTOM)
            }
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
                            if (KeyboardSettingsController.isHighContrastEnabled(this)) {
                                KeyboardSettingsController.setHighContrastEnabled(this, false)
                            }
                            KeyboardSettingsController.loadCustomThemeSlot(this, slotIdx)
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

    // ---- Typing (Page.TYPING) ----

    private fun buildTypingContent(): LinearLayout {
        val root = vertical(0, 0)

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

        addFlatRows(
            root,
            listOf(
                predictiveRow,
                autoReplaceRow,
                nextWordRow,
                aiIdleWritingCheckRow,
                shortcutsRow,
                moreTypingRow,
                swipeRow,
                delayRow,
            ),
        )
        return root
    }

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

    // ---- Emoji (Page.EMOJI) ----

    private fun buildEmojiContent(): LinearLayout {
        val root = vertical(0, 0)
        val initialEmojiTier = KeyboardSettingsController.getEmojiSizeTier(this)

        val (suggestEmojiRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Suggest emojis",
            subtitle = "Offer matching emojis in the suggestion strip",
            checked = KeyboardSettingsController.isSuggestEmojisEnabled(this),
            icon = R.drawable.ic_kb_settings_emoji,
        ) { enabled ->
            KeyboardSettingsController.setSuggestEmojisEnabled(this, enabled)
        }
        val (dedicatedEmojiRow, dedicatedEmojiToggle) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Dedicated emoji key",
            subtitle = "Show an emoji key on the bottom row",
            checked = KeyboardSettingsController.isDedicatedEmojiKeyEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setDedicatedEmojiKeyEnabled(this, enabled)
        }
        dedicatedEmojiToggle.tag = TAG_TOGGLE_DEDICATED_EMOJI_KEY

        val (emojiOnEnterRow, emojiOnEnterToggle) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Emoji access on enter key",
            subtitle = "Don't replace the enter key with the emoji key in chat apps",
            checked = KeyboardSettingsController.isEmojiOnEnterKeyEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setEmojiOnEnterKeyEnabled(this, enabled)
        }
        emojiOnEnterToggle.tag = TAG_TOGGLE_EMOJI_ON_ENTER_KEY

        addFlatRows(root, listOf(suggestEmojiRow, dedicatedEmojiRow, emojiOnEnterRow))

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

        val resetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(24), dp(14), dp(24), dp(16))
        }
        resetRow.addView(
            KeyboardSettingsPickers.buildPillButton(this, "Reset") {
                KeyboardSettingsController.setEmojiSizeTier(this, EmojiSizeTier.DEFAULT)
                emojiSampleText.textSize = 22f * EmojiSizeTier.DEFAULT.scale
                emojiSizeHandle.setSelectedSilently(EmojiSizeTier.DEFAULT)
            }.apply {
                tag = TAG_EMOJI_SIZE_RESET_BTN
            },
        )
        root.addView(resetRow)
        return root
    }

    // ---- Layout & keys (Page.LAYOUT_AND_KEYS) ----

    private fun buildLayoutAndKeysContent(): LinearLayout {
        val root = vertical(0, 0)

        fun toolbarSubtitle(): String {
            val enabled = KeyboardSettingsController.isToolbarEnabled(this)
            val count = KeyboardSettingsController.getToolbarKeys(this).size
            val maxCount = if (KeyboardSettingsController.isDualRowTopBarEnabled(this)) {
                MAX_MINIMAL_TOOLBAR_ICONS
            } else {
                MAX_TOOLBAR_ICONS
            }
            return if (enabled) "On \u00b7 $count / $maxCount icons" else "Off"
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

        val fontPct = (KeyboardSettingsController.getFontSizeScale(this) * 100f).roundToInt()
        val fontSizeRow = settingsRow(
            title = "Font size",
            subtitle = "$fontPct%",
            icon = R.drawable.ic_kb_settings_font_size,
        ) {
            navigateTo(Page.FONT_SIZE)
        }

        addFlatRows(root, listOf(toolbarRow, modeRow, sizeRow, fontSizeRow))

        // Modular chrome style 1-tap preset (One UI | Minimal) + individual flat toggles
        root.addView(sectionHeader("Keyboard chrome style"))
        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(4), dp(24), dp(12))
        }
        lateinit var oneUiPill: TextView
        lateinit var minimalPill: TextView
        lateinit var dualRowToggle: OneUiComponents.CobaltRingToggleView
        lateinit var hairlineDrawerToggle: OneUiComponents.CobaltRingToggleView
        lateinit var spacebarBrandToggle: OneUiComponents.CobaltRingToggleView

        val accentColor = ContextCompat.getColor(this, R.color.oneui_accent_cobalt)
        val primaryTextColor = attrColor(android.R.attr.textColorPrimary)
        val outlineColor = ContextCompat.getColor(this, R.color.oneui_card_border)

        fun styleChromePresetPills(minimalActive: Boolean) {
            fun applyPill(pill: TextView, selected: Boolean) {
                pill.isSelected = selected
                pill.setTextColor(if (selected) Color.WHITE else primaryTextColor)
                pill.background = OneUiComponents.roundedBg(
                    fillColor = if (selected) accentColor else Color.TRANSPARENT,
                    radiusPx = dp(20).toFloat(),
                    strokeWidthPx = if (selected) 0 else dp(1).coerceAtLeast(1),
                    strokeColor = outlineColor,
                )
            }
            applyPill(oneUiPill, !minimalActive)
            applyPill(minimalPill, minimalActive)
        }

        fun syncPresetFromIndividualToggles() {
            styleChromePresetPills(KeyboardSettingsController.isMinimalChromePresetActive(this))
            toolbarRow.findViewWithTag<TextView>("subtitle")?.text = toolbarSubtitle()
        }

        fun applyPreset(minimal: Boolean) {
            KeyboardSettingsController.applyChromeStylePreset(this, minimal)
            dualRowToggle.isChecked = minimal
            hairlineDrawerToggle.isChecked = minimal
            spacebarBrandToggle.isChecked = minimal
            styleChromePresetPills(minimal)
            toolbarRow.findViewWithTag<TextView>("subtitle")?.text = toolbarSubtitle()
        }

        oneUiPill = TextView(this).apply {
            tag = TAG_CHROME_PRESET_ONE_UI
            text = "One UI"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                UiTapHaptics.tick(this)
                applyPreset(minimal = false)
            }
        }
        minimalPill = TextView(this).apply {
            tag = TAG_CHROME_PRESET_MINIMAL
            text = "Minimal"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginStart = dp(8)
            }
            setOnClickListener {
                UiTapHaptics.tick(this)
                applyPreset(minimal = true)
            }
        }
        presetRow.addView(oneUiPill)
        presetRow.addView(minimalPill)
        root.addView(presetRow)

        val (dualRowRow, builtDualRowToggle) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Dual-row top bar",
            subtitle = "Collapsible monochrome tool strip above predictions",
            checked = KeyboardSettingsController.isDualRowTopBarEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setDualRowTopBarEnabled(this, enabled)
            syncPresetFromIndividualToggles()
        }
        dualRowToggle = builtDualRowToggle
        dualRowToggle.tag = TAG_TOGGLE_DUAL_ROW_TOP_BAR

        val (hairlineDrawerRow, builtHairlineToggle) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "4-column hairline drawer",
            subtitle = "Flat scrolling tools grid with full-panel toolbar editor",
            checked = KeyboardSettingsController.isMinimalHairlineDrawerEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setMinimalHairlineDrawerEnabled(this, enabled)
            syncPresetFromIndividualToggles()
        }
        hairlineDrawerToggle = builtHairlineToggle
        hairlineDrawerToggle.tag = TAG_TOGGLE_MINIMAL_DRAWER

        val (spacebarBrandRow, builtSpacebarBrandToggle) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "\"Rhema Cadence\" spacebar label",
            subtitle = "Show a muted brand label on the spacebar",
            checked = KeyboardSettingsController.isSpacebarBrandLabelEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setSpacebarBrandLabelEnabled(this, enabled)
            syncPresetFromIndividualToggles()
        }
        spacebarBrandToggle = builtSpacebarBrandToggle
        spacebarBrandToggle.tag = TAG_TOGGLE_SPACEBAR_BRAND

        val (commaMicRow, commaMicToggle) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Comma-key mic shortcut",
            subtitle = "Long-press comma to start voice dictation",
            checked = KeyboardSettingsController.isCommaMicLongPressEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setCommaMicLongPressEnabled(this, enabled)
        }
        commaMicToggle.tag = TAG_TOGGLE_COMMA_MIC

        styleChromePresetPills(KeyboardSettingsController.isMinimalChromePresetActive(this))
        addFlatRows(root, listOf(dualRowRow, hairlineDrawerRow, spacebarBrandRow, commaMicRow))

        root.addView(sectionHeader("Keys"))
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
        val maxIcons = if (KeyboardSettingsController.isDualRowTopBarEnabled(this)) {
            MAX_MINIMAL_TOOLBAR_ICONS
        } else {
            MAX_TOOLBAR_ICONS
        }
        val counterHeader = sectionHeader("Toolbar icons (${selectedKeys.size} / $maxIcons selected)")
        root.addView(counterHeader)

        val available = KeyboardSettingsController.getAvailableToolbarKeys()
        val keyRows = available.map { key ->
            lateinit var handle: KeyboardSettingsPickers.SelectableRowHandle
            handle = KeyboardSettingsPickers.selectableRowWithHandle(
                context = this,
                title = KeyboardSettingsPolicy.toolbarKeyLabel(key),
                subtitle = null,
                selected = key in selectedKeys,
                icon = KeyboardSettingsPolicy.toolbarKeyIconRes(key),
            ) {
                val nowSelected: Boolean
                if (key in selectedKeys) {
                    selectedKeys.remove(key)
                    nowSelected = false
                } else {
                    if (selectedKeys.size >= maxIcons) {
                        toast("You can select up to $maxIcons toolbar icons.")
                        return@selectableRowWithHandle
                    }
                    selectedKeys.add(key)
                    nowSelected = true
                }
                KeyboardSettingsController.setToolbarKeys(this, selectedKeys)
                counterHeader.text = "Toolbar icons (${selectedKeys.size} / $maxIcons selected)"
                handle.setSelectedState(nowSelected)
            }
            handle.row
        }
        addFlatRows(root, keyRows)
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

    private fun buildFontSizeContent(): LinearLayout {
        val root = vertical(0, 0)
        val fontPct = (KeyboardSettingsController.getFontSizeScale(this) * 100f).roundToInt()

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

        val resetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(24), dp(14), dp(24), dp(16))
        }
        resetRow.addView(
            KeyboardSettingsPickers.buildPillButton(this, "Reset") {
                KeyboardSettingsController.setFontSizeScale(this, 1.0f)
                sampleText.textSize = 18f
                fontSliderHandle.setValueSilently(100)
            }.apply {
                tag = TAG_FONT_SIZE_RESET_BTN
            },
        )
        root.addView(resetRow)
        return root
    }

    // ---- Sound & vibration (Page.SOUND_AND_VIBRATION) ----

    private fun buildSoundAndVibrationContent(): LinearLayout {
        val root = vertical(0, 0)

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

        addFlatRows(root, listOf(vibrateRow, soundRow))
        return root
    }

    // ---- Full Clipboard & Text Shortcuts Manager (Page.CLIPBOARD) ----

    private fun buildClipboardContent(): LinearLayout {
        val root = vertical(0, 0)
        val primaryText = attrColor(android.R.attr.textColorPrimary)
        val accent = attrColor(com.google.android.material.R.attr.colorPrimary)
        val surfaceSubtle = ContextCompat.getColor(this, R.color.oneui_card_surface_subtle)

        val (rememberRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Remember copied items",
            subtitle = "All copied text will be saved in clipboard",
            checked = KeyboardSettingsController.isClipboardHistoryEnabled(this),
            icon = R.drawable.ic_kb_settings_clipboard,
            switchTag = TAG_CLIPBOARD_HISTORY_TOGGLE,
        ) { enabled ->
            KeyboardSettingsController.setClipboardHistoryEnabled(this, enabled)
        }
        root.addView(rememberRow)

        val clipsContainer = vertical(0, 0)

        // Inline Undo delete bar (140ms fade, 5s auto-dismiss)
        val undoBar = LinearLayout(this).apply {
            tag = TAG_CLIPBOARD_UNDO_BAR
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(10), dp(14), dp(10))
            background = OneUiComponents.roundedBg(
                fillColor = surfaceSubtle,
                radiusPx = dp(12).toFloat(),
                strokeWidthPx = 1,
                strokeColor = OneUiComponents.hairlineColor(this@KeyboardSettingsActivity),
            )
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
        undoBar.addView(TextView(this).apply {
            text = "Clip deleted"
            textSize = 13.5f
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        })
        undoBar.addView(TextView(this).apply {
            tag = TAG_CLIPBOARD_UNDO_BTN
            text = "Undo delete"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            isClickable = true
            isFocusable = true
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                UiTapHaptics.tick(this)
                restorePendingClipboardDelete()
            }
        })
        clipboardUndoBar = undoBar

        lateinit var refreshClipList: () -> Unit

        fun deleteClipWithUndo(clipId: Long) {
            finalizePendingDeletedClip()
            val deleted = KeyboardSettingsController.deleteClip(
                context = this,
                id = clipId,
                allowPinned = true,
                deleteFileImmediately = false,
            ) ?: return
            pendingDeletedClip = deleted
            refreshClipList()
            showClipboardUndoBar()
        }

        refreshClipList = {
            clipsContainer.removeAllViews()
            val clips = KeyboardSettingsController.getClipboardClips(this)
                .sortedWith(compareByDescending<ClipboardClipItem> { it.isPinned }.thenByDescending { it.timeStamp })
            if (clips.isEmpty()) {
                clipsContainer.addView(KeyboardSettingsPickers.buildClipboardEmptyTips(this))
            } else {
                clips.forEach { clip ->
                    val row = KeyboardSettingsPickers.buildClipboardManagerRow(
                        context = this,
                        clip = clip,
                        onEdit = {
                            showManagedDialog(
                                KeyboardSettingsPickers.showClipEditorDialog(
                                    context = this,
                                    existingClip = clip,
                                    onSave = { content, shortcut ->
                                        KeyboardSettingsController.updateClip(this, clip.id, content, shortcut)
                                        refreshClipList()
                                    },
                                    onDelete = {
                                        deleteClipWithUndo(clip.id)
                                    },
                                ),
                            )
                        },
                        onTogglePin = {
                            KeyboardSettingsController.togglePinClip(this, clip.id)
                            refreshClipList()
                        },
                        onSwipeDelete = {
                            deleteClipWithUndo(clip.id)
                        },
                    )
                    clipsContainer.addView(row)
                }
            }
        }
        clipboardListRefresher = refreshClipList

        val addClipRow = OneUiComponents.flatActionRow(
            context = this,
            label = "+ Add a new clip",
            subtitle = "Save pinned text with an optional single-word shortcut",
            titleTag = true,
        ) {
            showManagedDialog(
                KeyboardSettingsPickers.showClipEditorDialog(
                    context = this,
                    existingClip = null,
                    onSave = { content, shortcut ->
                        KeyboardSettingsController.addManualClip(
                            context = this,
                            content = content,
                            shortcut = shortcut,
                            pinned = true,
                        )
                        refreshClipList()
                    },
                ),
            )
        }.apply {
            tag = TAG_CLIPBOARD_ADD_BTN
        }
        root.addView(addClipRow)
        root.addView(undoBar)

        root.addView(sectionHeader("Saved clips"))
        root.addView(clipsContainer)
        refreshClipList()

        root.addView(sectionHeader("Clipboard options"))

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
        root.addView(clipboardRetentionRow)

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
        root.addView(screenshotAutoCaptureRow)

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
            root.addView(partialWarningRow)
        }

        return root
    }

    internal fun triggerClipSwipeDeleteForTest(clipId: Long) {
        if (currentPage != Page.CLIPBOARD) return
        finalizePendingDeletedClip()
        val deleted = KeyboardSettingsController.deleteClip(
            context = this,
            id = clipId,
            allowPinned = true,
            deleteFileImmediately = false,
        ) ?: return
        pendingDeletedClip = deleted
        clipboardListRefresher?.invoke()
        showClipboardUndoBar()
    }

    private fun showClipboardUndoBar() {
        val bar = clipboardUndoBar ?: return
        clipboardUndoRunnable?.let { clipboardUndoHandler.removeCallbacks(it) }
        bar.animate().cancel()
        bar.visibility = View.VISIBLE
        if (OneUiComponents.areAnimationsEnabled(this)) {
            bar.alpha = 0f
            bar.animate()
                .alpha(1f)
                .setDuration(OneUiComponents.DURATION_UNDO_FADE_MS)
                .setInterpolator(OneUiComponents.EXIT_INTERPOLATOR)
                .start()
        } else {
            bar.alpha = 1f
        }
        val timeout = Runnable { dismissClipboardUndoBar(finalizePending = true) }
        clipboardUndoRunnable = timeout
        clipboardUndoHandler.postDelayed(timeout, CLIPBOARD_UNDO_TIMEOUT_MS)
    }

    private fun restorePendingClipboardDelete() {
        val pending = pendingDeletedClip ?: return
        pendingDeletedClip = null
        clipboardUndoRunnable?.let { clipboardUndoHandler.removeCallbacks(it) }
        clipboardUndoRunnable = null
        KeyboardSettingsController.restoreDeletedClip(this, pending)
        clipboardListRefresher?.invoke()
        dismissClipboardUndoBar(finalizePending = false)
    }

    private fun finalizePendingDeletedClip() {
        clipboardUndoRunnable?.let { clipboardUndoHandler.removeCallbacks(it) }
        clipboardUndoRunnable = null
        val pending = pendingDeletedClip ?: return
        pendingDeletedClip = null
        KeyboardSettingsController.finalizeDeletedClipFile(this, pending)
    }

    private fun dismissClipboardUndoBar(finalizePending: Boolean) {
        if (finalizePending) {
            finalizePendingDeletedClip()
        } else {
            clipboardUndoRunnable?.let { clipboardUndoHandler.removeCallbacks(it) }
            clipboardUndoRunnable = null
        }
        val bar = clipboardUndoBar ?: return
        bar.animate().cancel()
        if (bar.visibility != View.VISIBLE) return
        if (OneUiComponents.areAnimationsEnabled(this)) {
            bar.animate()
                .alpha(0f)
                .setDuration(OneUiComponents.DURATION_UNDO_FADE_MS)
                .setInterpolator(OneUiComponents.EXIT_INTERPOLATOR)
                .withEndAction {
                    bar.visibility = View.GONE
                    bar.alpha = 1f
                }
                .start()
        } else {
            bar.visibility = View.GONE
            bar.alpha = 1f
        }
    }

    private fun dismissClipboardUndoImmediate(finalizePending: Boolean) {
        if (finalizePending) {
            finalizePendingDeletedClip()
        } else {
            clipboardUndoRunnable?.let { clipboardUndoHandler.removeCallbacks(it) }
            clipboardUndoRunnable = null
        }
        clipboardUndoBar?.let { bar ->
            bar.animate().cancel()
            bar.visibility = View.GONE
            bar.alpha = 1f
        }
    }

    // ---- Reset (Page.RESET) ----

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

    // ---- Screenshot Auto-Capture Permission Flow ----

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
                refreshActiveScreenPreservingScroll()
            }
            ScreenshotAccessState.PARTIAL_LIMITED -> {
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, false)
                refreshActiveScreenPreservingScroll()
                showScreenshotPartialAccessDialog()
            }
            ScreenshotAccessState.DENIED -> {
                hasRequestedScreenshotPermission = true
                KeyboardSettingsController.setScreenshotAutoCaptureEnabled(this, false)
                refreshActiveScreenPreservingScroll()
            }
        }
    }

    private fun refreshActiveScreenPreservingScroll() {
        if (currentPage == Page.ROOT) {
            captureRootScrollY()
            renderPage(Page.ROOT, restoreRootScroll = true)
        } else if (currentPage == Page.CLIPBOARD) {
            renderPage(Page.CLIPBOARD, restoreRootScroll = false)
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
        const val EXTRA_INITIAL_PAGE = "initial_page"

        private const val STATE_PAGE = "keyboard_settings_page"
        private const val STATE_THEME_TAB = "keyboard_settings_theme_tab"
        private const val STATE_THEME_FILTER = "keyboard_settings_theme_filter"
        private const val STATE_ROOT_SCROLL_Y = "keyboard_settings_root_scroll_y"
        private const val STATE_HAS_REQUESTED_SCREENSHOT_PERMISSION = "keyboard_settings_has_requested_screenshot_perm"
        private const val STATE_PENDING_ENABLE_SCREENSHOT_AFTER_SETTINGS = "keyboard_settings_pending_enable_screenshot"
        private const val CLIPBOARD_UNDO_TIMEOUT_MS = 5_000L

        const val TAG_TRY_FAB = "keyboard_try_fab"
        const val TAG_TRY_FAB_ICON = "keyboard_try_fab_icon"
        const val TAG_TRY_FAB_LABEL = "keyboard_try_fab_label"
        const val TAG_TRY_BAR = "keyboard_try_bar"
        const val TAG_TRY_INPUT = "keyboard_try_input"

        const val TAG_THEME_CREATE_BTN = "keyboard_theme_create_btn"
        const val TAG_THEME_CREATE_CARD = "keyboard_theme_create_card"
        const val TAG_THEME_FILTER_BTN = "keyboard_theme_filter_btn"
        const val TAG_THEME_FILTER_PREFIX = "keyboard_theme_filter_"
        const val TAG_THEME_FILTER_SHEET_RESET = "keyboard_theme_filter_sheet_reset"
        const val TAG_THEME_FILTER_SHEET_APPLY = "keyboard_theme_filter_sheet_apply"

        const val TAG_CLIPBOARD_HISTORY_TOGGLE = "keyboard_clipboard_history_toggle"
        const val TAG_CLIPBOARD_ADD_BTN = "keyboard_clipboard_add_btn"
        const val TAG_CLIPBOARD_UNDO_BAR = "keyboard_clipboard_undo_bar"
        const val TAG_CLIPBOARD_UNDO_BTN = "keyboard_clipboard_undo_btn"
        const val TAG_CLIPBOARD_EMPTY_TIPS = "keyboard_clipboard_empty_tips"
        const val TAG_CLIP_ITEM_PREFIX = "keyboard_clip_item_"
        const val TAG_CLIP_PIN_PREFIX = "keyboard_clip_pin_"
        const val TAG_CLIP_EDITOR_CONTENT = "keyboard_clip_editor_content"
        const val TAG_CLIP_EDITOR_SHORTCUT = "keyboard_clip_editor_shortcut"
        const val TAG_CLIP_EDITOR_ERROR = "keyboard_clip_editor_error"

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
        const val TAG_EMOJI_SIZE_RESET_BTN = "keyboard_emoji_size_reset_btn"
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
        const val TAG_CHROME_PRESET_ONE_UI = "keyboard_chrome_preset_one_ui"
        const val TAG_CHROME_PRESET_MINIMAL = "keyboard_chrome_preset_minimal"
        const val TAG_TOGGLE_DUAL_ROW_TOP_BAR = "keyboard_toggle_dual_row_top_bar"
        const val TAG_TOGGLE_MINIMAL_DRAWER = "keyboard_toggle_minimal_drawer"
        const val TAG_TOGGLE_SPACEBAR_BRAND = "keyboard_toggle_spacebar_brand"
        const val TAG_TOGGLE_COMMA_MIC = "keyboard_toggle_comma_mic"
        const val TAG_TOGGLE_DEDICATED_EMOJI_KEY = "keyboard_toggle_dedicated_emoji_key"
        const val TAG_TOGGLE_EMOJI_ON_ENTER_KEY = "keyboard_toggle_emoji_on_enter_key"
        private const val STATE_TRY_BAR_OPEN = "kb_settings_try_bar_open"
        private const val STATE_TRY_BAR_TEXT = "kb_settings_try_bar_text"
        private const val DURATION_FAB_ICON_MORPH_MS = 150L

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
