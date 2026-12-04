// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import helium314.keyboard.accessibility.AccessibilityUtils
import helium314.keyboard.event.Event
import helium314.keyboard.keyboard.Key
import helium314.keyboard.keyboard.KeyboardActionListener
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.PopupKeysKeyboard
import helium314.keyboard.keyboard.emoji.DynamicGridKeyboard
import helium314.keyboard.keyboard.emoji.EmojiCategory
import helium314.keyboard.keyboard.emoji.EmojiPageKeyboardView
import helium314.keyboard.keyboard.emoji.EmojiPalettesView
import helium314.keyboard.keyboard.emoji.EmojiVariantPreferences
import helium314.keyboard.keyboard.emoji.KaomojiGridAdapter
import helium314.keyboard.keyboard.emoji.KaomojiRepository
import helium314.keyboard.keyboard.emoji.RecentEmojis
import helium314.keyboard.keyboard.emoji.SupportedEmojis
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.EmojiParser
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.keyboard.internal.keyboard_parser.getEmojiPopupSpec
import helium314.keyboard.keyboard.internal.keyboard_parser.hasEmojiVariants
import helium314.keyboard.keyboard.internal.keyboard_parser.loadEmojiDefaultVersionsAndPopupSpecs
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodManager
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.setFloatingKeyboardEnabled
import helium314.keyboard.latin.utils.DeviceProtectedUtils
import helium314.keyboard.latin.utils.SubtypeLocaleUtils
import helium314.keyboard.latin.utils.SubtypeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V72CEmojiAndKaomojiTest {

    private lateinit var context: Context
    private lateinit var themedContext: Context

    private class InMemoryInputConnection : BaseInputConnection(View(RuntimeEnvironment.getApplication()), true) {
        private val buffer = SpannableStringBuilder()
        override fun getEditable(): Editable = buffer
        val text: String get() = buffer.toString()
    }

    private class TestEmojiLatinIME : LatinIME() {
        val ic = InMemoryInputConnection()
        var editorInfo: EditorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

        override fun getCurrentInputConnection(): InputConnection = ic
        override fun getCurrentInputEditorInfo(): EditorInfo = editorInfo
    }

    private class RecordingActionListener : KeyboardActionListener.Adapter() {
        val codes = mutableListOf<Int>()
        val texts = mutableListOf<String>()
        override fun onCodeInput(primaryCode: Int, x: Int, y: Int, isKeyRepeat: Boolean) {
            codes.add(primaryCode)
        }
        override fun onTextInput(text: String?) {
            if (text != null) texts.add(text)
        }
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        AndroidSettings.Global.putFloat(
            context.contentResolver,
            AndroidSettings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
        EmojiVariantPreferences.clear(context)
        KeyboardRuntimeInit.ensureInitialized(context)
        KeyboardPrefsMigration.migrateIfNeeded(context)
        Settings.init(context)
        AccessibilityUtils.init(context)
        AudioAndHapticFeedbackManager.init(context)
        SubtypeLocaleUtils.init(context)
        SubtypeSettings.init(context)
        RichInputMethodManager.init(context)
        SupportedEmojis.load(context)
        reloadSettings(incognito = false)
        themedContext = ContextThemeWrapper(context, KeyboardTheme.getKeyboardTheme(context).mStyleId)
        KeyboardIconsSet.instance.loadIcons(themedContext)
        RecentEmojis.clear()
    }

    @After
    fun tearDown() {
        EmojiVariantPreferences.clear(context)
        RecentEmojis.clear()
        DeviceProtectedUtils.getSharedPreferences(context).edit().clear().commit()
    }

    private fun reloadSettings(incognito: Boolean = false) {
        val editor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            if (incognito) {
                imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
        }
        DeviceProtectedUtils.getSharedPreferences(context).edit()
            .putBoolean(Settings.PREF_ALWAYS_INCOGNITO_MODE, incognito)
            .commit()
        Settings.getInstance().loadSettings(
            context,
            Locale.US,
            InputAttributes(editor, false, context.packageName),
        )
    }

    private fun inflateStandaloneEmojiDrawer(listener: KeyboardActionListener): EmojiPalettesView {
        val emojiView = LayoutInflater.from(themedContext)
            .inflate(R.layout.emoji_palettes_view, null, false) as EmojiPalettesView
        emojiView.setKeyboardActionListener(listener)
        emojiView.initialize()
        return emojiView
    }

    @Test
    fun `shaded top header back button, white-outlined Emoji Kaomoji mode pill, and offline search bar work end-to-end`() {
        val ime = Robolectric.buildService(TestEmojiLatinIME::class.java).create().get()
        val switcher = KeyboardSwitcher.getInstance()
        val inputView = switcher.onCreateInputView(themedContext, false)
        val emojiView = inputView.findViewById<EmojiPalettesView>(R.id.emoji_palettes_view)
        val recorder = RecordingActionListener()

        emojiView.startEmojiPalettes(null, ime.editorInfo, recorder)

        // Back button `<` fires KeyCode.ALPHA
        val backBtn = inputView.findViewById<View>(R.id.kb_emoji_back_to_alpha_btn)
        assertNotNull(backBtn)
        backBtn.performClick()
        assertTrue(recorder.codes.contains(KeyCode.ALPHA))

        // Mode switcher toggles isSelected and white-outlined pill strictly on active mode
        val emojiModeBtn = inputView.findViewById<ImageButton>(R.id.kb_emoji_mode_emoji_btn)
        val kaomojiModeBtn = inputView.findViewById<TextView>(R.id.kb_emoji_mode_kaomoji_btn)
        assertNotNull(emojiModeBtn)
        assertNotNull(kaomojiModeBtn)
        assertEquals(EmojiPalettesView.DrawerMode.EMOJI, emojiView.drawerMode)
        assertTrue(emojiModeBtn.isSelected)
        assertFalse(kaomojiModeBtn.isSelected)
        assertTrue(emojiModeBtn.background is GradientDrawable)
        assertTrue(kaomojiModeBtn.background is ColorDrawable)

        kaomojiModeBtn.performClick()
        assertEquals(EmojiPalettesView.DrawerMode.KAOMOJI, emojiView.drawerMode)
        assertFalse(emojiModeBtn.isSelected)
        assertTrue(kaomojiModeBtn.isSelected)
        assertTrue(kaomojiModeBtn.background is GradientDrawable)
        assertTrue(emojiModeBtn.background is ColorDrawable)

        emojiModeBtn.performClick()
        assertEquals(EmojiPalettesView.DrawerMode.EMOJI, emojiView.drawerMode)
        assertTrue(emojiModeBtn.isSelected)
        assertFalse(kaomojiModeBtn.isSelected)

        // Rounded "Search emojis" pill enters search mode
        val searchPill = inputView.findViewById<View>(R.id.kb_emoji_search_btn)
        assertNotNull(searchPill)
        searchPill.performClick()
        assertTrue(switcher.isInEmojiSearchMode())

        val searchPanel = inputView.findViewById<LinearLayout>(R.id.kb_emoji_search_panel)
        val queryView = searchPanel.findViewById<TextView>(R.id.kb_emoji_search_query_view)
        val clearBtn = searchPanel.findViewById<ImageButton>(R.id.kb_emoji_search_clear_btn)
        val resultsRow = searchPanel.findViewById<LinearLayout>(R.id.kb_emoji_search_results_row)
        val emptyView = searchPanel.findViewById<TextView>(R.id.kb_emoji_search_empty_view)

        assertEquals(View.VISIBLE, searchPanel.visibility)
        assertEquals(View.GONE, clearBtn.visibility)
        assertEquals(View.GONE, emptyView.visibility)

        // Live typing "fire" filters to 🔥, shows clear X, never mutates InputConnection
        for (ch in "fire") {
            val consumed = switcher.handleEmojiSearchEvent(
                Event.createSoftwareKeypressEvent(ch.code, ch.code, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false),
            )
            assertTrue(consumed)
        }
        assertEquals("fire", queryView.text.toString())
        assertEquals(View.VISIBLE, clearBtn.visibility)
        assertEquals(View.GONE, emptyView.visibility)
        val renderedEmojis = (0 until resultsRow.childCount).map { (resultsRow.getChildAt(it) as TextView).text.toString() }
        assertTrue("Expected 🔥 in search results for 'fire', got $renderedEmojis", renderedEmojis.contains("🔥"))
        assertEquals("Search typing must NEVER mutate host InputConnection", "", ime.ic.text)

        // Clear X empties query and hides clear button
        clearBtn.performClick()
        assertEquals("", queryView.text.toString())
        assertEquals(View.GONE, clearBtn.visibility)

        // Zero hits query shows "No matching emojis"
        for (ch in "zzzzqqq") {
            switcher.handleEmojiSearchEvent(
                Event.createSoftwareKeypressEvent(ch.code, ch.code, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false),
            )
        }
        assertEquals(0, resultsRow.childCount)
        assertEquals(View.VISIBLE, emptyView.visibility)
        assertEquals(context.getString(R.string.kb_emoji_search_empty), emptyView.text.toString())
        assertEquals("", ime.ic.text)
    }

    @Test
    fun `Kaomoji repository has clean complete emoticons, grid commits on tap, and returning to Emoji restores prior category`() {
        val items = KaomojiRepository.loadAll(context)
        assertTrue("Expected curated set of complete kaomoji, got ${items.size}", items.size >= 40)
        assertTrue(items.contains("¯\\_(ツ)_/¯"))
        assertTrue(items.contains("(╯°□°)╯︵ ┻━┻"))
        assertTrue(items.contains(":-)"))

        val forbiddenFragments = listOf("□°）", "¯\\\\_", ".□.\\", ":\\'(", ":-\\\\")
        for (item in items) {
            assertFalse("Unexpected comma in kaomoji: $item", item.contains(','))
            assertFalse("Unexpected pipe in kaomoji: $item", item.contains('|'))
            for (frag in forbiddenFragments) {
                assertFalse("Found broken fragment $frag in $item", item.contains(frag))
            }
        }

        val recorder = RecordingActionListener()
        val emojiView = inflateStandaloneEmojiDrawer(recorder)
        val pager = emojiView.findViewById<ViewPager2>(R.id.emoji_pager)
        val kaomojiGrid = emojiView.findViewById<RecyclerView>(R.id.kb_kaomoji_grid)
        val categoryBar = emojiView.findViewById<LinearLayout>(R.id.kb_emoji_category_bar)

        // Select FOOD category first
        val foodTab = categoryBar.findViewWithTag<View>(EmojiCategory.Category.FOOD)
        assertNotNull(foodTab)
        foodTab.performClick()
        assertTrue(foodTab.isSelected)

        // Switch to Kaomoji mode -> grid visible, pager hidden, emoji tabs unhighlighted
        emojiView.setDrawerMode(EmojiPalettesView.DrawerMode.KAOMOJI, false)
        assertEquals(View.VISIBLE, kaomojiGrid.visibility)
        assertEquals(View.GONE, pager.visibility)
        assertFalse(foodTab.isSelected)

        // Bind & tap a kaomoji item -> calls onTextInput(kaomoji)
        val adapter = kaomojiGrid.adapter as KaomojiGridAdapter
        assertTrue(adapter.itemCount >= 40)
        val holder = adapter.onCreateViewHolder(kaomojiGrid, 0)
        val shrugIndex = items.indexOf("¯\\_(ツ)_/¯")
        assertTrue(shrugIndex >= 0)
        adapter.onBindViewHolder(holder, shrugIndex)
        holder.textView.performClick()
        assertEquals(listOf("¯\\_(ツ)_/¯"), recorder.texts)

        // Switch back to Emoji mode -> restores exact FOOD category seamlessly
        emojiView.setDrawerMode(EmojiPalettesView.DrawerMode.EMOJI, false)
        assertEquals(View.VISIBLE, pager.visibility)
        assertEquals(View.GONE, kaomojiGrid.visibility)
        assertTrue("Returning to Emoji must restore prior FOOD category highlight", foodTab.isSelected)
    }

    @Test
    fun `shaded bottom category rail has abc, 8 categories with active highlight pill, backspace, and pager sync`() {
        val recorder = RecordingActionListener()
        val emojiView = inflateStandaloneEmojiDrawer(recorder)
        val categoryBar = emojiView.findViewById<LinearLayout>(R.id.kb_emoji_category_bar)
        val pager = emojiView.findViewById<ViewPager2>(R.id.emoji_pager)

        // abc button fires KeyCode.ALPHA
        val abcBtn = emojiView.findViewById<TextView>(R.id.kb_emoji_abc_btn)
        assertNotNull(abcBtn)
        assertEquals("abc", abcBtn.text.toString())
        abcBtn.performClick()
        assertTrue(recorder.codes.contains(KeyCode.ALPHA))

        // All 8 category tabs present
        val categoryTabs = (0 until categoryBar.childCount)
            .map { categoryBar.getChildAt(it) }
            .filter { it.tag is EmojiCategory.Category }
        assertEquals(8, categoryTabs.size)

        // Backspace button lives in bottom rail and fires KeyCode.DELETE on touch down
        val deleteBtn = categoryBar.findViewById<ImageButton>(R.id.kb_emoji_delete_btn)
        assertNotNull(deleteBtn)
        val now = SystemClock.uptimeMillis()
        deleteBtn.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 5f, 5f, 0))
        deleteBtn.dispatchTouchEvent(MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, 5f, 5f, 0))
        assertTrue(recorder.codes.contains(KeyCode.DELETE))

        // Tap category tab -> active has isSelected=true & GradientDrawable pill; others false & transparent
        val natureTab = categoryBar.findViewWithTag<ImageView>(EmojiCategory.Category.NATURE)
        val flagsTab = categoryBar.findViewWithTag<ImageView>(EmojiCategory.Category.FLAGS)
        natureTab.performClick()
        assertTrue(natureTab.isSelected)
        assertTrue(natureTab.background is GradientDrawable)
        for (tab in categoryTabs) {
            if (tab !== natureTab) {
                assertFalse(tab.isSelected)
                assertTrue(tab.background is ColorDrawable)
                assertEquals(Color.TRANSPARENT, (tab.background as ColorDrawable).color)
            }
        }

        // Horizontal page change callback immediately syncs active highlight pill
        val flagsTabIndex = EmojiCategory.Category.entries.indexOf(EmojiCategory.Category.FLAGS)
        val pagerAdapter = pager.adapter!!
        val flagsPos = (0 until pagerAdapter.itemCount).first { pagerAdapter.getItemId(it).toInt() == flagsTabIndex }
        pager.setCurrentItem(flagsPos, false)
        assertTrue("Expected FLAGS tab selected after ViewPager2 page change", flagsTab.isSelected)
        assertTrue(flagsTab.background is GradientDrawable)
        assertFalse(natureTab.isSelected)
        assertTrue(natureTab.background is ColorDrawable)
    }

    @Test
    fun `corner indicator, 6-variant left-to-right popup, sticky persistence across reload, and Incognito S1 guard`() {
        loadEmojiDefaultVersionsAndPopupSpecs(context)

        // 1. Complete 6 Fitzpatrick variants in natural left-to-right order
        assertEquals("👍,👍🏻,👍🏼,👍🏽,👍🏾,👍🏿", getEmojiPopupSpec("👍"))
        assertEquals("👍,👍🏻,👍🏼,👍🏽,👍🏾,👍🏿", getEmojiPopupSpec("👍🏽"))
        assertEquals("👌,👌🏻,👌🏼,👌🏽,👌🏾,👌🏿", getEmojiPopupSpec("👌"))
        assertNull(getEmojiPopupSpec("❤️"))
        assertNull(getEmojiPopupSpec("😂"))
        assertTrue(EmojiParser.hasEmojiVariants("👍"))
        assertTrue(hasEmojiVariants("👌"))
        assertFalse(hasEmojiVariants("❤️"))
        assertFalse(hasEmojiVariants("😂"))

        // 2. Build smileys/people emoji keyboard and check EmojiPageKeyboardView.hasEmojiVariants
        val builder = KeyboardLayoutSet.Builder(themedContext, EditorInfo(), Settings.getValues())
        builder.setSubtype(RichInputMethodSubtype.emojiSubtype)
        builder.setKeyboardGeometry(1080, 600)
        val layoutSet = builder.build()
        val smileysKbd = layoutSet.getKeyboard(KeyboardElement.EMOJI_SMILEYS)
        val thumbsUpKey = smileysKbd.sortedKeys.first { it.label == "👍" }
        val okHandKey = smileysKbd.sortedKeys.first { it.label == "👌" }
        val heartKey = smileysKbd.sortedKeys.first { it.label == "❤️" }
        val joyKey = smileysKbd.sortedKeys.first { it.label == "😂" }

        val pageView = EmojiPageKeyboardView(themedContext, null)
        pageView.setKeyboard(smileysKbd)
        assertTrue(pageView.hasEmojiVariants(thumbsUpKey))
        assertTrue(pageView.hasEmojiVariants(okHandKey))
        assertFalse(pageView.hasEmojiVariants(heartKey))
        assertFalse(pageView.hasEmojiVariants(joyKey))

        // Recents grid NEVER shows variant corner indicator (even with delete-bin popup)
        val recentsGrid = DynamicGridKeyboard.ofKeyCount(
            DeviceProtectedUtils.getSharedPreferences(context),
            layoutSet.getKeyboard(KeyboardElement.EMOJI_RECENTS),
            39,
            true,
            1080,
        )
        recentsGrid.addKeyFirst(thumbsUpKey)
        pageView.setKeyboard(recentsGrid)
        for (recentKey in recentsGrid.sortedKeys) {
            assertFalse("Recents keys must never show variant indicator", pageView.hasEmojiVariants(recentKey))
        }

        // 3. PopupKeysKeyboard.Builder builds single-row left-to-right 6-key popup in standard & compact widths
        val paint = Paint().apply { textSize = 48f }
        val standardPopup = PopupKeysKeyboard.Builder(themedContext, thumbsUpKey, smileysKbd, false, 0, 0, paint).build()
        val standardOrdered = standardPopup.sortedKeys.sortedWith(compareBy({ it.y }, { it.x }))
        assertEquals(listOf("👍", "👍🏻", "👍🏼", "👍🏽", "👍🏾", "👍🏿"), standardOrdered.map { it.label })
        assertEquals("All 6 skin tones must fit on 1 horizontal row", 1, standardOrdered.map { it.y }.distinct().size)

        // Compact width mode popup builds with zero IllegalArgumentException
        setFloatingKeyboardEnabled(context, true)
        reloadSettings(incognito = false)
        val compactBuilder = KeyboardLayoutSet.Builder(themedContext, EditorInfo(), Settings.getValues())
        compactBuilder.setSubtype(RichInputMethodSubtype.emojiSubtype)
        compactBuilder.setKeyboardGeometry(540, 420)
        val compactSmileys = compactBuilder.build().getKeyboard(KeyboardElement.EMOJI_SMILEYS)
        val compactThumbs = compactSmileys.sortedKeys.first { it.label == "👍" }
        val compactPopup = PopupKeysKeyboard.Builder(themedContext, compactThumbs, compactSmileys, false, 0, 0, paint).build()
        assertEquals(6, compactPopup.sortedKeys.size)
        setFloatingKeyboardEnabled(context, false)
        reloadSettings(incognito = false)

        // 4. Selecting 👍🏽 via onSelectEmojiVariant inserts, persists, updates cached grid cell (keeping 6 variants), survives reload, records recents
        RecentEmojis.clear()
        EmojiVariantPreferences.clear(context)
        val recorder = RecordingActionListener()
        val emojiView = inflateStandaloneEmojiDrawer(recorder)
        val categoryField = EmojiPalettesView::class.java.getDeclaredField("mEmojiCategory").apply { isAccessible = true }
        val emojiCategory = categoryField.get(emojiView) as EmojiCategory
        val pageCount = emojiCategory.getCategoryPageCount(EmojiCategory.Category.SMILEYS)
        var foundBaseKey: Key? = null
        var foundPageIndex = -1
        for (p in 0 until pageCount) {
            val kbd = emojiCategory.getKeyboard(EmojiCategory.Category.SMILEYS, p)
            val match = kbd.sortedKeys.firstOrNull { it.label == "👍" }
            if (match != null) {
                foundBaseKey = match
                foundPageIndex = p
                break
            }
        }
        assertNotNull("Expected 👍 in SMILEYS pages", foundBaseKey)
        val mediumToneKey = standardOrdered.first { it.label == "👍🏽" }

        emojiView.onSelectEmojiVariant(foundBaseKey!!, mediumToneKey)

        assertTrue(recorder.texts.contains("👍🏽"))
        assertEquals("👍🏽", EmojiVariantPreferences.getPreferredVariant(context, "👍"))
        assertTrue(RecentEmojis.get().contains("👍🏽"))

        val updatedPage = emojiCategory.getKeyboard(EmojiCategory.Category.SMILEYS, foundPageIndex)
        val swappedKey = updatedPage.sortedKeys.firstOrNull { it.label == "👍🏽" }
        assertNotNull("Cached grid cell must update live to 👍🏽", swappedKey)
        assertEquals(6, swappedKey!!.popupKeys?.size)

        // Survives full EmojiParser reload
        val reloadedSet = KeyboardLayoutSet.Builder(themedContext, EditorInfo(), Settings.getValues())
            .apply {
                setSubtype(RichInputMethodSubtype.emojiSubtype)
                setKeyboardGeometry(1080, 600)
            }.build()
        val reloadedKey = reloadedSet.getKeyboard(KeyboardElement.EMOJI_SMILEYS).sortedKeys.firstOrNull { it.label == "👍🏽" }
        assertNotNull("Sticky variant 👍🏽 must survive full EmojiParser reload", reloadedKey)
        assertEquals(6, reloadedKey!!.popupKeys?.size)

        // 5. Incognito S1 Guard: still inserts variant, writes NOTHING to EmojiVariantPreferences or RecentEmojis
        EmojiVariantPreferences.clear(context)
        RecentEmojis.clear()
        reloadSettings(incognito = true)
        assertTrue(Settings.getValues().mIncognitoModeEnabled)
        val incognitoRecorder = RecordingActionListener()
        val incognitoView = inflateStandaloneEmojiDrawer(incognitoRecorder)
        val darkToneKey = standardOrdered.first { it.label == "👍🏿" }

        incognitoView.onSelectEmojiVariant(thumbsUpKey, darkToneKey)
        assertTrue("Incognito must still insert chosen variant into editor", incognitoRecorder.texts.contains("👍🏿"))
        assertNull("Incognito must NEVER persist preferred variant", EmojiVariantPreferences.getPreferredVariant(context, "👍"))
        assertTrue("Incognito must NEVER write RecentEmojis", RecentEmojis.get().isEmpty())
    }

    @Test
    fun `zero-scale motion and theme refresh work cleanly across Dark, Light, High-Contrast, Outlined, Minimal, and Compact modes`() {
        AndroidSettings.Global.putFloat(
            context.contentResolver,
            AndroidSettings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        val recorder = RecordingActionListener()
        val emojiView = inflateStandaloneEmojiDrawer(recorder)

        // Dark mode (default)
        emojiView.refreshThemeColors()
        emojiView.setDrawerMode(EmojiPalettesView.DrawerMode.KAOMOJI, true)
        assertEquals(1f, emojiView.findViewById<View>(R.id.kb_kaomoji_grid).alpha, 0.001f)

        // Light mode
        KeyboardSettingsController.setThemeMode(context, OneUiThemeMode.LIGHT)
        reloadSettings()
        emojiView.refreshThemeColors()
        emojiView.setDrawerMode(EmojiPalettesView.DrawerMode.EMOJI, true)
        assertEquals(1f, emojiView.findViewById<View>(R.id.emoji_pager).alpha, 0.001f)

        // High-Contrast mode
        KeyboardSettingsController.setHighContrastEnabled(context, true)
        reloadSettings()
        emojiView.refreshThemeColors()
        val hcModeBtn = emojiView.findViewById<View>(R.id.kb_emoji_mode_emoji_btn)
        assertTrue(hcModeBtn.background is GradientDrawable)

        // Outlined glass mode -> shaded rails fall back cleanly to transparent
        KeyboardSettingsController.setHighContrastEnabled(context, false)
        KeyboardSettingsController.setThemeMode(context, OneUiThemeMode.DARK)
        KeyboardSettingsController.setTransparencyStyle(context, KeyboardTransparencyStyle.OUTLINED)
        reloadSettings()
        emojiView.refreshThemeColors()
        val outlinedBar = emojiView.findViewById<LinearLayout>(R.id.kb_emoji_category_bar)
        assertEquals(Color.TRANSPARENT, (outlinedBar.background as ColorDrawable).color)

        // Minimal glass mode -> shaded rails transparent
        KeyboardSettingsController.setTransparencyStyle(context, KeyboardTransparencyStyle.MINIMAL)
        reloadSettings()
        emojiView.refreshThemeColors()
        assertEquals(Color.TRANSPARENT, (outlinedBar.background as ColorDrawable).color)

        // Compact floating mode -> snaps cleanly with zero hanging animators
        KeyboardSettingsController.setTransparencyStyle(context, KeyboardTransparencyStyle.FROSTED)
        setFloatingKeyboardEnabled(context, true)
        reloadSettings()
        emojiView.startEmojiPalettes(null, EditorInfo(), recorder)
        emojiView.setDrawerMode(EmojiPalettesView.DrawerMode.KAOMOJI, true)
        emojiView.setDrawerMode(EmojiPalettesView.DrawerMode.EMOJI, true)
        emojiView.stopEmojiPalettes()
        assertEquals(1f, emojiView.findViewById<View>(R.id.kb_emoji_mode_emoji_btn).scaleX, 0.001f)
        assertEquals(1f, emojiView.findViewById<View>(R.id.kb_emoji_mode_emoji_btn).alpha, 0.001f)
    }
}
