// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.ClipData
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.compat.ClipboardManagerCompat
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.clipboard.ClipboardAdapter
import helium314.keyboard.keyboard.emoji.EmojiCategory
import helium314.keyboard.keyboard.internal.KeyDrawParams
import helium314.keyboard.keyboard.internal.KeyPreviewView
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.readFloatingHeight
import helium314.keyboard.latin.settings.readFloatingWidth
import helium314.keyboard.latin.settings.setFloatingKeyboardEnabled
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.ToolbarKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class K24CPolishAndBugKillTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        Settings.init(context)
        AccessibilityUtils.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        themedContext = ContextThemeWrapper(context, R.style.KeyboardTheme_Rounded_Base_Border)
    }

    @After
    fun tearDown() {
        setFloatingKeyboardEnabled(context, false)
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    @Test
    fun `InputAttributes enables suggestions on messaging and chat fields while excluding password and uri`() {
        val chatInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE
            packageName = "com.example.chat"
        }
        val chatAttrs = InputAttributes(chatInfo, false, context.packageName)
        assertTrue(chatAttrs.mShouldShowSuggestions)

        val uriInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val uriAttrs = InputAttributes(uriInfo, false, context.packageName)
        assertFalse(uriAttrs.mShouldShowSuggestions)

        val pwdInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val pwdAttrs = InputAttributes(pwdInfo, false, context.packageName)
        assertTrue(pwdAttrs.mIsPasswordField)
    }

    @Test
    fun `SuggestionStripView renders live dictionary predictions, shows chevron, and collapses to restore toolbar`() {
        val inflater = LayoutInflater.from(themedContext)
        val container = inflater.inflate(R.layout.strip_container, null, false)
        val view = container.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        view.layout(0, 0, 1080, 120)

        val collapseBtn = view.findViewById<ImageButton>(R.id.kb_collapse_suggestions_btn)
        val suggestionsStrip = view.findViewById<LinearLayout>(R.id.suggestions_strip)
        val toolbarContainer = view.findViewById<View>(R.id.toolbar_container)
        assertNotNull(collapseBtn)
        assertEquals(View.GONE, collapseBtn.visibility)

        val infos = ArrayList(
            listOf(
                SuggestedWords.SuggestedWordInfo("hello", "", 100, SuggestedWords.SuggestedWordInfo.KIND_TYPED, null, 0, 0),
                SuggestedWords.SuggestedWordInfo("world", "", 90, SuggestedWords.SuggestedWordInfo.KIND_CORRECTION, null, 0, 0),
                SuggestedWords.SuggestedWordInfo("help", "", 80, SuggestedWords.SuggestedWordInfo.KIND_PREDICTION, null, 0, 0),
            ),
        )
        val words = SuggestedWords(
            infos,
            infos,
            null,
            true,
            false,
            false,
            SuggestedWords.INPUT_STYLE_TYPING,
            0,
        )
        assertTrue(view.hasLiveDictionarySuggestions(words))

        view.setSuggestions(words, false)
        assertEquals(View.VISIBLE, suggestionsStrip.visibility)
        assertEquals(View.VISIBLE, collapseBtn.visibility)
        assertEquals(View.GONE, toolbarContainer.visibility)

        collapseBtn.performClick()
        assertEquals(View.GONE, suggestionsStrip.visibility)
        assertEquals(View.GONE, collapseBtn.visibility)
        assertEquals(View.VISIBLE, toolbarContainer.visibility)
    }

    @Test
    fun `floating defaults, docked bottom offset clamping, resize overlay modes, and one-handed width match K2_4C`() {
        val dm = context.resources.displayMetrics
        val portraitWidth = minOf(dm.widthPixels, dm.heightPixels)
        assertEquals((portraitWidth * 0.73f).toInt(), readFloatingWidth(context))
        val showsNumberRow = DeviceProtectedUtils.getSharedPreferences(context)
            .getBoolean(Settings.PREF_SHOW_NUMBER_ROW, Defaults.PREF_SHOW_NUMBER_ROW)
        val expectedFloatHeight = (ResourceUtils.getDefaultKeyboardHeight(context.resources, showsNumberRow) * 0.84f).toInt()
        assertEquals(expectedFloatHeight, readFloatingHeight(context))

        assertEquals(75, context.resources.getFraction(R.fraction.config_one_handed_mode_width, 100, 100).toInt())
        assertEquals(3, context.resources.getInteger(R.integer.config_clipboard_keyboard_col_count))

        KeyboardSettingsController.setDockedBottomOffsetDp(context, -20)
        assertEquals(0, KeyboardSettingsController.getDockedBottomOffsetDp(context))
        KeyboardSettingsController.setDockedBottomOffsetDp(context, 150)
        assertEquals(KeyboardSettingsController.MAX_DOCKED_BOTTOM_OFFSET_DP, KeyboardSettingsController.getDockedBottomOffsetDp(context))
        KeyboardSettingsController.setDockedBottomOffsetDp(context, 36)
        assertEquals(36, KeyboardSettingsController.getDockedBottomOffsetDp(context))

        val resizeOverlay = KeyboardResizeOverlayView(themedContext)
        resizeOverlay.refreshVisualState()
        val resetBtn = resizeOverlay.findViewById<TextView>(R.id.kb_resize_reset_btn)
        val doneBtn = resizeOverlay.findViewById<TextView>(R.id.kb_resize_done_btn)
        val puck = resizeOverlay.findViewById<View>(R.id.kb_resize_move_puck)
        val floatingHeader = resizeOverlay.findViewById<LinearLayout>(R.id.kb_resize_floating_header)
        val transparencyCard = resizeOverlay.findViewById<LinearLayout>(R.id.kb_resize_transparency_card)
        val seekbar = resizeOverlay.findViewById<SeekBar>(R.id.kb_resize_transparency_seekbar)

        assertNotNull(resetBtn)
        assertNotNull(doneBtn)
        assertNotNull(puck)
        assertNotNull(floatingHeader)
        assertNotNull(transparencyCard)
        assertNotNull(seekbar)
        assertEquals(View.VISIBLE, puck.visibility)
        assertEquals(View.GONE, floatingHeader.visibility)
        // K2.4D: Unified inline frosted-glass Transparency card is visible in BOTH Docked and Floating modes.
        assertEquals(View.VISIBLE, transparencyCard.visibility)
        assertEquals(100, seekbar.max) // 0..100 glass opacity bounds

        val doneBgState = doneBtn.background as? StateListDrawable
        assertNotNull(doneBgState)
        val doneBg = doneBgState?.current as? GradientDrawable
        assertNotNull(doneBg)
        assertFalse(
            "Done pill must use matte charcoal fill rather than solid Cobalt blue",
            doneBg?.color?.defaultColor == 0xFF3E78FF.toInt(),
        )

        setFloatingKeyboardEnabled(context, true)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        resizeOverlay.refreshVisualState()
        assertEquals(View.GONE, puck.visibility)
        assertEquals(View.VISIBLE, floatingHeader.visibility)
        assertEquals(View.VISIBLE, transparencyCard.visibility)
    }

    @Test
    fun `main_keyboard_frame has rail cap, spacer, emoji search panel, and KeyboardOverflowPanelView uses 4x2 vs 3x3 paging`() {
        setFloatingKeyboardEnabled(context, false)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        val frame = LayoutInflater.from(themedContext).inflate(R.layout.main_keyboard_frame, null, false)
        assertNotNull(frame.findViewById<View>(R.id.kb_one_handed_rail_top_cap))
        assertNotNull(frame.findViewById<View>(R.id.kb_docked_bottom_spacer))
        assertNotNull(frame.findViewById<View>(R.id.kb_emoji_search_panel))
        assertNotNull(frame.findViewById<View>(R.id.kb_strip_row))

        val panel = KeyboardOverflowPanelView(themedContext)
        panel.refreshTools()
        val dotsStandard = panel.findViewById<LinearLayout>(R.id.kb_overflow_page_dots)
        assertNotNull(dotsStandard)
        assertEquals(4, panel.resolveColumnCount())
        assertEquals(2, panel.getPageCount()) // 10 tools -> 2 pages in 4x2
        assertEquals(2, dotsStandard.childCount)
        assertEquals(View.VISIBLE, dotsStandard.visibility)

        // K2.4D: Unified 4x2 paging persists in One-Handed mode with visible page dots.
        Settings.getInstance().writeOneHandedModeEnabled(true)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))
        panel.refreshTools()
        assertEquals(4, panel.resolveColumnCount())
        assertEquals(2, panel.getPageCount())
        assertEquals(View.VISIBLE, dotsStandard.visibility)
    }

    @Test
    fun `ToolbarDragSwapHelper maps tool ids, swaps slots, and removes items cleanly`() {
        assertEquals(ToolbarKey.CLIPBOARD, ToolbarDragSwapHelper.toolbarKeyForToolId("clipboard"))
        assertEquals(ToolbarKey.UNDO, ToolbarDragSwapHelper.toolbarKeyForToolId("undo"))
        assertEquals(ToolbarKey.RESIZE, ToolbarDragSwapHelper.toolbarKeyForToolId("keyboard_size"))
        assertNull(ToolbarDragSwapHelper.toolbarKeyForToolId("full_float"))

        val swapped = ToolbarDragSwapHelper.swapOrAppendToToolbar(
            currentKeys = listOf(ToolbarKey.EMOJI, ToolbarKey.CLIPBOARD, ToolbarKey.VOICE),
            draggedKey = ToolbarKey.UNDO,
            targetSlotIndex = 1,
        )
        assertEquals(listOf(ToolbarKey.EMOJI, ToolbarKey.UNDO, ToolbarKey.VOICE), swapped)

        val removed = ToolbarDragSwapHelper.removeFromToolbar(swapped, ToolbarKey.UNDO)
        assertEquals(listOf(ToolbarKey.EMOJI, ToolbarKey.VOICE), removed)
    }

    @Test
    fun `rounded icon set enforces 3-state Shift and Haptic manager is null-safe`() {
        DeviceProtectedUtils.getSharedPreferences(context).edit()
            .putString(Settings.PREF_ICON_STYLE, KeyboardTheme.STYLE_ROUNDED)
            .commit()
        KeyboardIconsSet.needsReload = true
        KeyboardIconsSet.instance.loadIcons(context)

        assertEquals(R.drawable.kb_ic_shift_outline, KeyboardIconsSet.instance.iconIds[KeyboardIconsSet.NAME_SHIFT_KEY])
        assertEquals(R.drawable.kb_ic_shift_outline, KeyboardIconsSet.instance.iconIds[KeyboardIconsSet.NAME_SHIFT_KEY_SHIFTED])
        assertEquals(R.drawable.kb_ic_shift_locked_filled, KeyboardIconsSet.instance.iconIds[KeyboardIconsSet.NAME_SHIFT_KEY_LOCKED])

        AudioAndHapticFeedbackManager.getInstance()
            .performHapticAndAudioFeedback(KeyCode.DELETE, null, HapticEvent.KEY_PRESS)
    }

    @Test
    fun `Emoji panel uses 8 Samsung categories, merges People and Objects, strips Regional Indicators, and supports offline search`() {
        val categories = EmojiCategory.Category.entries.map { it.name }
        assertEquals(
            listOf("RECENTS", "SMILEYS", "NATURE", "FOOD", "TRAVEL_PLACES", "ACTIVITIES", "SYMBOLS", "FLAGS"),
            categories,
        )

        val builder = KeyboardLayoutSet.Builder(themedContext, null, null)
        builder.setSubtype(RichInputMethodSubtype.emojiSubtype)
        builder.setKeyboardGeometry(1080, 600)
        val layoutSet = builder.build()

        val smileysKbd = layoutSet.getKeyboard(KeyboardElement.EMOJI_SMILEYS)
        val smileysLabels = smileysKbd.sortedKeys.mapNotNull { it.label }.toSet()
        // Includes both Smileys & People emojis, with skin-tone popup specs preserved
        assertTrue(smileysLabels.contains("😀"))
        assertTrue(smileysLabels.contains("👋") || smileysLabels.any { it.startsWith("👋") })
        assertTrue(smileysKbd.sortedKeys.any { (it.popupKeys?.isNotEmpty() == true) })

        val activitiesKbd = layoutSet.getKeyboard(KeyboardElement.EMOJI_ACTIVITIES)
        val activitiesLabels = activitiesKbd.sortedKeys.mapNotNull { it.label }.toSet()
        // Includes both Activities & Objects emojis
        assertTrue(activitiesLabels.contains("🎃"))
        assertTrue(activitiesLabels.contains("👓"))

        // Standalone Regional Indicators U+1F1E6..U+1F1FF are stripped everywhere, multi-codepoint flags stay
        val allLabels = (
            smileysKbd.sortedKeys +
                layoutSet.getKeyboard(KeyboardElement.EMOJI_SYMBOLS).sortedKeys +
                layoutSet.getKeyboard(KeyboardElement.EMOJI_FLAGS).sortedKeys
            ).mapNotNull { it.label }
        assertFalse(
            "Standalone Regional Indicator symbols must be stripped",
            allLabels.any { label ->
                label.codePointCount(0, label.length) == 1 && label.codePointAt(0) in 0x1F1E6..0x1F1FF
            },
        )
        assertTrue(allLabels.contains("🇺🇸"))

        // Offline search engine matches common queries without network or EditText
        val heartMatches = EmojiSearchEngine.search(context, "heart")
        assertTrue(heartMatches.isNotEmpty())
        val fireMatches = EmojiSearchEngine.search(context, "fire")
        assertTrue(fireMatches.contains("🔥"))
    }

    @Test
    fun `Clipboard cards stay opaque with key borders OFF and compat handles 0L OEM clip timestamps`() {
        val noBorderColors = OneUiKeyboardColors(
            context,
            OneUiKeyboardPalettes.oneUiSpec(OneUiThemeMode.DARK, isSystemNight = true),
            hasKeyBorders = false,
        )
        val bg = ClipboardAdapter.createCardBackground(context, noBorderColors, isPinned = true, pinEditMode = true)
        assertTrue("Clipboard card fill must remain opaque when key borders are OFF", Color.alpha(bg.color!!.defaultColor) == 255)

        val clip = ClipData.newPlainText("test", "hello")
        val rawTs = ClipboardManagerCompat.getClipTimestampOrZero(clip)
        assertTrue(rawTs >= 0L)
        assertTrue(ClipboardManagerCompat.getClipTimestamp(clip) > 0L)
    }

    @Test
    fun `KeyPreviewView guards maxWidth zero, applies HC exact text color, and OneUiKeyboardColors gives capsule elevation`() {
        val hcSpec = OneUiKeyboardPalettes.highContrastSpec(HighContrastPalette.BLACK_ON_YELLOW)
        val hcColors = OneUiKeyboardColors(context, hcSpec, hasKeyBorders = true)

        val preview = KeyPreviewView(themedContext, null)
        hcColors.setBackground(preview, ColorType.KEY_PREVIEW_BACKGROUND)
        assertTrue(preview.background is GradientDrawable)
        assertTrue(preview.elevation > 0f)
        assertTrue(preview.paddingLeft > 0)

        // Setting text scale with GradientDrawable (intrinsicWidth == -1) must safely keep textScaleX = 1.0f (no division by negative width)
        KeyboardSettingsController.setHighContrastPalette(context, HighContrastPalette.BLACK_ON_YELLOW)
        KeyboardSettingsController.setHighContrastEnabled(context, true)
        Settings.getInstance().loadSettings(context, Locale.US, InputAttributes(null, false, context.packageName))

        val key = Key(
            "A",
            null,
            'A'.code,
            null,
            null,
            0,
            Key.BACKGROUND_TYPE_NORMAL,
            0,
            0,
            100,
            100,
            0,
            0,
        )
        val iconsSet = KeyboardIconsSet.instance.apply { loadIcons(themedContext) }
        val drawParams = KeyDrawParams().apply {
            mPreviewTextSize = 36
            mLetterSize = 36
            mPreviewTextColor = Color.GRAY
        }
        preview.setPreviewVisual(key, iconsSet, drawParams)
        assertEquals(1.0f, preview.textScaleX, 0.001f)
        assertEquals(hcSpec.keyPreviewText, preview.currentTextColor)
    }
}
