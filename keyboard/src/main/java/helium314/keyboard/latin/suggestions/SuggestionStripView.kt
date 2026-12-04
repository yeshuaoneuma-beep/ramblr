/*
 * Copyright (C) 2011 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.latin.suggestions

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.GestureDetector.SimpleOnGestureListener
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.View.OnLongClickListener
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isGone
import androidx.core.view.isVisible
import com.yeshua.rhemacadence.keyboard.KeyboardMotionUtil
import com.yeshua.rhemacadence.keyboard.KeyboardOverflowPanelView
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import helium314.keyboard.latin.utils.MAX_MINIMAL_TOOLBAR_ICONS
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.SuggestedWords
import helium314.keyboard.latin.SuggestedWords.SuggestedWordInfo
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.define.DebugFlags
import helium314.keyboard.latin.dictionary.Dictionary
import helium314.keyboard.latin.settings.DebugSettings
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.ToolbarMode
import helium314.keyboard.latin.utils.addPinnedKey
import helium314.keyboard.latin.utils.createToolbarKey
import helium314.keyboard.latin.utils.dpToPx
import helium314.keyboard.latin.utils.getEnabledToolbarKeys
import helium314.keyboard.latin.utils.getPinnedToolbarKeys
import helium314.keyboard.latin.utils.onClickToolbarKey
import helium314.keyboard.latin.utils.onLongClickToolbarKey
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.removeFirst
import helium314.keyboard.latin.utils.removePinnedKey
import helium314.keyboard.latin.utils.setToolbarButtonsActivatedStateOnPrefChange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot

@SuppressLint("InflateParams")
class SuggestionStripView(context: Context, attrs: AttributeSet?, defStyle: Int) :
    RelativeLayout(context, attrs, defStyle), View.OnClickListener, OnLongClickListener, OnSharedPreferenceChangeListener {

    /** Construct a [SuggestionStripView] for showing suggestions to be picked by the user. */
    constructor(context: Context, attrs: AttributeSet?) : this(context, attrs, R.attr.suggestionStripViewStyle)

    interface Listener {
        fun pickSuggestionManually(word: SuggestedWordInfo?)
        fun onCodeInput(primaryCode: Int, x: Int, y: Int, isKeyRepeat: Boolean)
        fun removeSuggestion(word: String?)
        fun removeExternalSuggestions()
        fun onSwipeDownOnToolbar()
    }

    fun interface ToolbarDragHandler {
        fun onToolbarKeyDragStart(key: ToolbarKey, sourceView: View, rawX: Float, rawY: Float)
    }

    private val moreSuggestionsContainer: View
    private val wordViews = ArrayList<TextView>()
    private val debugInfoViews = ArrayList<TextView>()
    private val dividerViews = ArrayList<View>()

    init {
        val inflater = LayoutInflater.from(context)
        inflater.inflate(R.layout.suggestions_strip, this)
        moreSuggestionsContainer = inflater.inflate(R.layout.more_suggestions, null)

        val colors = Settings.getValues().mColors
        repeat(SuggestedWords.MAX_SUGGESTIONS) {
            val word = TextView(context, null, R.attr.suggestionWordStyle)
            word.contentDescription = resources.getString(R.string.spoken_empty_suggestion)
            word.setOnClickListener(this)
            word.setOnLongClickListener(this)
            colors.setBackground(word, ColorType.STRIP_BACKGROUND)
            wordViews.add(word)
            val divider = inflater.inflate(R.layout.suggestion_divider, null)
            dividerViews.add(divider)
            val info = TextView(context, null, R.attr.suggestionWordStyle)
            info.setTextColor(colors.get(ColorType.KEY_TEXT))
            info.setTextSize(TypedValue.COMPLEX_UNIT_DIP, DEBUG_INFO_TEXT_SIZE_IN_DIP)
            debugInfoViews.add(info)
        }

        DEBUG_SUGGESTIONS = context.prefs().getBoolean(DebugSettings.PREF_SHOW_SUGGESTION_INFOS, Defaults.PREF_SHOW_SUGGESTION_INFOS)
    }

    // 3-zone Signature Rhema Command Pill Bar & Dual-Row Top Bar views
    private val stripVerticalHost: LinearLayout = findViewById(R.id.kb_strip_vertical_host)
    private val dualRow1Container: FrameLayout = findViewById(R.id.kb_dual_row1_container)
    private val dualRow1ToolbarRow: LinearLayout = findViewById(R.id.kb_dual_row1_toolbar_row)
    private val dualRow1VoiceSlot: FrameLayout = findViewById(R.id.kb_dual_row1_voice_slot)
    private val dualRow1InlineBarSlot: FrameLayout = findViewById(R.id.kb_dual_row1_inline_bar_slot)
    private val dualRowDivider: View = findViewById(R.id.kb_dual_row_divider)
    private val suggestionsStripWrapper: LinearLayout = findViewById(R.id.suggestions_strip_wrapper)
    private val toolbarCollapseBtn: ImageButton = findViewById(R.id.kb_toolbar_collapse_btn)
    private val toolsPillButton: ImageButton = findViewById(R.id.kb_tools_pill_btn)
    private val commandCenterSlot: FrameLayout = findViewById(R.id.kb_command_center_slot)
    private val toolbar: LinearLayout = findViewById(R.id.toolbar)
    private val toolbarContainer: HorizontalScrollView = findViewById(R.id.toolbar_container)
    private val collapseSuggestionsButton: ImageButton = findViewById(R.id.kb_collapse_suggestions_btn)
    private val pinnedKeys: ViewGroup = findViewById(R.id.pinned_keys)
    private val suggestionsStrip: ViewGroup = findViewById(R.id.suggestions_strip)
    private val toolbarExpandKey: ImageButton = findViewById(R.id.suggestions_strip_toolbar_key)
    private val enabledToolKeyBackground = GradientDrawable()
    private val dragHandler = Handler(Looper.getMainLooper())
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    var onStripHeightChanged: (() -> Unit)? = null

    private var isDualRowMode = false
    private var isRow1Collapsed = false
    private var voiceRow1OverlayView: View? = null
    private var inlineRow1BarView: View? = null
    private var inlineRow1TwoRowHeight = false

    private var direction = 1 // 1 if LTR, -1 if RTL
    private var isToolsPanelOpen = false
    private var isAiPanelOpen = false
    private var predictionsCollapsedByUser = false
    private var pendingRelayoutForWidth = false
    private var lastLaidOutStripWidth = -1
    private var highlightedSlotKey: ToolbarKey? = null
    private var cachedToolbarVoiceView: View? = null
    private var cachedPinnedVoiceView: View? = null
    private lateinit var listener: Listener
    var toolbarDragHandler: ToolbarDragHandler? = null
    private var suggestedWords: SuggestedWords = SuggestedWords.getEmptyInstance()
    private var startIndexOfMoreSuggestions = 0
    private var isExternalSuggestionVisible = false
    private var inlineRemovalBar: LinearLayout? = null
    private var pendingRemovalWord: String? = null
    private var clipboardShortcutView: View? = null
    private var pendingClipboardShortcut: String? = null
    private var pendingClipboardShortcutText: String? = null
    private var pendingClipboardShortcutAccept: (() -> Unit)? = null
    private var aiPolishOverlayView: View? = null
    private var voiceOverlayView: View? = null
    private var writingReviewCount: Int = 0
    private var onWritingReviewBadgeClick: (() -> Unit)? = null
    private var writingReviewBadgeView: LinearLayout? = null
    private var writingReviewBadgeIcon: ImageView? = null
    private var writingReviewBadgeCountView: TextView? = null

    private fun isCompactWidthMode(): Boolean =
        Settings.getValues()?.isCompactWidthMode() == true

    private fun newRightToolbarKeyLayoutParams(compact: Boolean = isCompactWidthMode()): LinearLayout.LayoutParams {
        if (isDualRowMode) {
            return LinearLayout.LayoutParams(
                0,
                (if (compact) 30 else 34).dpToPx(resources),
                1f,
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
        }
        return LinearLayout.LayoutParams(
            (if (compact) 32 else 38).dpToPx(resources),
            (if (compact) 30 else 34).dpToPx(resources),
        ).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginStart = (if (compact) 1 else 2).dpToPx(resources)
        }
    }

    private fun baseStripRowHeightPx(): Int =
        if (isCompactWidthMode()) 36.dpToPx(resources)
        else resources.getDimensionPixelSize(R.dimen.config_suggestions_strip_height)

    fun isDualRowModeActive(): Boolean = isDualRowMode

    fun isDualRowCollapsed(): Boolean = isDualRowMode && isRow1Collapsed

    fun isVoiceRow1OverlayActive(): Boolean = voiceRow1OverlayView != null

    fun isInlineRow1BarActive(): Boolean = inlineRow1BarView != null

    fun isVoiceOccupyingPredictionSlot(): Boolean = voiceOverlayView != null

    fun getDesiredStripHeightPx(): Int {
        val rowHeight = baseStripRowHeightPx()
        if (!isDualRowMode) {
            if (inlineRow1BarView != null && inlineRow1TwoRowHeight) {
                return rowHeight * 2
            }
            return rowHeight
        }
        if (inlineRow1BarView != null) {
            val row1H = if (inlineRow1TwoRowHeight) rowHeight * 2 else rowHeight
            return row1H + 1 + rowHeight
        }
        if (voiceRow1OverlayView != null) {
            return rowHeight * 2 + 1
        }
        return if (isRow1Collapsed) rowHeight else (rowHeight * 2 + 1)
    }

    fun applyProportionalSizing() {
        val compact = isCompactWidthMode()
        val rowHeight = baseStripRowHeightPx()
        suggestionsStripWrapper.layoutParams?.let { lp ->
            if (lp.height != rowHeight) {
                lp.height = rowHeight
                suggestionsStripWrapper.layoutParams = lp
            }
        }
        dualRow1ToolbarRow.layoutParams?.let { lp ->
            if (lp.height != rowHeight) {
                lp.height = rowHeight
                dualRow1ToolbarRow.layoutParams = lp
            }
        }
        dualRow1VoiceSlot.layoutParams?.let { lp ->
            if (lp.height != rowHeight) {
                lp.height = rowHeight
                dualRow1VoiceSlot.layoutParams = lp
            }
        }
        (toolsPillButton.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val targetW = (if (compact) 34 else 38).dpToPx(resources)
            val targetH = (if (compact) 26 else 30).dpToPx(resources)
            val targetEnd = if (isDualRowMode) 0 else (if (compact) 4 else 6).dpToPx(resources)
            val targetStart = if (isDualRowMode) (if (compact) 2 else 4).dpToPx(resources) else 0
            if (lp.width != targetW || lp.height != targetH || lp.marginEnd != targetEnd || lp.marginStart != targetStart) {
                lp.width = targetW
                lp.height = targetH
                lp.marginEnd = targetEnd
                lp.marginStart = targetStart
                toolsPillButton.layoutParams = lp
            }
        }
        val toolsPad = (if (compact) 4 else 5).dpToPx(resources)
        toolsPillButton.setPadding(toolsPad, toolsPad, toolsPad, toolsPad)

        (toolbarCollapseBtn.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val targetW = (if (compact) 28 else 32).dpToPx(resources)
            val targetH = (if (compact) 26 else 30).dpToPx(resources)
            if (lp.width != targetW || lp.height != targetH) {
                lp.width = targetW
                lp.height = targetH
                toolbarCollapseBtn.layoutParams = lp
            }
        }

        writingReviewBadgeView?.let { badge ->
            (badge.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                val targetH = (if (compact) 26 else 28).dpToPx(resources)
                val targetEnd = (if (compact) 4 else 6).dpToPx(resources)
                if (lp.height != targetH || lp.marginEnd != targetEnd) {
                    lp.height = targetH
                    lp.marginEnd = targetEnd
                    badge.layoutParams = lp
                }
            }
            val padH = (if (compact) 6 else 8).dpToPx(resources)
            val padV = (if (compact) 2 else 3).dpToPx(resources)
            badge.setPadding(padH, padV, padH, padV)
            writingReviewBadgeIcon?.let { icon ->
                val iconSize = (if (compact) 12 else 14).dpToPx(resources)
                (icon.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    val marginEnd = (if (compact) 3 else 4).dpToPx(resources)
                    if (lp.width != iconSize || lp.height != iconSize || lp.marginEnd != marginEnd) {
                        lp.width = iconSize
                        lp.height = iconSize
                        lp.marginEnd = marginEnd
                        icon.layoutParams = lp
                    }
                }
            }
            writingReviewBadgeCountView?.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 11f else 12f)
        }

        (collapseSuggestionsButton.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            val targetW = (if (compact) 32 else 36).dpToPx(resources)
            val targetH = (if (compact) 30 else 34).dpToPx(resources)
            if (lp.width != targetW || lp.height != targetH) {
                lp.width = targetW
                lp.height = targetH
                collapseSuggestionsButton.layoutParams = lp
            }
        }
        val collapsePad = (if (compact) 4 else 5).dpToPx(resources)
        collapseSuggestionsButton.setPadding(collapsePad, collapsePad, collapsePad, collapsePad)

        val keyPad = 6.dpToPx(resources)
        val keyW = if (isDualRowMode) 0 else (if (compact) 32 else 38).dpToPx(resources)
        val keyH = (if (compact) 30 else 34).dpToPx(resources)
        val keyWeight = if (isDualRowMode) 1f else 0f
        val keyMarginStart = if (isDualRowMode) 0 else (if (compact) 1 else 2).dpToPx(resources)
        for (i in 0 until toolbar.childCount) {
            val child = toolbar.getChildAt(i)
            (child.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.width != keyW || lp.height != keyH || lp.weight != keyWeight || lp.marginStart != keyMarginStart) {
                    lp.width = keyW
                    lp.height = keyH
                    lp.weight = keyWeight
                    lp.marginStart = keyMarginStart
                    child.layoutParams = lp
                }
            }
            child.setPadding(keyPad, keyPad, keyPad, keyPad)
        }
        pendingRemovalWord?.let { showInlineRemovalBar(it) }
        val activeShortcut = pendingClipboardShortcut
        val activeShortcutText = pendingClipboardShortcutText
        val activeShortcutAccept = pendingClipboardShortcutAccept
        if (activeShortcut != null && activeShortcutText != null && activeShortcutAccept != null) {
            setClipboardShortcutExpansion(activeShortcut, activeShortcutText, activeShortcutAccept)
        }
    }

    init {
        val colors = Settings.getValues().mColors

        // Legacy expand button kept strictly GONE; kb_tools_pill_btn is the permanent left trigger.
        toolbarExpandKey.visibility = GONE

        // Left zone (Single-Row) / Far-right (Dual-Row): Dedicated Tools pill
        toolsPillButton.setOnClickListener(this)

        // Far-left Row 2 Dual-Row collapse/expand button
        applyToolbarKeyVisual(toolbarCollapseBtn, colors)
        toolbarCollapseBtn.setOnClickListener { view ->
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
            toggleDualRowCollapsed()
        }

        // Writing review emerald badge placed in Row 2 (never inside Row 1 toolbar)
        createWritingReviewBadge(colors)

        // Apply Dual-Row vs Single-Row layout mode BEFORE populating toolbar keys
        applyDualRowLayoutMode(colors)
        applyStripContainerSurface(colors)
        applyToolsPillVisual(open = false, colors = colors, animate = false)

        // Right-side "<" collapse chevron button (visible only while active predictions are expanded)
        applyToolbarKeyVisual(collapseSuggestionsButton, colors)
        collapseSuggestionsButton.setOnClickListener { view ->
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
            predictionsCollapsedByUser = true
            updateStripZonesVisibility()
        }

        // Background indicator for quick-pinned keys (if used)
        val color = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND) or -0x1000000
        enabledToolKeyBackground.colors = intArrayOf(color, Color.TRANSPARENT)
        enabledToolKeyBackground.gradientType = GradientDrawable.RADIAL_GRADIENT
        enabledToolKeyBackground.gradientRadius = resources.getDimensionPixelSize(R.dimen.config_suggestions_strip_height) / 2.1f

        val mToolbarMode = if (isGone) ToolbarMode.HIDDEN else Settings.getValues().mToolbarMode
        if (mToolbarMode == ToolbarMode.TOOLBAR_KEYS || mToolbarMode == ToolbarMode.EXPANDABLE) {
            updateStripZonesVisibility(autoShowToolbar = true)
        }

        // Right zone: Clean uniform-stroke action keys, strictly excluding MORE_TOOLS to prevent duplicates.
        populateRightToolbarKeys(colors)
        cachedPinnedVoiceView = null
        for (pinnedKey in getPinnedToolbarKeys(context.prefs()).filterNot { it == ToolbarKey.MORE_TOOLS }) {
            val button = createToolbarKey(context, pinnedKey)
            button.layoutParams = newRightToolbarKeyLayoutParams()
            button.scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = 6.dpToPx(resources)
            button.setPadding(pad, pad, pad, pad)
            setupKey(button, colors)
            pinnedKeys.addView(button)
            if (pinnedKey == ToolbarKey.VOICE) {
                cachedPinnedVoiceView = button
            }
        }

        applyProportionalSizing()
        updateKeys()
    }

    private fun populateRightToolbarKeys(colors: Colors) {
        toolbar.removeAllViews()
        cachedToolbarVoiceView = null
        val compact = isCompactWidthMode()
        val cap = if (isDualRowMode) MAX_MINIMAL_TOOLBAR_ICONS else helium314.keyboard.latin.utils.MAX_TOOLBAR_ICONS
        for (key in getEnabledToolbarKeys(context.prefs()).filterNot { it == ToolbarKey.MORE_TOOLS }.take(cap)) {
            val button = createToolbarKey(context, key)
            button.layoutParams = newRightToolbarKeyLayoutParams(compact)
            button.scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = 6.dpToPx(resources)
            button.setPadding(pad, pad, pad, pad)
            setupKey(button, colors)
            attachToolbarKeyDragSupport(button, key)
            toolbar.addView(button)
            if (key == ToolbarKey.VOICE) {
                cachedToolbarVoiceView = button
            }
        }
    }

    private fun applyDualRowLayoutMode(colors: Colors) {
        val wantDualRow = Settings.getValues()?.mDualRowTopBar == true
        isDualRowMode = wantDualRow
        if (wantDualRow) {
            if (toolbarContainer.parent !== dualRow1ToolbarRow) {
                (toolbarContainer.parent as? ViewGroup)?.removeView(toolbarContainer)
                dualRow1ToolbarRow.addView(
                    toolbarContainer,
                    0,
                    LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f),
                )
            }
            toolbarContainer.isFillViewport = true
            toolbar.layoutParams = FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
            toolbar.gravity = Gravity.CENTER_VERTICAL
            if (toolsPillButton.parent !== dualRow1ToolbarRow) {
                (toolsPillButton.parent as? ViewGroup)?.removeView(toolsPillButton)
                dualRow1ToolbarRow.addView(
                    toolsPillButton,
                    LinearLayout.LayoutParams(38.dpToPx(resources), 30.dpToPx(resources)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginStart = 4.dpToPx(resources)
                    },
                )
            }
            updateDualRowCollapseVisual(colors)
        } else {
            isRow1Collapsed = false
            toolbarCollapseBtn.visibility = GONE
            if (toolsPillButton.parent !== suggestionsStripWrapper) {
                (toolsPillButton.parent as? ViewGroup)?.removeView(toolsPillButton)
                val insertAt = (suggestionsStripWrapper.indexOfChild(toolbarCollapseBtn) + 1)
                    .coerceIn(0, suggestionsStripWrapper.childCount)
                suggestionsStripWrapper.addView(
                    toolsPillButton,
                    insertAt,
                    LinearLayout.LayoutParams(38.dpToPx(resources), 30.dpToPx(resources)).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginEnd = 6.dpToPx(resources)
                    },
                )
            }
            if (toolbarContainer.parent !== suggestionsStripWrapper) {
                (toolbarContainer.parent as? ViewGroup)?.removeView(toolbarContainer)
                val insertAt = (suggestionsStripWrapper.indexOfChild(commandCenterSlot) + 1)
                    .coerceIn(0, suggestionsStripWrapper.childCount)
                suggestionsStripWrapper.addView(
                    toolbarContainer,
                    insertAt,
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT),
                )
            }
            toolbarContainer.isFillViewport = false
            toolbar.layoutParams = FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.MATCH_PARENT,
            )
            toolbar.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        applyStripContainerSurface(colors)
    }

    private fun updateDualRowCollapseVisual(colors: Colors) {
        val iconRes = if (isRow1Collapsed) R.drawable.kb_ic_toolbar_expand else R.drawable.kb_ic_toolbar_collapse
        toolbarCollapseBtn.setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate())
        toolbarCollapseBtn.contentDescription = context.getString(
            if (isRow1Collapsed) R.string.kb_toolbar_expand_desc else R.string.kb_toolbar_collapse_desc,
        )
        applyToolbarKeyVisual(toolbarCollapseBtn, colors)
    }

    fun toggleDualRowCollapsed() {
        if (!isDualRowMode) return
        setDualRowCollapsed(!isRow1Collapsed)
    }

    fun setDualRowCollapsed(collapsed: Boolean) {
        if (!isDualRowMode || isRow1Collapsed == collapsed) return
        isRow1Collapsed = collapsed
        val colors = Settings.getValues()?.mColors
        if (colors != null) {
            updateDualRowCollapseVisual(colors)
        }
        dualRow1Container.animate().cancel()
        if (voiceRow1OverlayView != null || inlineRow1BarView != null) {
            updateStripZonesVisibility()
            onStripHeightChanged?.invoke()
            return
        }
        if (KeyboardMotionUtil.areAnimationsEnabled(context)) {
            if (collapsed) {
                dualRow1Container.animate()
                    .alpha(0f)
                    .setDuration(KeyboardMotionUtil.DURATION_TOOLBAR_COLLAPSE_MS)
                    .setInterpolator(KeyboardMotionUtil.EXIT_INTERPOLATOR)
                    .withEndAction {
                        dualRow1Container.alpha = 1f
                        updateStripZonesVisibility()
                        onStripHeightChanged?.invoke()
                    }
                    .start()
            } else {
                dualRow1Container.alpha = 0f
                updateStripZonesVisibility()
                onStripHeightChanged?.invoke()
                dualRow1Container.animate()
                    .alpha(1f)
                    .setDuration(KeyboardMotionUtil.DURATION_TOOLBAR_EXPAND_MS)
                    .setInterpolator(KeyboardMotionUtil.ENTER_INTERPOLATOR)
                    .start()
            }
        } else {
            dualRow1Container.alpha = 1f
            updateStripZonesVisibility()
            onStripHeightChanged?.invoke()
        }
    }

    private fun applyStripContainerSurface(colors: Colors) {
        val oneUi = colors as? OneUiKeyboardColors
        if (isDualRowMode && oneUi != null) {
            setBackgroundColor(Color.TRANSPARENT)
            dualRow1Container.setBackgroundColor(oneUi.getDualRowToolbarBackground())
            dualRowDivider.setBackgroundColor(oneUi.getHairlineDividerColor())
            suggestionsStripWrapper.setBackgroundColor(oneUi.getDualRowPredictionBackground())
            return
        }
        dualRow1Container.setBackgroundColor(
            if (colors.isGlassTransparencyActive() || colors.getTransparencyStyle() != KeyboardTransparencyStyle.FROSTED) {
                Color.TRANSPARENT
            } else {
                colors.get(ColorType.STRIP_BACKGROUND)
            },
        )
        suggestionsStripWrapper.setBackgroundColor(Color.TRANSPARENT)
        if (colors.isGlassTransparencyActive() || colors.getTransparencyStyle() != KeyboardTransparencyStyle.FROSTED) {
            setBackgroundColor(Color.TRANSPARENT)
        } else {
            colors.setBackground(this, ColorType.STRIP_BACKGROUND)
        }
    }

    fun refreshThemeColors() {
        val colors = Settings.getValues()?.mColors ?: return
        val prevDualRow = isDualRowMode
        applyDualRowLayoutMode(colors)
        if (prevDualRow != isDualRowMode) {
            populateRightToolbarKeys(colors)
            applyProportionalSizing()
            updateStripZonesVisibility()
            onStripHeightChanged?.invoke()
        }
        layoutHelper.refreshColors(colors)
        val density = resources.displayMetrics.density
        val needsShadow = colors.needsAdaptiveContrastShadow()
        for (word in wordViews) {
            colors.setBackground(word, ColorType.STRIP_BACKGROUND)
            if (needsShadow) {
                val tc = word.currentTextColor
                val isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(tc, 0xFF)) >= 0.45
                word.setShadowLayer(2.5f * density, 0f, 0.8f * density, if (isLight) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
            } else {
                word.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }
        applyToolsPillVisual(open = isToolsPanelOpen, colors = colors, animate = false)
        applyWritingReviewBadgeVisual(colors)
        applyToolbarKeyVisual(collapseSuggestionsButton, colors)
        if (isDualRowMode) {
            updateDualRowCollapseVisual(colors)
        }
        for (i in 0 until toolbar.childCount) {
            val child = toolbar.getChildAt(i)
            if (child is ImageButton) {
                applyToolbarKeyVisual(child, colors)
            }
        }
        pendingRemovalWord?.let { showInlineRemovalBar(it) }
        val activeShortcut = pendingClipboardShortcut
        val activeShortcutText = pendingClipboardShortcutText
        val activeShortcutAccept = pendingClipboardShortcutAccept
        if (activeShortcut != null && activeShortcutText != null && activeShortcutAccept != null) {
            setClipboardShortcutExpansion(activeShortcut, activeShortcutText, activeShortcutAccept)
        }
    }

    fun refreshToolbarKeys() {
        val colors = Settings.getValues()?.mColors ?: return
        highlightedSlotKey = null
        populateRightToolbarKeys(colors)
        applyProportionalSizing()
        updateVoiceKey()
        updateStripZonesVisibility()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachToolbarKeyDragSupport(button: ImageButton, key: ToolbarKey) {
        if (key == ToolbarKey.MORE_TOOLS) return
        var downRawX = 0f
        var downRawY = 0f
        var dragStarted = false
        var dragRunnable: Runnable? = null

        button.setOnTouchListener { v, event ->
            val handler = toolbarDragHandler ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dragStarted = false
                    val pending = Runnable {
                        dragStarted = true
                        v.isPressed = false
                        runCatching {
                            AudioAndHapticFeedbackManager.getInstance()
                                .performHapticFeedback(v, HapticEvent.KEY_LONG_PRESS)
                        }
                        handler.onToolbarKeyDragStart(key, v, downRawX, downRawY)
                    }
                    dragRunnable = pending
                    dragHandler.postDelayed(pending, DRAG_HOLD_TIMEOUT_MS)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragStarted && hypot((event.rawX - downRawX).toDouble(), (event.rawY - downRawY).toDouble()) > touchSlopPx) {
                        dragRunnable?.let { dragHandler.removeCallbacks(it) }
                        dragRunnable = null
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragRunnable?.let { dragHandler.removeCallbacks(it) }
                    dragRunnable = null
                    if (dragStarted) {
                        dragStarted = false
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    fun triggerToolbarKeyLongClickFallback(key: ToolbarKey) {
        if (!::listener.isInitialized) return
        val button = toolbar.findViewWithTag<View>(key) ?: return
        onLongClickToolbarKey(button)
    }

    private val layoutHelper = SuggestionStripLayoutHelper(context, attrs, defStyle, wordViews, dividerViews, debugInfoViews)
    private val moreSuggestionsView = moreSuggestionsContainer.findViewById<MoreSuggestionsView>(R.id.more_suggestions_view).apply {
        val slidingListener = object : SimpleOnGestureListener() {
            override fun onScroll(down: MotionEvent?, me: MotionEvent, deltaX: Float, deltaY: Float): Boolean {
                if (down == null) return false
                val dy = me.y - down.y
                val dx = me.x - down.x

                if (Settings.getValues().mToolbarSwipeDownToHide && dy > 50.dpToPx(resources) && abs(dy) > abs(dx)) {
                    listener.onSwipeDownOnToolbar()
                    return true
                }

                return if (!isExternalSuggestionVisible && toolbarContainer.visibility != VISIBLE && deltaY > 0 && dy < (-10).dpToPx(resources)) showMoreSuggestions()
                else false
            }
        }
        gestureDetector = GestureDetector(context, slidingListener)
    }

    // public stuff

    val isShowingMoreSuggestionPanel get() = moreSuggestionsView.isShowingInParent

    /** Center slot container exposed for future Phase K3 voice-recorder pill mounting. */
    fun getCommandCenterSlot(): FrameLayout = commandCenterSlot

    fun isToolsDrawerOpen(): Boolean = isToolsPanelOpen

    fun getToolbarKeyCount(): Int = toolbar.childCount

    fun hasLiveDictionarySuggestions(words: SuggestedWords): Boolean =
        !words.isEmpty && !words.isPunctuationSuggestions()

    fun isAiPolishOverlayActive(): Boolean = aiPolishOverlayView != null

    fun isVoiceOverlayActive(): Boolean = voiceOverlayView != null || voiceRow1OverlayView != null

    fun isAiPanelOpen(): Boolean = isAiPanelOpen

    fun isInlineRemovalBarVisible(): Boolean = inlineRemovalBar != null && inlineRemovalBar?.isVisible == true

    fun isClipboardShortcutVisible(): Boolean = clipboardShortcutView?.visibility == VISIBLE

    fun setClipboardShortcutExpansion(
        shortcut: String,
        expandedText: String,
        onAccept: () -> Unit,
    ) {
        clearClipboardShortcutExpansionSilent()
        pendingClipboardShortcut = shortcut
        pendingClipboardShortcutText = expandedText
        pendingClipboardShortcutAccept = onAccept

        val colors = Settings.getValues().mColors
        val compact = isCompactWidthMode()
        val density = resources.displayMetrics.density
        val isHighContrast = (colors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        val stripBg = colors.get(ColorType.STRIP_BACKGROUND)
        val accentColor = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
        val labelColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(
            preferred = colors.get(ColorType.SUGGESTED_WORD),
            surfaceColor = stripBg,
        )
        val chipBgColor = if (isHighContrast) {
            colors.get(ColorType.KEY_BACKGROUND)
        } else {
            ColorUtils.blendARGB(ColorUtils.setAlphaComponent(stripBg, 0xFF), accentColor, 0.18f)
        }
        val chipTextColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(labelColor, chipBgColor)
        val chipStrokeColor = if (isHighContrast) accentColor else ColorUtils.setAlphaComponent(accentColor, 140)
        val pillHeight = (if (compact) 28 else 32).dpToPx(resources)
        val cornerPx = 15f * density
        val strokePx = (if (isHighContrast) 1.4f else 1f) * density

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL,
            )
            setPadding(2.dpToPx(resources), 0, 2.dpToPx(resources), 0)
        }

        val chip = LinearLayout(context).apply {
            id = R.id.kb_clipboard_shortcut_chip
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            val padH = (if (compact) 8 else 10).dpToPx(resources)
            setPadding(padH, 0, padH, 0)
            layoutParams = LinearLayout.LayoutParams(0, pillHeight, 1f).apply {
                marginEnd = 4.dpToPx(resources)
            }
            val normal = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
                setColor(chipBgColor)
                setStroke(strokePx.toInt().coerceAtLeast(1), chipStrokeColor)
            }
            val pressed = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerPx
                setColor(ColorUtils.blendARGB(chipBgColor, accentColor, 0.25f))
                setStroke(strokePx.toInt().coerceAtLeast(1), accentColor)
            }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), pressed)
                addState(intArrayOf(), normal)
            }
            setOnClickListener { btn ->
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, btn, HapticEvent.KEY_PRESS)
                onAccept()
            }
        }

        val pasteIcon = ImageView(context).apply {
            val iconSize = (if (compact) 14 else 16).dpToPx(resources)
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                marginEnd = 6.dpToPx(resources)
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            ContextCompat.getDrawable(context, R.drawable.kb_ic_clipboard)?.mutate()?.let { d ->
                d.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                    accentColor,
                    BlendModeCompat.SRC_IN,
                )
                setImageDrawable(d)
            }
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        val textView = TextView(context).apply {
            id = R.id.kb_clipboard_shortcut_text
            text = expandedText
            setTextColor(chipTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 12.5f else 13.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }

        chip.addView(pasteIcon)
        chip.addView(textView)

        val dismissBtn = ImageButton(context, null, 0).apply {
            id = R.id.kb_clipboard_shortcut_dismiss
            val btnSize = (if (compact) 28 else 32).dpToPx(resources)
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = 6.dpToPx(resources)
            setPadding(pad, pad, pad, pad)
            contentDescription = context.getString(R.string.kb_overflow_close)
            val closeIcon = ContextCompat.getDrawable(context, R.drawable.kb_ic_close)?.mutate()
            setImageDrawable(closeIcon)
            setOnClickListener { btn ->
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, btn, HapticEvent.KEY_PRESS)
                clearClipboardShortcutExpansion()
            }
        }
        applyToolbarKeyVisual(dismissBtn, colors)

        container.addView(chip)
        container.addView(dismissBtn)
        commandCenterSlot.addView(container)
        clipboardShortcutView = container
        updateStripZonesVisibility()
    }

    fun clearClipboardShortcutExpansion() {
        if (clearClipboardShortcutExpansionSilent()) {
            updateStripZonesVisibility()
        }
    }

    private fun clearClipboardShortcutExpansionSilent(): Boolean {
        val view = clipboardShortcutView
        val hadState = view != null || pendingClipboardShortcut != null
        if (view != null) {
            (view.parent as? ViewGroup)?.removeView(view)
        }
        clipboardShortcutView = null
        pendingClipboardShortcut = null
        pendingClipboardShortcutText = null
        pendingClipboardShortcutAccept = null
        return hadState
    }

    fun setWritingReviewBadge(count: Int, onClick: (() -> Unit)?) {
        val clamped = count.coerceAtLeast(0)
        writingReviewCount = clamped
        onWritingReviewBadgeClick = if (clamped > 0) onClick else null
        updateStripZonesVisibility()
    }

    fun isWritingReviewBadgeVisible(): Boolean = writingReviewBadgeView?.visibility == VISIBLE

    fun getWritingReviewBadgeCount(): Int = writingReviewCount

    fun setAiPanelOpen(open: Boolean) {
        if (open) {
            dismissInlineRemovalBarSilent()
        }
        if (isAiPanelOpen == open) return
        isAiPanelOpen = open
        updateStripZonesVisibility()
    }

    fun setVoiceOverlayView(view: View?) {
        voiceOverlayView?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
        }
        voiceOverlayView = null
        if (view != null) {
            dismissInlineRemovalBarSilent()
            dismissMoreSuggestionsPanel()
            (view.parent as? ViewGroup)?.removeView(view)
            val lp = FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL,
            )
            commandCenterSlot.addView(view, lp)
            voiceOverlayView = view
        }
        updateStripZonesVisibility()
    }

    fun setVoiceRow1OverlayView(view: View?) {
        val hadPrev = voiceRow1OverlayView != null
        voiceRow1OverlayView?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
        }
        voiceRow1OverlayView = null
        dualRow1VoiceSlot.removeAllViews()
        if (view != null) {
            dismissMoreSuggestionsPanel()
            (view.parent as? ViewGroup)?.removeView(view)
            val lp = FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL,
            )
            dualRow1VoiceSlot.addView(view, lp)
            voiceRow1OverlayView = view
        }
        updateStripZonesVisibility()
        if (hadPrev != (view != null)) {
            onStripHeightChanged?.invoke()
        }
    }

    fun setInlineRow1BarView(view: View?, twoRowHeight: Boolean = false) {
        val hadPrev = inlineRow1BarView != null
        val prevTwoRow = inlineRow1TwoRowHeight
        inlineRow1BarView?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
        }
        inlineRow1BarView = null
        inlineRow1TwoRowHeight = false
        dualRow1InlineBarSlot.removeAllViews()
        if (view != null) {
            dismissMoreSuggestionsPanel()
            (view.parent as? ViewGroup)?.removeView(view)
            val lp = FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL,
            )
            dualRow1InlineBarSlot.addView(view, lp)
            inlineRow1BarView = view
            inlineRow1TwoRowHeight = twoRowHeight
        }
        updateStripZonesVisibility()
        if (hadPrev != (view != null) || prevTwoRow != inlineRow1TwoRowHeight) {
            onStripHeightChanged?.invoke()
        }
    }

    fun setAiPolishOverlayView(view: View?) {
        aiPolishOverlayView?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
        }
        aiPolishOverlayView = null
        if (view != null) {
            dismissInlineRemovalBarSilent()
            dismissMoreSuggestionsPanel()
            (view.parent as? ViewGroup)?.removeView(view)
            val lp = FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL,
            )
            commandCenterSlot.addView(view, lp)
            aiPolishOverlayView = view
        }
        updateStripZonesVisibility()
    }

    fun dismissInlineRemovalBar() {
        if (dismissInlineRemovalBarSilent()) {
            updateStripZonesVisibility()
        }
    }

    private fun dismissInlineRemovalBarSilent(): Boolean {
        val bar = inlineRemovalBar ?: return false
        (bar.parent as? ViewGroup)?.removeView(bar)
        inlineRemovalBar = null
        pendingRemovalWord = null
        return true
    }

    fun setToolsPanelOpen(open: Boolean) {
        if (open) {
            dismissInlineRemovalBarSilent()
        }
        if (isToolsPanelOpen == open) return
        isToolsPanelOpen = open
        val colors = Settings.getValues()?.mColors ?: return
        applyToolsPillVisual(open = open, colors = colors, animate = isDualRowMode)
        updateStripZonesVisibility()
    }

    /** A connection back to the input method. */
    fun setListener(newListener: Listener, inputView: View) {
        listener = newListener
        moreSuggestionsView.listener = newListener
        moreSuggestionsView.mainKeyboardView = inputView.findViewById(R.id.keyboard_view)
    }

    fun setRtl(isRtlLanguage: Boolean) {
        val newLayoutDirection: Int
        if (!Settings.getValues().mVarToolbarDirection)
            newLayoutDirection = LAYOUT_DIRECTION_LOCALE
        else {
            newLayoutDirection = if (isRtlLanguage) LAYOUT_DIRECTION_RTL else LAYOUT_DIRECTION_LTR
            direction = if (isRtlLanguage) -1 else 1
        }
        if (layoutDirection != newLayoutDirection) {
            layoutDirection = newLayoutDirection
        }
        if (suggestionsStrip.layoutDirection != newLayoutDirection) {
            suggestionsStrip.layoutDirection = newLayoutDirection
        }
    }

    private fun updateStripZonesVisibility(
        autoShowToolbar: Boolean = Settings.getValues()?.mAutoShowToolbar ?: true,
    ) {
        val toolbarHiddenMode = Settings.getValues()?.mToolbarMode == ToolbarMode.HIDDEN
        val showInlineBar = inlineRow1BarView != null
        val showVoiceRow1 = !showInlineBar && voiceRow1OverlayView != null
        val showVoice = voiceOverlayView != null
        val showAiPolish = !showVoice && aiPolishOverlayView != null
        val showInlineRemoval = !showVoice && !showAiPolish && !isAiPanelOpen && inlineRemovalBar != null
        val showClipboardShortcut = !showVoice && !showAiPolish && !isAiPanelOpen && !showInlineRemoval && clipboardShortcutView != null
        val showExternal = !showVoice && !showAiPolish && !isAiPanelOpen && !showInlineRemoval && !showClipboardShortcut && isExternalSuggestionVisible
        val showLivePredictions = !showVoice &&
            !showAiPolish &&
            !isAiPanelOpen &&
            !showInlineRemoval &&
            !showClipboardShortcut &&
            !showExternal &&
            !isToolsPanelOpen &&
            !predictionsCollapsedByUser &&
            hasLiveDictionarySuggestions(suggestedWords)
        val badgeWasVisible = writingReviewBadgeView?.isVisible == true
        val showWritingBadge = writingReviewCount > 0 &&
            !showVoice &&
            !showAiPolish &&
            !isAiPanelOpen &&
            !showInlineRemoval &&
            !showClipboardShortcut &&
            !showExternal &&
            !isToolsPanelOpen

        if (isDualRowMode) {
            val showRow1 = showInlineBar || showVoiceRow1 || !isRow1Collapsed
            dualRow1Container.isVisible = showRow1
            dualRowDivider.isVisible = showRow1
            dualRow1InlineBarSlot.isVisible = showInlineBar
            dualRow1VoiceSlot.isVisible = showVoiceRow1
            dualRow1ToolbarRow.isVisible = showRow1 && !showInlineBar && !showVoiceRow1
            suggestionsStripWrapper.isVisible = true
            toolbarCollapseBtn.isVisible = !showInlineBar && !showVoiceRow1
            toolbarContainer.isVisible = !toolbarHiddenMode
        } else {
            if (showInlineBar) {
                dualRow1Container.isVisible = true
                dualRow1InlineBarSlot.isVisible = true
                dualRow1VoiceSlot.isVisible = false
                dualRow1ToolbarRow.isVisible = false
                dualRowDivider.isVisible = false
                suggestionsStripWrapper.isVisible = false
                toolbarCollapseBtn.isVisible = false
            } else {
                dualRow1Container.isVisible = false
                dualRow1InlineBarSlot.isVisible = false
                dualRow1VoiceSlot.isVisible = false
                dualRow1ToolbarRow.isVisible = false
                dualRowDivider.isVisible = false
                suggestionsStripWrapper.isVisible = true
                toolbarCollapseBtn.isVisible = false
            }
        }

        writingReviewBadgeView?.let { badge ->
            badge.isVisible = showWritingBadge
            if (showWritingBadge) {
                val compactLabel = showLivePredictions || isCompactWidthMode() || toolbar.childCount >= 5
                writingReviewBadgeCountView?.text = if (compactLabel) {
                    writingReviewCount.toString()
                } else {
                    context.getString(R.string.kb_ai_review_badge_label, writingReviewCount)
                }
                badge.contentDescription = context.getString(R.string.kb_ai_review_badge_desc, writingReviewCount)
            }
        }

        if (showVoice) {
            voiceOverlayView?.isVisible = true
            aiPolishOverlayView?.isVisible = false
            inlineRemovalBar?.isVisible = false
            clipboardShortcutView?.isVisible = false
            if (!isDualRowMode) toolbarContainer.isVisible = false
            collapseSuggestionsButton.isVisible = false
            suggestionsStrip.isVisible = false
        } else if (showAiPolish) {
            aiPolishOverlayView?.isVisible = true
            inlineRemovalBar?.isVisible = false
            clipboardShortcutView?.isVisible = false
            if (!isDualRowMode) toolbarContainer.isVisible = false
            collapseSuggestionsButton.isVisible = false
            suggestionsStrip.isVisible = false
        } else if (showInlineRemoval) {
            inlineRemovalBar?.isVisible = true
            clipboardShortcutView?.isVisible = false
            if (!isDualRowMode) toolbarContainer.isVisible = false
            collapseSuggestionsButton.isVisible = false
            suggestionsStrip.isVisible = false
        } else if (showClipboardShortcut) {
            clipboardShortcutView?.isVisible = true
            if (!isDualRowMode) toolbarContainer.isVisible = false
            collapseSuggestionsButton.isVisible = false
            suggestionsStrip.isVisible = false
        } else if (showExternal) {
            clipboardShortcutView?.isVisible = false
            if (!isDualRowMode) toolbarContainer.isVisible = false
            collapseSuggestionsButton.isVisible = false
            suggestionsStrip.isVisible = true
        } else if (showLivePredictions) {
            clipboardShortcutView?.isVisible = false
            if (!isDualRowMode) toolbarContainer.isVisible = false
            collapseSuggestionsButton.isVisible = !isDualRowMode
            suggestionsStrip.isVisible = true
        } else {
            clipboardShortcutView?.isVisible = false
            if (!isDualRowMode) {
                val showRightActions = autoShowToolbar && !toolbarHiddenMode
                toolbarContainer.isVisible = showRightActions
            }
            collapseSuggestionsButton.isVisible = false
            suggestionsStrip.isVisible = false
        }
        pinnedKeys.isVisible = false

        if (badgeWasVisible != showWritingBadge && showLivePredictions) {
            layoutSuggestionsInCenterSlot()
        }

        if (DEBUG_SUGGESTIONS) {
            for (view in debugInfoViews) {
                view.visibility = suggestionsStrip.visibility
            }
        }
    }

    fun setToolbarVisibility(toolbarVisible: Boolean) {
        if (isVoiceOccupyingPredictionSlot() || isAiPolishOverlayActive()) return
        updateStripZonesVisibility(autoShowToolbar = toolbarVisible)
    }

    fun setSuggestions(suggestions: SuggestedWords, isRtlLanguage: Boolean) {
        if (isVoiceOccupyingPredictionSlot() || isAiPolishOverlayActive() || isAiPanelOpen) {
            suggestedWords = suggestions
            updateStripZonesVisibility()
            return
        }
        dismissInlineRemovalBarSilent()
        clear()
        setRtl(isRtlLanguage)
        val hasLive = hasLiveDictionarySuggestions(suggestions)
        if (hasLive) {
            predictionsCollapsedByUser = false
        } else {
            predictionsCollapsedByUser = false
        }
        suggestedWords = suggestions
        isExternalSuggestionVisible = false
        updateKeys()

        val autoShowToolbar = Settings.getValues()?.mAutoShowToolbar ?: true
        // Update zone visibility BEFORE measuring center-slot width so toolbarContainer is GONE
        // and suggestionsStrip receives full center width for 3-word layout.
        updateStripZonesVisibility(autoShowToolbar = autoShowToolbar)

        if (hasLive && !predictionsCollapsedByUser && !isToolsPanelOpen) {
            layoutSuggestionsInCenterSlot()
        } else {
            startIndexOfMoreSuggestions = 0
        }
    }

    private fun layoutSuggestionsInCenterSlot() {
        val measuredWidth = suggestionsStrip.width
        val fallbackWidth = computeFallbackCenterWidth()
        val effectiveWidth = if (measuredWidth > 0) measuredWidth else fallbackWidth
        lastLaidOutStripWidth = effectiveWidth
        startIndexOfMoreSuggestions = layoutHelper.layoutAndReturnStartIndexOfMoreSuggestions(
            context,
            suggestedWords,
            suggestionsStrip,
            this,
            effectiveWidth,
        )
        if (measuredWidth <= 0 && !pendingRelayoutForWidth) {
            pendingRelayoutForWidth = true
            suggestionsStrip.post {
                pendingRelayoutForWidth = false
                if (hasLiveDictionarySuggestions(suggestedWords) &&
                    !predictionsCollapsedByUser &&
                    !isExternalSuggestionVisible &&
                    !isToolsPanelOpen &&
                    suggestionsStrip.width > 0 &&
                    suggestionsStrip.width != lastLaidOutStripWidth
                ) {
                    layoutSuggestionsInCenterSlot()
                }
            }
        }
    }

    private fun computeFallbackCenterWidth(): Int {
        if (commandCenterSlot.width > 0) return commandCenterSlot.width
        val hostWidth = this.width
        if (hostWidth <= 0) return 0
        val toolsWidth = toolsPillButton.width.takeIf { it > 0 } ?: 44.dpToPx(resources)
        val badgeWidth = if (writingReviewBadgeView?.isVisible == true) {
            val measured = writingReviewBadgeView?.width?.takeIf { it > 0 }
                ?: (if (isCompactWidthMode()) 40 else 52).dpToPx(resources)
            val marginEnd = (writingReviewBadgeView?.layoutParams as? LinearLayout.LayoutParams)?.marginEnd
                ?: (if (isCompactWidthMode()) 4 else 6).dpToPx(resources)
            measured + marginEnd
        } else {
            0
        }
        val collapseWidth = collapseSuggestionsButton.width.takeIf { it > 0 } ?: 36.dpToPx(resources)
        return (hostWidth - paddingStart - paddingEnd - 12.dpToPx(resources) - toolsWidth - badgeWidth - collapseWidth)
            .coerceAtLeast(0)
    }

    fun setExternalSuggestionView(view: View?, addCloseButton: Boolean) {
        if (isVoiceOccupyingPredictionSlot() || isAiPolishOverlayActive() || isAiPanelOpen) return
        dismissInlineRemovalBarSilent()
        clearClipboardShortcutExpansionSilent()
        clear()
        isExternalSuggestionVisible = true

        if (addCloseButton) {
            val wrapper = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
            }
            if (view != null) {
                (view.parent as? ViewGroup)?.removeView(view)
                val pillLp = FrameLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT,
                    32.dpToPx(resources),
                    Gravity.CENTER,
                )
                wrapper.addView(view, pillLp)
            }
            suggestionsStrip.addView(wrapper)

            val closeButton = ImageButton(context, null, 0).apply {
                layoutParams = LinearLayout.LayoutParams(34.dpToPx(resources), 34.dpToPx(resources)).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val pad = 7.dpToPx(resources)
                setPadding(pad, pad, pad, pad)
                contentDescription = context.getString(R.string.kb_overflow_close)
                val closeIcon = ContextCompat.getDrawable(context, R.drawable.kb_ic_close)?.mutate()
                setImageDrawable(closeIcon)
                setOnClickListener { btn ->
                    AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, btn, HapticEvent.KEY_PRESS)
                    listener.removeExternalSuggestions()
                }
            }
            val colors = Settings.getValues().mColors
            applyToolbarKeyVisual(closeButton, colors)
            suggestionsStrip.addView(closeButton)
        } else if (view != null) {
            (view.parent as? ViewGroup)?.removeView(view)
            suggestionsStrip.addView(view)
        }

        updateStripZonesVisibility()
    }

    private fun visibleToolbarKeyChildren(): List<Pair<ToolbarKey, View>> {
        val result = ArrayList<Pair<ToolbarKey, View>>(toolbar.childCount)
        for (i in 0 until toolbar.childCount) {
            val child = toolbar.getChildAt(i)
            if (child.visibility != VISIBLE) continue
            val key = child.tag as? ToolbarKey ?: continue
            if (key == ToolbarKey.MORE_TOOLS) continue
            result.add(key to child)
        }
        return result
    }

    fun isPointInsideToolbarDropZone(rawX: Float, rawY: Float, verticalSlopPx: Int = 0): Boolean {
        if (visibility != VISIBLE) return false
        if (isDualRowMode) {
            if (dualRow1ToolbarRow.visibility != VISIBLE) return false
            val loc = IntArray(2)
            dualRow1ToolbarRow.getLocationOnScreen(loc)
            val top = loc[1] - verticalSlopPx
            val bottom = loc[1] + dualRow1ToolbarRow.height + verticalSlopPx
            val left = loc[0]
            val right = loc[0] + toolbarContainer.right
            return rawX in left.toFloat()..right.toFloat() && rawY in top.toFloat()..bottom.toFloat()
        }
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val top = loc[1] - verticalSlopPx
        val bottom = loc[1] + height + verticalSlopPx
        val left = loc[0] + toolsPillButton.right
        val right = loc[0] + width
        return rawX in left.toFloat()..right.toFloat() && rawY in top.toFloat()..bottom.toFloat()
    }

    fun resolveToolbarDirectHitSlotKey(rawX: Float): ToolbarKey? {
        val visible = visibleToolbarKeyChildren()
        if (visible.isEmpty()) return null
        val loc = IntArray(2)
        for ((key, child) in visible) {
            if (child.width <= 0) continue
            child.getLocationOnScreen(loc)
            if (rawX >= loc[0] && rawX <= loc[0] + child.width) {
                return key
            }
        }
        return null
    }

    fun resolveToolbarNearestSlotKey(rawX: Float): ToolbarKey? {
        val visible = visibleToolbarKeyChildren()
        if (visible.isEmpty()) return null
        val loc = IntArray(2)
        var bestKey: ToolbarKey? = null
        var bestDist = Float.MAX_VALUE
        for ((key, child) in visible) {
            if (child.width <= 0) continue
            child.getLocationOnScreen(loc)
            val centerX = loc[0] + child.width * 0.5f
            val dist = abs(rawX - centerX)
            if (dist < bestDist) {
                bestDist = dist
                bestKey = key
            }
        }
        return bestKey
    }

    fun resolveToolbarDropSlotIndex(rawX: Float): Int {
        val visible = visibleToolbarKeyChildren()
        val hitKey = resolveToolbarDirectHitSlotKey(rawX) ?: return -1
        return visible.indexOfFirst { it.first == hitKey }
    }

    fun highlightToolbarDropSlot(
        rawX: Float,
        rawY: Float,
        preferNearest: Boolean = false,
        verticalSlopPx: Int = 0,
    ): Int {
        if (!isPointInsideToolbarDropZone(rawX, rawY, verticalSlopPx)) {
            clearToolbarDropHighlight()
            return -1
        }
        val targetKey = if (preferNearest) {
            resolveToolbarNearestSlotKey(rawX)
        } else {
            resolveToolbarDirectHitSlotKey(rawX)
        }
        highlightToolbarDropSlotKey(targetKey)
        if (targetKey == null) return -1
        return visibleToolbarKeyChildren().indexOfFirst { it.first == targetKey }
    }

    fun highlightToolbarDropSlotKey(targetKey: ToolbarKey?) {
        if (targetKey == highlightedSlotKey) return
        clearToolbarDropHighlight()
        highlightedSlotKey = targetKey
        if (targetKey != null) {
            val child = visibleToolbarKeyChildren().firstOrNull { it.first == targetKey }?.second
            if (child != null) {
                val accent = Settings.getValues()?.mColors?.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND) ?: 0xFF2563EB.toInt()
                child.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 14f * resources.displayMetrics.density
                    setColor(ColorUtils.setAlphaComponent(accent, 42))
                    setStroke((1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1), accent)
                }
            }
        }
    }

    fun clearToolbarDropHighlight() {
        val prevKey = highlightedSlotKey
        highlightedSlotKey = null
        if (prevKey != null) {
            val child = toolbar.findViewWithTag<View>(prevKey)
            if (child is ImageButton) {
                Settings.getValues()?.mColors?.let { applyToolbarKeyVisual(child, it) }
            }
        }
    }

    fun setMoreSuggestionsHeight(remainingHeight: Int) {
        layoutHelper.setMoreSuggestionsHeight(remainingHeight)
    }

    fun dismissMoreSuggestionsPanel() {
        moreSuggestionsView.dismissPopupKeysPanel()
    }

    // overrides: necessarily public, but not used from outside

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        setToolbarButtonsActivatedStateOnPrefChange(pinnedKeys, key)
        setToolbarButtonsActivatedStateOnPrefChange(toolbar, key)
        if (key == Settings.PREF_ALWAYS_INCOGNITO_MODE)
            GlobalScope.launch { delay(10); withContext(Dispatchers.Main) { updateKeys() } }
    }

    override fun onVisibilityChanged(view: View, visibility: Int) {
        super.onVisibilityChanged(view, visibility)
        if (view === this) {
            if (visibility != VISIBLE) {
                suggestionsStrip.visibility = visibility
            } else {
                updateStripZonesVisibility(autoShowToolbar = Settings.getValues()?.mAutoShowToolbar ?: true)
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        dragHandler.removeCallbacksAndMessages(null)
        dualRow1Container.animate().cancel()
        toolsPillButton.animate().cancel()
        dismissMoreSuggestionsPanel()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && w != oldw &&
            hasLiveDictionarySuggestions(suggestedWords) &&
            !predictionsCollapsedByUser &&
            !isExternalSuggestionVisible &&
            !isToolsPanelOpen &&
            !isAiPanelOpen &&
            !isVoiceOccupyingPredictionSlot() &&
            !isAiPolishOverlayActive() &&
            !isInlineRemovalBarVisible()
        ) {
            layoutSuggestionsInCenterSlot()
        }
    }

    override fun dispatchPopulateAccessibilityEvent(event: AccessibilityEvent): Boolean {
        return true
    }

    override fun onInterceptTouchEvent(motionEvent: MotionEvent): Boolean {
        return moreSuggestionsView.shouldInterceptTouchEvent(motionEvent)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(motionEvent: MotionEvent): Boolean {
        moreSuggestionsView.touchEvent(motionEvent)
        return true
    }

    override fun onClick(view: View) {
        if (view === toolsPillButton) {
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
            listener.onCodeInput(
                KeyCode.MORE_TOOLS,
                Constants.SUGGESTION_STRIP_COORDINATE,
                Constants.SUGGESTION_STRIP_COORDINATE,
                false,
            )
            return
        }
        val tag = view.tag
        if (tag is ToolbarKey) {
            onClickToolbarKey(view) { listener.onCodeInput(it, Constants.SUGGESTION_STRIP_COORDINATE, Constants.SUGGESTION_STRIP_COORDINATE, false) }
            return
        }
        AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS)

        if (tag is Int) {
            if (tag >= suggestedWords.size()) {
                return
            }
            val wordInfo = suggestedWords.getInfo(tag)
            listener.pickSuggestionManually(wordInfo)
        }
    }

    override fun onLongClick(view: View): Boolean {
        if (view.tag is ToolbarKey) {
            if (isToolsPanelOpen) {
                return true
            }
            onLongClickToolbarKey(view)
            return true
        }
        AudioAndHapticFeedbackManager.getInstance().performHapticFeedback(this, HapticEvent.KEY_LONG_PRESS)
        return if (view is TextView && wordViews.contains(view)) {
            onLongClickSuggestion(view)
        } else {
            showMoreSuggestions()
        }
    }

    // actually private stuff

    private fun onLongClickToolbarKey(view: View) {
        val tag = view.tag as? ToolbarKey ?: return
        if (!Settings.getValues().mQuickPinToolbarKeys || view.parent === pinnedKeys) {
            onLongClickToolbarKey(view) { code, isRepeat -> listener.onCodeInput(code, Constants.SUGGESTION_STRIP_COORDINATE, Constants.SUGGESTION_STRIP_COORDINATE, isRepeat) }
        } else if (view.parent === toolbar) {
            AudioAndHapticFeedbackManager.getInstance().performHapticFeedback(this, HapticEvent.KEY_LONG_PRESS)
            val pinnedKeyView = pinnedKeys.findViewWithTag<View>(tag)
            if (pinnedKeyView == null) {
                addKeyToPinnedKeys(tag)
                toolbar.findViewWithTag<View>(tag).background = enabledToolKeyBackground
                addPinnedKey(context.prefs(), tag)
            } else {
                removePinnedKey(context.prefs(), tag)
                Settings.getValues().mColors.setBackground(toolbar.findViewWithTag(tag), ColorType.STRIP_BACKGROUND)
                pinnedKeys.removeView(pinnedKeyView)
                if (tag == ToolbarKey.VOICE) {
                    cachedPinnedVoiceView = null
                }
            }
        }
    }

    internal fun isRemovableSuggestion(info: SuggestedWordInfo): Boolean {
        if (info.mWord.isBlank()) return false
        if (info.isKindOf(SuggestedWordInfo.KIND_TYPED) ||
            info.isKindOf(SuggestedWordInfo.KIND_HARDCODED) ||
            info.isKindOf(SuggestedWordInfo.KIND_APP_DEFINED)
        ) {
            return false
        }
        val dict = info.mSourceDict
        if (dict == Dictionary.DICTIONARY_USER_TYPED ||
            dict == Dictionary.DICTIONARY_HARDCODED ||
            dict == Dictionary.DICTIONARY_APPLICATION_DEFINED
        ) {
            return false
        }
        return true
    }

    private fun onLongClickSuggestion(wordView: TextView): Boolean {
        val index = wordView.tag as? Int
        if (index != null && index in 0 until suggestedWords.size() && !suggestedWords.isPunctuationSuggestions()) {
            val info = suggestedWords.getInfo(index)
            if (isRemovableSuggestion(info)) {
                dismissMoreSuggestionsPanel()
                showInlineRemovalBar(info.mWord)
                return true
            }
        }
        if (DebugFlags.DEBUG_ENABLED && (isShowingMoreSuggestionPanel || !showMoreSuggestions())) {
            showSourceDict(wordView)
            return true
        }
        return showMoreSuggestions()
    }

    private fun showInlineRemovalBar(word: String) {
        dismissInlineRemovalBarSilent()
        pendingRemovalWord = word

        val colors = Settings.getValues().mColors
        val compact = isCompactWidthMode()
        val density = resources.displayMetrics.density
        val isHighContrast = (colors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        val stripBg = colors.get(ColorType.STRIP_BACKGROUND)
        val labelColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(
            preferred = colors.get(ColorType.SUGGESTED_WORD),
            surfaceColor = stripBg,
        )
        val accentColor = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
        val badgeColor = colors.getToolbarIconBadgeColor()
            ?: if (isHighContrast) colors.get(ColorType.KEY_BACKGROUND) else ColorUtils.setAlphaComponent(labelColor, 28)

        val confirmBgColor = if (isHighContrast) badgeColor else ColorUtils.setAlphaComponent(accentColor, 0xFF)
        val confirmTextColor = if (isHighContrast) {
            KeyboardOverflowPanelView.resolveContrastSafeTextColor(accentColor, badgeColor)
        } else {
            KeyboardOverflowPanelView.bestBlackOrWhiteOn(confirmBgColor)
        }
        val cancelBgColor = if (isHighContrast) {
            badgeColor
        } else {
            ColorUtils.blendARGB(ColorUtils.setAlphaComponent(stripBg, 0xFF), labelColor, 0.14f)
        }
        val cancelTextColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(labelColor, cancelBgColor)

        val textSp = if (compact) 11.5f else 12.5f
        val pillPadH = (if (compact) 7 else 10).dpToPx(resources)
        val pillPadV = (if (compact) 3 else 4).dpToPx(resources)
        val pillHeight = (if (compact) 26 else 30).dpToPx(resources)
        val pillGap = (if (compact) 4 else 6).dpToPx(resources)
        val cornerRadiusPx = 13f * density

        fun makePillBg(fill: Int, strokeColor: Int, strokeDp: Float): StateListDrawable {
            val strokePx = if (strokeDp > 0f) (strokeDp * density).toInt().coerceAtLeast(1) else 0
            val pressedFill = if (ColorUtils.calculateLuminance(fill) < 0.35) {
                ColorUtils.blendARGB(fill, Color.WHITE, 0.18f)
            } else {
                ColorUtils.blendARGB(fill, Color.BLACK, 0.14f)
            }
            val normal = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(fill)
                if (strokePx > 0) setStroke(strokePx, strokeColor)
            }
            val pressed = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusPx
                setColor(pressedFill)
                if (strokePx > 0) setStroke(strokePx, strokeColor)
            }
            return StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), pressed)
                addState(intArrayOf(), normal)
            }
        }

        val bar = LinearLayout(context).apply {
            id = R.id.kb_inline_removal_bar
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL,
            )
            setPadding(2.dpToPx(resources), 0, 2.dpToPx(resources), 0)
        }

        val promptLabel = TextView(context).apply {
            id = R.id.kb_inline_removal_label
            text = context.getString(R.string.kb_remove_suggestion_prompt, word)
            setTextColor(labelColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = pillGap
            }
        }

        val confirmBtn = TextView(context).apply {
            id = R.id.kb_inline_removal_confirm_btn
            text = context.getString(R.string.kb_remove_suggestion_confirm)
            setTextColor(confirmTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(pillPadH, pillPadV, pillPadH, pillPadV)
            background = makePillBg(
                fill = confirmBgColor,
                strokeColor = if (isHighContrast) confirmTextColor else Color.TRANSPARENT,
                strokeDp = if (isHighContrast) 1.2f else 0f,
            )
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, pillHeight).apply {
                marginEnd = pillGap
            }
            setOnClickListener { btn ->
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, btn, HapticEvent.KEY_PRESS)
                dismissInlineRemovalBarSilent()
                removeSuggestionByWord(word)
            }
        }

        val cancelBtn = TextView(context).apply {
            id = R.id.kb_inline_removal_cancel_btn
            text = context.getString(R.string.kb_remove_suggestion_cancel)
            setTextColor(cancelTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(pillPadH, pillPadV, pillPadH, pillPadV)
            background = makePillBg(
                fill = cancelBgColor,
                strokeColor = if (isHighContrast) cancelTextColor else Color.TRANSPARENT,
                strokeDp = if (isHighContrast) 1f else 0f,
            )
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, pillHeight)
            setOnClickListener { btn ->
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, btn, HapticEvent.KEY_PRESS)
                dismissInlineRemovalBar()
            }
        }

        bar.addView(promptLabel)
        bar.addView(confirmBtn)
        bar.addView(cancelBtn)
        commandCenterSlot.addView(bar)
        inlineRemovalBar = bar
        updateStripZonesVisibility()
    }

    private fun showMoreSuggestions(): Boolean {
        if (suggestedWords.size() <= startIndexOfMoreSuggestions) {
            return false
        }
        if (!moreSuggestionsView.show(
                suggestedWords, startIndexOfMoreSuggestions, moreSuggestionsContainer, layoutHelper, this
            ))
            return false
        for (i in 0..<startIndexOfMoreSuggestions) {
            wordViews[i].isPressed = false
        }
        return true
    }

    private fun showSourceDict(wordView: TextView) {
        val word = wordView.text.toString()
        val index = wordView.tag as? Int ?: return
        if (index >= suggestedWords.size()) return
        val info = suggestedWords.getInfo(index)
        if (info.word != word) return

        val text = info.mSourceDict.mDictType + ":" + info.mSourceDict.mLocale
        if (isShowingMoreSuggestionPanel) {
            moreSuggestionsView.dismissPopupKeysPanel()
        }
        KeyboardSwitcher.getInstance().showToast(text, true)
    }

    private fun removeSuggestionByWord(word: String) {
        if (::listener.isInitialized) {
            listener.removeSuggestion(word)
        }
        moreSuggestionsView.dismissPopupKeysPanel()
        val suggestedWordInfos = ArrayList<SuggestedWordInfo>()
        for (i in 0..<suggestedWords.size()) {
            val info = suggestedWords.getInfo(i)
            if (!info.word.equals(word, ignoreCase = true) || info.isKindOf(SuggestedWordInfo.KIND_TYPED)) {
                suggestedWordInfos.add(info)
            }
        }
        suggestedWords.mRawSuggestions?.removeFirst { it.word.equals(word, ignoreCase = true) }

        val newSuggestedWords = SuggestedWords(
            suggestedWordInfos, suggestedWords.mRawSuggestions, suggestedWords.typedWordInfo, suggestedWords.mTypedWordValid,
            suggestedWords.mWillAutoCorrect, suggestedWords.mIsObsoleteSuggestions, suggestedWords.mInputStyle, suggestedWords.mSequenceNumber
        )
        setSuggestions(newSuggestedWords, direction != 1)
        if (this.suggestedWords.isEmpty && Settings.getValues().mAutoShowToolbar) {
            setToolbarVisibility(true)
        }
    }

    private fun clear() {
        suggestionsStrip.removeAllViews()
        if (DEBUG_SUGGESTIONS) removeAllDebugInfoViews()
        dismissMoreSuggestionsPanel()
        for (word in wordViews) {
            word.setOnTouchListener(null)
        }
    }

    private fun removeAllDebugInfoViews() {
        for (debugInfoView in debugInfoViews) {
            val parent = debugInfoView.parent
            if (parent is ViewGroup) {
                parent.removeView(debugInfoView)
            }
        }
    }

    fun updateVoiceKey() {
        val show = Settings.getValues().mShowsVoiceInputKey
        cachedToolbarVoiceView?.let { if (it.isVisible != show) it.isVisible = show }
        cachedPinnedVoiceView?.let { if (it.isVisible != show) it.isVisible = show }
    }

    private fun updateKeys() {
        updateVoiceKey()
        isExternalSuggestionVisible = false
        pinnedKeys.isVisible = false
    }

    private fun addKeyToPinnedKeys(pinnedKey: ToolbarKey) {
        val original = toolbar.findViewWithTag<ImageButton>(pinnedKey) ?: return
        val copy = ImageButton(context, null, R.attr.suggestionWordStyle)
        copy.tag = pinnedKey
        copy.scaleType = original.scaleType
        copy.contentDescription = original.contentDescription
        copy.setImageDrawable(original.drawable)
        copy.layoutParams = newRightToolbarKeyLayoutParams()
        copy.isActivated = original.isActivated
        setupKey(copy, Settings.getValues().mColors)
        pinnedKeys.addView(copy)
        if (pinnedKey == ToolbarKey.VOICE) {
            cachedPinnedVoiceView = copy
        }
    }

    private fun setupKey(view: ImageButton, colors: Colors) {
        view.setOnClickListener(this)
        view.setOnLongClickListener(this)
        applyToolbarKeyVisual(view, colors)
    }

    fun refreshBubbleToolbarIndicator() {
        val colors = Settings.getValues()?.mColors ?: return
        val parked = RhemaKeyboardBridgeRegistry.get().isFloatingBubbleParked()
        val refreshGroup: (ViewGroup) -> Unit = { group ->
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (child is ImageButton && child.tag == ToolbarKey.BUBBLE) {
                    child.isActivated = parked
                    applyToolbarKeyVisual(child, colors)
                }
            }
        }
        refreshGroup(toolbar)
        refreshGroup(pinnedKeys)
    }

    private fun applyToolbarKeyVisual(view: ImageButton, colors: Colors) {
        if (view.tag == ToolbarKey.BUBBLE) {
            val parked = RhemaKeyboardBridgeRegistry.get().isFloatingBubbleParked()
            if (isDualRowMode) {
                val baseIcon = KeyboardIconsSet.instance.getNewDrawable(ToolbarKey.BUBBLE.name, context)
                    ?: ContextCompat.getDrawable(context, R.drawable.kb_ic_bubble)?.mutate()
                val iconTint = colors.get(ColorType.TOOL_BAR_KEY)
                baseIcon?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                    iconTint,
                    BlendModeCompat.SRC_IN,
                )
                if (parked && baseIcon != null) {
                    val density = resources.displayMetrics.density
                    val dotSize = (6f * density).toInt().coerceAtLeast(4)
                    val accentDotColor = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
                    val dotDrawable = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setSize(dotSize, dotSize)
                        setColor(accentDotColor)
                    }
                    val layered = LayerDrawable(arrayOf(baseIcon, dotDrawable)).apply {
                        setLayerGravity(0, Gravity.CENTER)
                        setLayerSize(1, dotSize, dotSize)
                        setLayerGravity(1, Gravity.TOP or Gravity.END)
                    }
                    view.setImageDrawable(layered)
                } else if (baseIcon != null) {
                    view.setImageDrawable(baseIcon)
                }
                view.imageTintList = null
                view.colorFilter = null
                colors.setBackground(view, ColorType.STRIP_BACKGROUND)
                view.isActivated = parked
                return
            }
            if (parked) {
                val oneUiColors = colors as? OneUiKeyboardColors
                val isHighContrast = oneUiColors?.spec?.isHighContrast == true
                val density = resources.displayMetrics.density
                val accentColor = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
                val iconBase = colors.get(ColorType.TOOL_BAR_KEY)
                val badgeBase = colors.getToolbarIconBadgeColor() ?: colors.get(ColorType.TOOL_BAR_EXPAND_KEY_BACKGROUND)
                val normalBg = if (isHighContrast) badgeBase else ColorUtils.setAlphaComponent(accentColor, 34)
                val pressedBg = if (isHighContrast) {
                    ColorUtils.blendARGB(badgeBase, iconBase, 0.20f)
                } else {
                    ColorUtils.setAlphaComponent(accentColor, 58)
                }
                val strokeColor = if (isHighContrast) iconBase else accentColor
                val strokeWidthPx = (1.2f * density).toInt().coerceAtLeast(1)
                val iconTint = if (isHighContrast) {
                    if (ColorUtils.calculateContrast(accentColor, ColorUtils.setAlphaComponent(normalBg, 0xFF)) >= 4.5) {
                        accentColor
                    } else {
                        iconBase
                    }
                } else {
                    accentColor
                }
                val radius = 15f * density
                val normalShape = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(normalBg)
                    setStroke(strokeWidthPx, strokeColor)
                }
                val pressedShape = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(pressedBg)
                    setStroke(strokeWidthPx, strokeColor)
                }
                view.background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), pressedShape)
                    addState(intArrayOf(), normalShape)
                }
                view.imageTintList = null
                view.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                    iconTint,
                    BlendModeCompat.SRC_IN,
                )
                view.isActivated = true
                return
            }
        }
        view.colorFilter = null
        colors.setColor(view, ColorType.TOOL_BAR_KEY)
        // Clean transparent resting background with subtle rounded press highlight.
        colors.setBackground(view, ColorType.STRIP_BACKGROUND)
    }

    private fun createWritingReviewBadge(colors: Colors) {
        val parentRow = toolsPillButton.parent as? LinearLayout ?: return
        val compact = isCompactWidthMode()
        val badge = LinearLayout(context).apply {
            id = R.id.kb_ai_writing_badge
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = GONE
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                (if (compact) 26 else 28).dpToPx(resources),
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = (if (compact) 4 else 6).dpToPx(resources)
            }
            val padH = (if (compact) 6 else 8).dpToPx(resources)
            val padV = (if (compact) 2 else 3).dpToPx(resources)
            setPadding(padH, padV, padH, padV)
            setOnClickListener { view ->
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
                onWritingReviewBadgeClick?.invoke()
            }
        }
        val iconSize = (if (compact) 12 else 14).dpToPx(resources)
        val icon = ImageView(context).apply {
            id = R.id.kb_ai_writing_badge_icon
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.kb_ic_ai_polish)?.mutate())
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                marginEnd = (if (compact) 3 else 4).dpToPx(resources)
            }
        }
        val countText = TextView(context).apply {
            id = R.id.kb_ai_writing_badge_count
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 11f else 12f)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
            )
        }
        badge.addView(icon)
        badge.addView(countText)
        val insertIndex = (parentRow.indexOfChild(toolsPillButton) + 1).coerceIn(0, parentRow.childCount)
        parentRow.addView(badge, insertIndex)
        writingReviewBadgeView = badge
        writingReviewBadgeIcon = icon
        writingReviewBadgeCountView = countText
        applyWritingReviewBadgeVisual(colors)
    }

    private fun applyWritingReviewBadgeVisual(colors: Colors) {
        val badge = writingReviewBadgeView ?: return
        val icon = writingReviewBadgeIcon
        val label = writingReviewBadgeCountView
        val emerald = 0xFF10B981.toInt()
        val oneUiColors = colors as? OneUiKeyboardColors
        val isHighContrast = oneUiColors?.spec?.isHighContrast == true
        val transparencyStyle = colors.getTransparencyStyle()
        val density = resources.displayMetrics.density
        val stripBg = ColorUtils.setAlphaComponent(colors.get(ColorType.STRIP_BACKGROUND), 0xFF)
        val badgeBase = ColorUtils.setAlphaComponent(
            colors.getToolbarIconBadgeColor() ?: colors.get(ColorType.KEY_BACKGROUND),
            0xFF,
        )

        val normalBg: Int
        val pressedBg: Int
        val fgColor: Int
        val strokeColor: Int
        val strokeWidthPx: Int

        when {
            isHighContrast -> {
                normalBg = badgeBase
                fgColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(emerald, badgeBase)
                pressedBg = ColorUtils.blendARGB(badgeBase, fgColor, 0.18f)
                strokeColor = fgColor
                strokeWidthPx = (1.2f * density).toInt().coerceAtLeast(1)
            }
            transparencyStyle == KeyboardTransparencyStyle.OUTLINED -> {
                normalBg = Color.TRANSPARENT
                fgColor = KeyboardOverflowPanelView.resolveContrastSafeTextColor(emerald, stripBg)
                pressedBg = ColorUtils.setAlphaComponent(emerald, 48)
                strokeColor = fgColor
                strokeWidthPx = (1.25f * density).toInt().coerceAtLeast(1)
            }
            transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> {
                normalBg = ColorUtils.setAlphaComponent(emerald, 0xD8)
                pressedBg = ColorUtils.blendARGB(emerald, Color.BLACK, 0.14f)
                fgColor = KeyboardOverflowPanelView.bestBlackOrWhiteOn(emerald)
                strokeColor = Color.TRANSPARENT
                strokeWidthPx = 0
            }
            else -> {
                normalBg = emerald
                pressedBg = ColorUtils.blendARGB(emerald, Color.BLACK, 0.14f)
                fgColor = KeyboardOverflowPanelView.bestBlackOrWhiteOn(emerald)
                strokeColor = Color.TRANSPARENT
                strokeWidthPx = 0
            }
        }

        val radius = 14f * density
        val normalShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(normalBg)
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
        }
        val pressedShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pressedBg)
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
        }
        badge.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedShape)
            addState(intArrayOf(), normalShape)
        }
        icon?.let { iv ->
            val drawable = ContextCompat.getDrawable(context, R.drawable.kb_ic_ai_polish)?.mutate()
            drawable?.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                fgColor,
                BlendModeCompat.SRC_IN,
            )
            iv.setImageDrawable(drawable)
        }
        label?.setTextColor(fgColor)
    }

    private fun applyToolsPillVisual(open: Boolean, colors: Colors, animate: Boolean = false) {
        if (isDualRowMode) {
            val iconRes = if (open) R.drawable.kb_ic_close else R.drawable.kb_ic_more_horiz
            val drawable = ContextCompat.getDrawable(context, iconRes)?.mutate()
            toolsPillButton.tag = iconRes
            toolsPillButton.contentDescription = context.getString(
                if (open) R.string.kb_overflow_close else R.string.kb_tools_pill_desc,
            )
            val iconTint = colors.get(ColorType.TOOL_BAR_KEY)
            colors.setBackground(toolsPillButton, ColorType.STRIP_BACKGROUND)
            toolsPillButton.imageTintList = null
            toolsPillButton.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                iconTint,
                BlendModeCompat.SRC_IN,
            )
            toolsPillButton.animate().cancel()
            if (animate && KeyboardMotionUtil.areAnimationsEnabled(context)) {
                toolsPillButton.setImageDrawable(drawable)
                toolsPillButton.alpha = 0.25f
                toolsPillButton.rotation = if (open) -45f else 45f
                toolsPillButton.animate()
                    .alpha(1f)
                    .rotation(0f)
                    .setDuration(KeyboardMotionUtil.DURATION_ICON_MORPH_MS)
                    .setInterpolator(KeyboardMotionUtil.ENTER_INTERPOLATOR)
                    .start()
            } else {
                toolsPillButton.setImageDrawable(drawable)
                toolsPillButton.alpha = 1f
                toolsPillButton.rotation = 0f
            }
            return
        }

        // Single-Row One UI mode: Always keep the 4-square grid icon visible when Tools drawer opens (never swap to X).
        val drawable = ContextCompat.getDrawable(context, R.drawable.kb_ic_tools_grid)?.mutate()
        toolsPillButton.tag = R.drawable.kb_ic_tools_grid
        toolsPillButton.setImageDrawable(drawable)
        toolsPillButton.alpha = 1f
        toolsPillButton.rotation = 0f
        toolsPillButton.contentDescription = context.getString(
            if (open) R.string.kb_overflow_close else R.string.kb_tools_pill_desc,
        )

        val oneUiColors = colors as? OneUiKeyboardColors
        val isHighContrast = oneUiColors?.spec?.isHighContrast == true
        val transparencyStyle = colors.getTransparencyStyle()
        val effectiveGlassAlpha = oneUiColors?.effectiveSurfaceGlassAlphaPercent ?: 100
        val density = resources.displayMetrics.density
        val accentColor = colors.get(ColorType.TOOL_BAR_KEY_ENABLED_BACKGROUND)
        val iconBase = colors.get(ColorType.TOOL_BAR_KEY)
        val badgeBase = colors.getToolbarIconBadgeColor() ?: colors.get(ColorType.TOOL_BAR_EXPAND_KEY_BACKGROUND)

        val normalBg: Int
        val pressedBg: Int
        val strokeColor: Int
        val strokeWidthPx: Int
        val iconTint: Int

        when (transparencyStyle) {
            KeyboardTransparencyStyle.OUTLINED -> {
                val wireframeColor = oneUiColors?.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL) ?: iconBase
                normalBg = Color.TRANSPARENT
                pressedBg = ColorUtils.setAlphaComponent(accentColor, 58)
                strokeColor = if (open) accentColor else wireframeColor
                strokeWidthPx = (1.25f * density).toInt().coerceAtLeast(1)
                iconTint = if (open && !isHighContrast) accentColor else iconBase
            }
            KeyboardTransparencyStyle.MINIMAL -> {
                normalBg = Color.TRANSPARENT
                pressedBg = ColorUtils.setAlphaComponent(accentColor, 56)
                strokeColor = if (open) accentColor else Color.TRANSPARENT
                strokeWidthPx = if (open) (1.25f * density).toInt().coerceAtLeast(1) else 0
                iconTint = if (open && !isHighContrast) accentColor else iconBase
            }
            KeyboardTransparencyStyle.FROSTED -> {
                if (open) {
                    normalBg = when {
                        isHighContrast -> badgeBase
                        effectiveGlassAlpha <= 0 -> Color.TRANSPARENT
                        effectiveGlassAlpha < 98 -> ColorUtils.setAlphaComponent(iconBase, ((34f * effectiveGlassAlpha) / 100f).toInt().coerceIn(8, 34))
                        else -> ColorUtils.setAlphaComponent(iconBase, 34)
                    }
                    pressedBg = if (isHighContrast) {
                        ColorUtils.blendARGB(badgeBase, iconBase, 0.20f)
                    } else {
                        ColorUtils.setAlphaComponent(iconBase, 58)
                    }
                    strokeColor = if (isHighContrast) iconBase else accentColor
                    strokeWidthPx = (1.2f * density).toInt().coerceAtLeast(1)
                    iconTint = if (isHighContrast) {
                        if (ColorUtils.calculateContrast(accentColor, ColorUtils.setAlphaComponent(normalBg, 0xFF)) >= 4.5) {
                            accentColor
                        } else {
                            iconBase
                        }
                    } else {
                        accentColor
                    }
                } else {
                    normalBg = when {
                        isHighContrast -> badgeBase
                        effectiveGlassAlpha <= 0 -> Color.TRANSPARENT
                        effectiveGlassAlpha < 98 -> ColorUtils.setAlphaComponent(iconBase, ((24f * effectiveGlassAlpha) / 100f).toInt().coerceIn(4, 24))
                        else -> ColorUtils.setAlphaComponent(iconBase, 24)
                    }
                    pressedBg = if (isHighContrast) {
                        ColorUtils.blendARGB(badgeBase, iconBase, 0.2f)
                    } else {
                        ColorUtils.setAlphaComponent(iconBase, 48)
                    }
                    strokeColor = iconBase
                    strokeWidthPx = if (isHighContrast) 1.dpToPx(resources).coerceAtLeast(1) else 0
                    iconTint = iconBase
                }
            }
        }

        val radius = 15f * density
        val normalShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(normalBg)
            if (strokeWidthPx > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
        val pressedShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pressedBg)
            if (strokeWidthPx > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
        toolsPillButton.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressedShape)
            addState(intArrayOf(), normalShape)
        }
        toolsPillButton.imageTintList = null
        toolsPillButton.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
            iconTint,
            BlendModeCompat.SRC_IN,
        )
    }

    companion object {
        @JvmField
        var DEBUG_SUGGESTIONS = false
        private const val DEBUG_INFO_TEXT_SIZE_IN_DIP = 6.5f
        private const val DRAG_HOLD_TIMEOUT_MS = 350L
        private val TAG = SuggestionStripView::class.java.simpleName
    }
}
