package com.trevornk.ramblr

import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.yeshua.rhemacadence.keyboard.CustomThemeColors
import com.yeshua.rhemacadence.keyboard.HighContrastPalette
import com.yeshua.rhemacadence.keyboard.KeyboardPrefsMigration
import com.yeshua.rhemacadence.keyboard.KeyboardRuntimeInit
import com.yeshua.rhemacadence.keyboard.KeyboardSettingsController
import com.yeshua.rhemacadence.keyboard.LandscapeKeyboardMode
import com.yeshua.rhemacadence.keyboard.OneUiKeyCapStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardPalettes
import com.yeshua.rhemacadence.keyboard.OneUiPaletteSpec
import com.yeshua.rhemacadence.keyboard.OneUiThemeMode
import com.yeshua.rhemacadence.keyboard.PortraitKeyboardMode
import helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
import helium314.keyboard.latin.utils.ToolbarKey
import kotlin.math.roundToInt

/**
 * Dedicated Samsung One UI 9 / 9.5 Keyboard Settings screen in `:app`.
 *
 * All preferences delegate to `:keyboard`'s [KeyboardSettingsController] and trigger live IME
 * reloads via [com.yeshua.rhemacadence.keyboard.RhemaLatinIME.requestLiveReload].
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
    private var selectedThemeTab: Int = 0
    private var activeDialog: AlertDialog? = null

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
        renderPage(currentPage)
    }

    override fun onResume() {
        super.onResume()
        renderPage(currentPage)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PAGE, currentPage.name)
        outState.putInt(STATE_THEME_TAB, selectedThemeTab)
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        activeDialog = null
        super.onDestroy()
    }

    private fun navigateTo(page: Page) {
        currentPage = page
        renderPage(page)
    }

    internal fun navigateBack() {
        if (currentPage != Page.ROOT) {
            currentPage = Page.ROOT
            renderPage(Page.ROOT)
        } else {
            finish()
        }
    }

    private fun showManagedDialog(dialog: AlertDialog) {
        activeDialog?.dismiss()
        activeDialog = dialog
    }

    private fun renderPage(page: Page) {
        backCallback.isEnabled = (page != Page.ROOT)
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
        setOneUiScreenContent(
            title = page.title,
            showBack = true,
            icon = if (page == Page.ROOT) R.drawable.ic_settings_keyboard else null,
            content = content,
            onBack = { navigateBack() },
        )
    }

    // ---- Root screen ----

    private fun buildRootContent(): LinearLayout {
        val root = vertical(0, 0)

        // 1. Languages and types
        root.addView(sectionHeader("Languages and types"))
        val langCard = oneUiCard()
        val langRows = linkedMapOf<String, LinearLayout>()
        val activeLang = KeyboardSettingsController.getActiveLanguageTag(this)
        val languages = listOf("en-GB", "en-US")

        fun updateLanguageDots(selectedTag: String) {
            langRows.forEach { (tag, row) ->
                val selected = tag.equals(selectedTag, ignoreCase = true)
                row.findViewWithTag<FrameLayout>("selected")?.let { dot ->
                    OneUiComponents.setSelectionDotChecked(dot, selected)
                }
                row.findViewWithTag<FrameLayout>("unselected")?.let { dot ->
                    OneUiComponents.setSelectionDotChecked(dot, selected)
                }
                row.findViewWithTag<TextView>("title")?.apply {
                    setTextColor(
                        if (selected) attrColor(com.google.android.material.R.attr.colorPrimary)
                        else attrColor(android.R.attr.textColorPrimary),
                    )
                    typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
                }
            }
        }

        languages.forEachIndexed { idx, tag ->
            val selected = tag.equals(activeLang, ignoreCase = true)
            val row = KeyboardSettingsPickers.selectableRow(
                context = this,
                title = KeyboardSettingsPolicy.languageLabel(tag),
                subtitle = "QWERTY",
                selected = selected,
            ) {
                KeyboardSettingsController.setActiveLanguageTag(this, tag)
                updateLanguageDots(tag)
            }
            langRows[tag] = row
            langCard.addView(row)
            if (idx < languages.lastIndex) langCard.addView(hairlineDivider())
        }
        root.addView(langCard)

        // 2. Smart typing
        root.addView(sectionHeader("Smart typing"))
        val smartCard = oneUiCard()

        val (predictiveRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Predictive text",
            subtitle = "Show word suggestions above the keyboard while typing",
            checked = KeyboardSettingsController.isShowSuggestionsEnabled(this),
            switchTag = TAG_PREDICTIVE_TEXT_SWITCH,
        ) { enabled ->
            KeyboardSettingsController.setShowSuggestionsEnabled(this, enabled)
        }
        smartCard.addView(predictiveRow)
        smartCard.addView(hairlineDivider())

        val (autoReplaceRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Auto replace",
            subtitle = "Automatically replace mistyped words when pressing Space",
            checked = KeyboardSettingsController.isAutoCorrectEnabled(this),
            switchTag = TAG_AUTO_REPLACE_SWITCH,
        ) { enabled ->
            KeyboardSettingsController.setAutoCorrectEnabled(this, enabled)
        }
        smartCard.addView(autoReplaceRow)
        smartCard.addView(hairlineDivider())

        val (nextWordRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Next-word predictions",
            subtitle = "Suggest the next word based on previous words",
            checked = KeyboardSettingsController.isNextWordPredictionEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setNextWordPredictionEnabled(this, enabled)
        }
        smartCard.addView(nextWordRow)
        smartCard.addView(hairlineDivider())

        val (suggestEmojiRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Suggest emojis",
            subtitle = "Offer matching emojis in the suggestion strip",
            checked = KeyboardSettingsController.isSuggestEmojisEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setSuggestEmojisEnabled(this, enabled)
        }
        smartCard.addView(suggestEmojiRow)
        smartCard.addView(hairlineDivider())

        smartCard.addView(
            settingsRow(
                title = "Text shortcuts",
                subtitle = "Manage personal words and expansion shortcuts",
            ) {
                navigateTo(Page.TEXT_SHORTCUTS)
            },
        )
        smartCard.addView(hairlineDivider())

        smartCard.addView(
            settingsRow(
                title = "More typing options",
                subtitle = "Auto capitalise, double-space full stop, auto spacing",
            ) {
                navigateTo(Page.MORE_TYPING_OPTIONS)
            },
        )
        root.addView(smartCard)

        // 3. Style and layout
        root.addView(sectionHeader("Style and layout"))
        val styleCard = oneUiCard()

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
            onRowClick = { navigateTo(Page.TOOLBAR) },
            onToggle = { enabled ->
                KeyboardSettingsController.setToolbarEnabled(this, enabled)
                toolbarRow.findViewWithTag<TextView>("subtitle")?.text = toolbarSubtitle()
            },
        )
        toolbarRow = builtToolbarRow
        styleCard.addView(toolbarRow)
        styleCard.addView(hairlineDivider())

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
            switchTag = TAG_HIGH_CONTRAST_SWITCH,
            onRowClick = { navigateTo(Page.HIGH_CONTRAST) },
            onToggle = { enabled ->
                KeyboardSettingsController.setHighContrastEnabled(this, enabled)
                hcRow.findViewWithTag<TextView>("subtitle")?.text = highContrastSubtitle()
                refreshThemeRow()
            },
        )
        hcRow = builtHcRow
        styleCard.addView(hcRow)
        styleCard.addView(hairlineDivider())

        themeRow = settingsRow(
            title = "Theme",
            subtitle = KeyboardSettingsPolicy.themeRowSubtitle(
                KeyboardSettingsController.isHighContrastEnabled(this),
                KeyboardSettingsController.getThemeMode(this),
            ),
        ) {
            if (KeyboardSettingsController.isHighContrastEnabled(this)) return@settingsRow
            navigateTo(Page.THEME)
        }.apply {
            tag = TAG_THEME_ROW
        }
        refreshThemeRow()
        styleCard.addView(themeRow)
        styleCard.addView(hairlineDivider())

        val portraitMode = KeyboardSettingsController.getPortraitMode(this)
        val landscapeMode = KeyboardSettingsController.getLandscapeMode(this)
        styleCard.addView(
            settingsRow(
                title = "Mode",
                subtitle = "${KeyboardSettingsPolicy.portraitModeLabel(portraitMode)} / ${KeyboardSettingsPolicy.landscapeModeLabel(landscapeMode)}",
            ) {
                navigateTo(Page.MODE)
            },
        )
        styleCard.addView(hairlineDivider())

        val heightPct = (KeyboardSettingsController.getKeyboardHeightScale(this) * 100f).roundToInt()
        val alphaPct = KeyboardSettingsController.getKeyFillAlphaPercent(this)
        styleCard.addView(
            settingsRow(
                title = "Size and transparency",
                subtitle = "Height $heightPct% \u00b7 Key transparency $alphaPct%",
            ) {
                navigateTo(Page.SIZE_AND_TRANSPARENCY)
            },
        )
        styleCard.addView(hairlineDivider())

        val numRowLabel = if (KeyboardSettingsController.isNumberRowEnabled(this)) "Number keys on" else "Number keys off"
        val bordersLabel = if (KeyboardSettingsController.isKeyBordersEnabled(this)) "Borders on" else "Borders off"
        styleCard.addView(
            settingsRow(
                title = "Layout",
                subtitle = "$numRowLabel \u00b7 $bordersLabel",
            ) {
                navigateTo(Page.LAYOUT)
            },
        )
        styleCard.addView(hairlineDivider())

        val fontPct = (KeyboardSettingsController.getFontSizeScale(this) * 100f).roundToInt()
        styleCard.addView(
            settingsRow(
                title = "Font size",
                subtitle = "$fontPct%",
            ) {
                navigateTo(Page.FONT_SIZE)
            },
        )
        root.addView(styleCard)

        // 4. Swipe, touch, and feedback
        root.addView(sectionHeader("Swipe, touch, and feedback"))
        val feedbackCard = oneUiCard()

        val swipeSubtitle = if (KeyboardSettingsController.isSpacebarCursorControlEnabled(this)) {
            "Cursor control"
        } else {
            "None"
        }
        feedbackCard.addView(
            settingsRow(
                title = "Keyboard swipe controls",
                subtitle = swipeSubtitle,
            ) {
                navigateTo(Page.SWIPE_CONTROLS)
            },
        )
        feedbackCard.addView(hairlineDivider())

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
        feedbackCard.addView(delayRow)
        feedbackCard.addView(hairlineDivider())

        val (vibrateRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Key-press vibration",
            subtitle = "Vibrate when tapping keys",
            checked = KeyboardSettingsController.isVibrationEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setVibrationEnabled(this, enabled)
        }
        feedbackCard.addView(vibrateRow)
        feedbackCard.addView(hairlineDivider())

        val (soundRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Key-press sound",
            subtitle = "Play sound when tapping keys",
            checked = KeyboardSettingsController.isSoundEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setSoundEnabled(this, enabled)
        }
        feedbackCard.addView(soundRow)
        root.addView(feedbackCard)

        // 5. Reset
        root.addView(sectionHeader("Reset"))
        val resetCard = oneUiCard()
        resetCard.addView(
            settingsRow(
                title = "Reset to default settings",
                subtitle = "Restore keyboard preferences or erase learned words",
            ) {
                navigateTo(Page.RESET)
            },
        )
        root.addView(resetCard)

        // 6. Compact 1-line engine status footer
        val engineStatus = RhemaKeyboardBridgeStub.getCurrentEngineStatus()
        val footer = TextView(this).apply {
            tag = TAG_ENGINE_STATUS_FOOTER
            text = engineStatus.toFooterSummary()
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(attrColor(android.R.attr.textColorSecondary))
            setPadding(dp(24), dp(8), dp(24), dp(12))
            isClickable = true
            isFocusable = true
            OneUiComponents.applySelectableRipple(this)
            setOnClickListener {
                UiTapHaptics.tick(this)
                showManagedDialog(
                    KeyboardSettingsPickers.showEngineStatusDialog(
                        this@KeyboardSettingsActivity,
                        RhemaKeyboardBridgeStub.getCurrentEngineStatus(),
                    ),
                )
            }
        }
        root.addView(footer)

        return root
    }

    // ---- Sub-pages ----

    private fun buildTextShortcutsContent(): LinearLayout {
        val root = vertical(0, 0)
        root.addView(
            explainer("Words and shortcuts saved here appear in suggestions across your apps."),
        )

        val addCard = oneUiCard()
        addCard.addView(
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
        root.addView(addCard)

        root.addView(sectionHeader("Saved entries"))
        val listCard = oneUiCard()
        when (val result = PersonalDictionaryHelper.loadEntries(this)) {
            is PersonalDictionaryHelper.DictionaryResult.Unavailable -> {
                listCard.addView(
                    settingsRow(
                        title = "Personal dictionary unavailable",
                        subtitle = result.reason,
                    ),
                )
            }
            is PersonalDictionaryHelper.DictionaryResult.Loaded -> {
                if (result.entries.isEmpty()) {
                    listCard.addView(
                        settingsRow(
                            title = "No text shortcuts yet",
                            subtitle = "Tap \"+ Add text shortcut\" above to create one.",
                        ),
                    )
                } else {
                    result.entries.forEachIndexed { idx, entry ->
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
                        listCard.addView(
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
                            },
                        )
                        if (idx < result.entries.lastIndex) listCard.addView(hairlineDivider())
                    }
                }
            }
        }
        root.addView(listCard)
        return root
    }

    private fun buildMoreTypingOptionsContent(): LinearLayout {
        val root = vertical(0, 0)
        val card = oneUiCard()

        val (autoCapRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Auto capitalise",
            subtitle = "Capitalise the first letter of each sentence",
            checked = KeyboardSettingsController.isAutoCapEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setAutoCapEnabled(this, enabled)
        }
        card.addView(autoCapRow)
        card.addView(hairlineDivider())

        val (doubleSpaceRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Double tap space bar to add full stop",
            subtitle = "Insert a full stop followed by a space when double-tapping Space",
            checked = KeyboardSettingsController.isDoubleSpacePeriodEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setDoubleSpacePeriodEnabled(this, enabled)
        }
        card.addView(doubleSpaceRow)
        card.addView(hairlineDivider())

        val (autoSpaceRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Auto spacing",
            subtitle = "Insert spaces automatically after accepted suggestions and punctuation",
            checked = KeyboardSettingsController.isAutoSpacingEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setAutoSpacingEnabled(this, enabled)
        }
        card.addView(autoSpaceRow)

        root.addView(card)
        return root
    }

    private fun buildToolbarContent(): LinearLayout {
        val root = vertical(0, 0)
        val masterCard = oneUiCard()
        val (masterRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Show keyboard toolbar",
            subtitle = "Display quick-access tool icons above the keyboard",
            checked = KeyboardSettingsController.isToolbarEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setToolbarEnabled(this, enabled)
        }
        masterCard.addView(masterRow)
        root.addView(masterCard)

        val selectedKeys = KeyboardSettingsController.getToolbarKeys(this).toMutableList()
        val counterHeader = sectionHeader("Toolbar icons (${selectedKeys.size} / $MAX_TOOLBAR_ICONS selected)")
        root.addView(counterHeader)

        val available = KeyboardSettingsController.getAvailableToolbarKeys()
        val card = oneUiCard()
        available.forEachIndexed { idx, key ->
            var rowRef: LinearLayout? = null
            val row = KeyboardSettingsPickers.selectableRow(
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
                        return@selectableRow
                    }
                    selectedKeys.add(key)
                    nowSelected = true
                }
                KeyboardSettingsController.setToolbarKeys(this, selectedKeys)
                counterHeader.text = "Toolbar icons (${selectedKeys.size} / $MAX_TOOLBAR_ICONS selected)"
                rowRef?.let { r ->
                    r.findViewWithTag<FrameLayout>("selected")?.let { OneUiComponents.setSelectionDotChecked(it, nowSelected) }
                    r.findViewWithTag<FrameLayout>("unselected")?.let { OneUiComponents.setSelectionDotChecked(it, nowSelected) }
                    r.findViewWithTag<TextView>("title")?.apply {
                        setTextColor(
                            if (nowSelected) attrColor(com.google.android.material.R.attr.colorPrimary)
                            else attrColor(android.R.attr.textColorPrimary),
                        )
                        typeface = Typeface.create("sans-serif-medium", if (nowSelected) Typeface.BOLD else Typeface.NORMAL)
                    }
                }
            }
            rowRef = row
            card.addView(row)
            if (idx < available.lastIndex) card.addView(hairlineDivider())
        }
        root.addView(card)
        return root
    }

    private fun buildHighContrastContent(): LinearLayout {
        val root = vertical(0, 0)

        val toggleCard = oneUiCard()
        val (hcRow, hcSwitch) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "High contrast keyboard",
            subtitle = "Override theme colors with high-visibility key palettes",
            checked = KeyboardSettingsController.isHighContrastEnabled(this),
            switchTag = TAG_HIGH_CONTRAST_SWITCH,
        ) { enabled ->
            KeyboardSettingsController.setHighContrastEnabled(this, enabled)
            renderPage(Page.HIGH_CONTRAST)
        }
        toggleCard.addView(hcRow)
        root.addView(toggleCard)

        root.addView(sectionHeader("High-contrast palettes"))
        val currentPalette = KeyboardSettingsController.getHighContrastPalette(this)
        val palettes = HighContrastPalette.entries
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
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
                    val tile = KeyboardSettingsPickers.buildHighContrastTile(
                        context = this,
                        palette = palette,
                        spec = OneUiKeyboardPalettes.highContrastSpec(palette),
                        selected = palette == currentPalette,
                    ) {
                        KeyboardSettingsController.setHighContrastPalette(this, palette)
                        if (!hcSwitch.isChecked) {
                            KeyboardSettingsController.setHighContrastEnabled(this, true)
                        }
                        renderPage(Page.HIGH_CONTRAST)
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                            if (col == 0) marginEnd = dp(10)
                        }
                    }
                    row.addView(tile)
                    idx++
                }
            }
            grid.addView(row)
        }
        root.addView(grid)

        root.addView(sectionHeader("Test keyboard"))
        root.addView(KeyboardSettingsPickers.buildLiveKeyboardPreviewCard(this))
        return root
    }

    private fun buildThemeContent(): LinearLayout {
        val root = vertical(0, 0)

        val previewHost = FrameLayout(this)
        lateinit var refreshPreview: () -> Unit

        val modeCard = oneUiCard()
        val modes = OneUiThemeMode.entries
        val modeRows = linkedMapOf<OneUiThemeMode, LinearLayout>()

        fun updateModeSelection(selectedMode: OneUiThemeMode) {
            modeRows.forEach { (mode, row) ->
                val selected = mode == selectedMode
                row.findViewWithTag<FrameLayout>("selected")?.let { OneUiComponents.setSelectionDotChecked(it, selected) }
                row.findViewWithTag<FrameLayout>("unselected")?.let { OneUiComponents.setSelectionDotChecked(it, selected) }
                row.findViewWithTag<TextView>("title")?.apply {
                    setTextColor(
                        if (selected) attrColor(com.google.android.material.R.attr.colorPrimary)
                        else attrColor(android.R.attr.textColorPrimary),
                    )
                    typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
                }
            }
        }

        val activeMode = KeyboardSettingsController.getThemeMode(this)
        modes.forEachIndexed { idx, mode ->
            val row = KeyboardSettingsPickers.selectableRow(
                context = this,
                title = KeyboardSettingsPolicy.themeModeLabel(mode),
                subtitle = if (mode == OneUiThemeMode.CUSTOM) "Customize key colors, key cap styles, and transparency below" else null,
                selected = mode == activeMode,
            ) {
                KeyboardSettingsController.setThemeMode(this, mode)
                updateModeSelection(mode)
                refreshPreview()
            }
            modeRows[mode] = row
            modeCard.addView(row)
            if (idx < modes.lastIndex) modeCard.addView(hairlineDivider())
        }
        root.addView(modeCard)

        root.addView(sectionHeader("Theme Park customiser"))
        root.addView(previewHost)

        val tabHost = FrameLayout(this)
        val editorHost = FrameLayout(this)

        fun resolvedPreviewSpec(): OneUiPaletteSpec {
            val mode = KeyboardSettingsController.getThemeMode(this)
            val custom = KeyboardSettingsController.getCustomThemeColors(this)
            val alpha = KeyboardSettingsController.getKeyFillAlphaPercent(this)
            val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            return OneUiKeyboardPalettes.oneUiSpec(
                mode = mode,
                isSystemNight = isNight,
                customColors = custom,
                keyCapStyle = custom.keyCapStyle,
                keyFillAlphaPercent = alpha,
            )
        }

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

        fun renderEditorTab() {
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
                val colorCard = oneUiCard()
                val custom = KeyboardSettingsController.getCustomThemeColors(this)
                val slots = listOf(
                    Triple("Surface", custom.surface) { c: CustomThemeColors, v: Int -> c.copy(surface = v) },
                    Triple("Key fill", custom.keyFill) { c: CustomThemeColors, v: Int -> c.copy(keyFill = v) },
                    Triple("Label", custom.label) { c: CustomThemeColors, v: Int -> c.copy(label = v) },
                    Triple("Functional key", custom.functionalKey) { c: CustomThemeColors, v: Int -> c.copy(functionalKey = v) },
                    Triple("Border", custom.border) { c: CustomThemeColors, v: Int -> c.copy(border = v) },
                    Triple("Accent", custom.accent) { c: CustomThemeColors, v: Int -> c.copy(accent = v) },
                )
                slots.forEachIndexed { idx, (label, colorValue, updater) ->
                    colorCard.addView(
                        KeyboardSettingsPickers.buildColorSwatchRow(this, label, colorValue) {
                            val latest = KeyboardSettingsController.getCustomThemeColors(this)
                            val initial = when (label) {
                                "Surface" -> latest.surface
                                "Key fill" -> latest.keyFill
                                "Label" -> latest.label
                                "Functional key" -> latest.functionalKey
                                "Border" -> latest.border
                                else -> latest.accent
                            }
                            showManagedDialog(
                                KeyboardSettingsPickers.showColorSwatchDialog(this, "$label color", initial) { chosenColor ->
                                    val updated = updater(KeyboardSettingsController.getCustomThemeColors(this), chosenColor)
                                    KeyboardSettingsController.setCustomThemeColors(this, updated)
                                    if (KeyboardSettingsController.getThemeMode(this) != OneUiThemeMode.CUSTOM) {
                                        KeyboardSettingsController.setThemeMode(this, OneUiThemeMode.CUSTOM)
                                        updateModeSelection(OneUiThemeMode.CUSTOM)
                                    }
                                    refreshPreview()
                                    renderEditorTab()
                                },
                            )
                        },
                    )
                    if (idx < slots.lastIndex) colorCard.addView(hairlineDivider())
                }
                editorHost.addView(colorCard)
            } else {
                val styleHost = vertical(0, 0)
                val currentStyle = KeyboardSettingsController.getKeyCapStyle(this)
                val previewSpec = resolvedPreviewSpec()
                val chipGrid = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                        marginStart = dp(16)
                        marginEnd = dp(16)
                        bottomMargin = dp(8)
                    }
                }
                val styles = OneUiKeyCapStyle.entries
                var sIdx = 0
                while (sIdx < styles.size) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                            bottomMargin = dp(8)
                        }
                    }
                    for (col in 0 until 2) {
                        if (sIdx < styles.size) {
                            val style = styles[sIdx]
                            row.addView(
                                KeyboardSettingsPickers.buildKeyCapStyleChip(
                                    context = this,
                                    style = style,
                                    spec = previewSpec,
                                    selected = style == currentStyle,
                                ) {
                                    KeyboardSettingsController.setKeyCapStyle(this, style)
                                    refreshPreview()
                                    renderEditorTab()
                                }.apply {
                                    layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                                        if (col == 0) marginEnd = dp(8)
                                    }
                                },
                            )
                            sIdx++
                        } else {
                            row.addView(View(this).apply {
                                layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
                            })
                        }
                    }
                    chipGrid.addView(row)
                }
                styleHost.addView(chipGrid)

                val alphaCard = oneUiCard()
                val currentAlpha = KeyboardSettingsController.getKeyFillAlphaPercent(this)
                alphaCard.addView(
                    KeyboardSettingsPickers.buildSliderControl(
                        context = this,
                        label = "Key fill transparency",
                        valueText = "$currentAlpha%",
                        min = CustomThemeColors.MIN_ALPHA_PERCENT,
                        max = CustomThemeColors.MAX_ALPHA_PERCENT,
                        current = currentAlpha,
                        enabled = true,
                        stepDelta = 5,
                    ) { nextAlpha ->
                        KeyboardSettingsController.setKeyFillAlphaPercent(this, nextAlpha)
                        refreshPreview()
                    },
                )
                styleHost.addView(alphaCard)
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
        val portraitCard = oneUiCard()
        val currentPortrait = KeyboardSettingsController.getPortraitMode(this)
        val portraitModes = PortraitKeyboardMode.entries
        portraitModes.forEachIndexed { idx, mode ->
            portraitCard.addView(
                KeyboardSettingsPickers.selectableRow(
                    context = this,
                    title = KeyboardSettingsPolicy.portraitModeLabel(mode),
                    selected = mode == currentPortrait,
                ) {
                    KeyboardSettingsController.setPortraitMode(this, mode)
                    renderPage(Page.MODE)
                },
            )
            if (idx < portraitModes.lastIndex) portraitCard.addView(hairlineDivider())
        }
        root.addView(portraitCard)

        root.addView(sectionHeader("Landscape view"))
        val landscapeCard = oneUiCard()
        val currentLandscape = KeyboardSettingsController.getLandscapeMode(this)
        val landscapeModes = LandscapeKeyboardMode.entries
        landscapeModes.forEachIndexed { idx, mode ->
            landscapeCard.addView(
                KeyboardSettingsPickers.selectableRow(
                    context = this,
                    title = KeyboardSettingsPolicy.landscapeModeLabel(mode),
                    selected = mode == currentLandscape,
                ) {
                    KeyboardSettingsController.setLandscapeMode(this, mode)
                    renderPage(Page.MODE)
                },
            )
            if (idx < landscapeModes.lastIndex) landscapeCard.addView(hairlineDivider())
        }
        root.addView(landscapeCard)
        return root
    }

    private fun buildSizeAndTransparencyContent(): LinearLayout {
        val root = vertical(0, 0)
        val hcEnabled = KeyboardSettingsController.isHighContrastEnabled(this)

        val sizeCard = oneUiCard()
        val heightPct = (KeyboardSettingsController.getKeyboardHeightScale(this) * 100f).roundToInt()
        sizeCard.addView(
            KeyboardSettingsPickers.buildSliderControl(
                context = this,
                label = "Keyboard height",
                valueText = "$heightPct%",
                min = 80,
                max = 130,
                current = heightPct,
                enabled = true,
                stepDelta = 5,
            ) { pct ->
                KeyboardSettingsController.setKeyboardHeightScale(this, pct / 100f)
            },
        )
        sizeCard.addView(hairlineDivider())

        val alphaPct = KeyboardSettingsController.getKeyFillAlphaPercent(this)
        sizeCard.addView(
            KeyboardSettingsPickers.buildSliderControl(
                context = this,
                label = "Key transparency",
                valueText = if (hcEnabled) "100%" else "$alphaPct%",
                min = CustomThemeColors.MIN_ALPHA_PERCENT,
                max = CustomThemeColors.MAX_ALPHA_PERCENT,
                current = if (hcEnabled) CustomThemeColors.MAX_ALPHA_PERCENT else alphaPct,
                enabled = !hcEnabled,
                disabledNote = if (hcEnabled) "Key transparency is locked to 100% while High contrast keyboard is on." else null,
                stepDelta = 5,
            ) { pct ->
                KeyboardSettingsController.setKeyFillAlphaPercent(this, pct)
            },
        )
        root.addView(sizeCard)

        val resetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(24), 0, dp(24), dp(12))
        }
        resetRow.addView(
            KeyboardSettingsPickers.buildPillButton(this, "Reset") {
                KeyboardSettingsController.setKeyboardHeightScale(this, 1.0f)
                if (!KeyboardSettingsController.isHighContrastEnabled(this)) {
                    KeyboardSettingsController.setKeyFillAlphaPercent(this, CustomThemeColors.MAX_ALPHA_PERCENT)
                }
                renderPage(Page.SIZE_AND_TRANSPARENCY)
            },
        )
        root.addView(resetRow)

        root.addView(sectionHeader("Test keyboard"))
        root.addView(KeyboardSettingsPickers.buildLiveKeyboardPreviewCard(this))
        return root
    }

    private fun buildLayoutContent(): LinearLayout {
        val root = vertical(0, 0)
        val card = oneUiCard()

        val (numberRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Number keys (1\u20130 row)",
            subtitle = "Show a dedicated number row above the letters",
            checked = KeyboardSettingsController.isNumberRowEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setNumberRowEnabled(this, enabled)
        }
        card.addView(numberRow)
        card.addView(hairlineDivider())

        val (bordersRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Key borders",
            subtitle = "Show distinct outlines around keys",
            checked = KeyboardSettingsController.isKeyBordersEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setKeyBordersEnabled(this, enabled)
        }
        card.addView(bordersRow)
        card.addView(hairlineDivider())

        val (hintsRow, _) = KeyboardSettingsPickers.switchRow(
            context = this,
            title = "Show key hints",
            subtitle = "Display secondary symbols on key corners",
            checked = KeyboardSettingsController.isKeyHintsEnabled(this),
        ) { enabled ->
            KeyboardSettingsController.setKeyHintsEnabled(this, enabled)
        }
        card.addView(hintsRow)

        root.addView(card)
        return root
    }

    private fun buildFontSizeContent(): LinearLayout {
        val root = vertical(0, 0)
        val fontPct = (KeyboardSettingsController.getFontSizeScale(this) * 100f).roundToInt()

        val card = oneUiCard()
        val sampleText = TextView(this).apply {
            text = "Aa Bb Cc 123"
            textSize = 18f * (fontPct / 100f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(attrColor(android.R.attr.textColorPrimary))
            setPadding(dp(24), dp(20), dp(24), dp(8))
        }
        card.addView(sampleText)
        card.addView(
            KeyboardSettingsPickers.buildSliderControl(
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
            },
        )
        root.addView(card)

        val resetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(24), 0, dp(24), dp(12))
        }
        resetRow.addView(
            KeyboardSettingsPickers.buildPillButton(this, "Reset") {
                KeyboardSettingsController.setFontSizeScale(this, 1.0f)
                renderPage(Page.FONT_SIZE)
            },
        )
        root.addView(resetRow)

        root.addView(sectionHeader("Test keyboard"))
        root.addView(KeyboardSettingsPickers.buildLiveKeyboardPreviewCard(this))
        return root
    }

    private fun buildSwipeControlsContent(): LinearLayout {
        val root = vertical(0, 0)
        root.addView(
            explainer("Glide typing is disabled. Choose how swiping across the space bar behaves."),
        )

        val cursorEnabled = KeyboardSettingsController.isSpacebarCursorControlEnabled(this)
        val card = oneUiCard()
        card.addView(
            KeyboardSettingsPickers.selectableRow(
                context = this,
                title = "Cursor control",
                subtitle = "Swipe across the space bar to move the cursor",
                selected = cursorEnabled,
            ) {
                KeyboardSettingsController.setSpacebarCursorControlEnabled(this, true)
                renderPage(Page.SWIPE_CONTROLS)
            },
        )
        card.addView(hairlineDivider())
        card.addView(
            KeyboardSettingsPickers.selectableRow(
                context = this,
                title = "None",
                subtitle = "Disable swipe gestures",
                selected = !cursorEnabled,
            ) {
                KeyboardSettingsController.setSpacebarCursorControlEnabled(this, false)
                renderPage(Page.SWIPE_CONTROLS)
            },
        )
        root.addView(card)
        return root
    }

    private fun buildResetContent(): LinearLayout {
        val root = vertical(0, 0)
        val card = oneUiCard()

        card.addView(
            settingsRow(
                title = "Reset keyboard settings",
                subtitle = "Restore One UI 9 theme, toolbar, layout, and typing defaults",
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
            },
        )
        card.addView(hairlineDivider())

        card.addView(
            settingsRow(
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
            },
        )

        root.addView(card)
        return root
    }

    companion object {
        private const val STATE_PAGE = "keyboard_settings_page"
        private const val STATE_THEME_TAB = "keyboard_settings_theme_tab"

        const val TAG_ENGINE_STATUS_FOOTER = "keyboard_engine_status_footer"
        const val TAG_THEME_ROW = "keyboard_theme_row"
        const val TAG_HIGH_CONTRAST_SWITCH = "keyboard_hc_switch"
        const val TAG_PREDICTIVE_TEXT_SWITCH = "keyboard_predictive_switch"
        const val TAG_AUTO_REPLACE_SWITCH = "keyboard_auto_replace_switch"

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
            "One UI 9 themes, layout, toolbar, and smart typing"
        }
    }
}
