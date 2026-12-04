// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import com.yeshua.rhemacadence.keyboard.KeyboardMotionUtil
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridge
import com.yeshua.rhemacadence.keyboard.RhemaKeyboardBridgeRegistry
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardActionListener
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.internal.KeyDrawParams
import helium314.keyboard.keyboard.internal.KeyVisualAttributes
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import kotlin.math.roundToInt

@SuppressLint("CustomViewStyleable")
class ClipboardHistoryView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet?,
    defStyle: Int = R.attr.clipboardHistoryViewStyle,
) : LinearLayout(context, attrs, defStyle),
    ClipboardDao.Listener,
    OnKeyEventListener,
    SharedPreferences.OnSharedPreferenceChangeListener {

    private val clipboardLayoutParams = ClipboardLayoutParams(context)
    private val pinIconId: Int
    private val keyBackgroundId: Int

    private lateinit var clipboardRecyclerView: ClipboardHistoryRecyclerView
    private lateinit var placeholderView: TextView
    private var undoBar: LinearLayout? = null
    private var undoLabel: TextView? = null
    private var undoBtn: TextView? = null
    internal lateinit var clipboardAdapter: ClipboardAdapter

    private val undoHandler = Handler(Looper.getMainLooper())
    private var pendingUndoEntry: ClipboardHistoryEntry? = null
    private val undoTimeoutRunnable = Runnable {
        dismissUndoBar(finalizePending = true)
    }

    private var pinModeButton: ImageButton? = null
    private var trashModeButton: ImageButton? = null
    private var isShowingDeleteConfirmation = false

    lateinit var keyboardActionListener: KeyboardActionListener
    private lateinit var clipboardHistoryManager: ClipboardHistoryManager

    init {
        val clipboardViewAttr = context.obtainStyledAttributes(
            attrs,
            R.styleable.ClipboardHistoryView,
            defStyle,
            R.style.ClipboardHistoryView,
        )
        pinIconId = clipboardViewAttr.getResourceId(R.styleable.ClipboardHistoryView_iconPinnedClip, 0)
        clipboardViewAttr.recycle()
        @SuppressLint("UseKtx")
        val keyboardViewAttr = context.obtainStyledAttributes(attrs, R.styleable.KeyboardView, defStyle, R.style.KeyboardView)
        keyBackgroundId = keyboardViewAttr.getResourceId(R.styleable.KeyboardView_keyBackground, 0)
        keyboardViewAttr.recycle()
        fitsSystemWindows = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val res = context.resources
        val width = ResourceUtils.getKeyboardWidth(context, Settings.getValues()) + paddingLeft + paddingRight
        val height = ResourceUtils.getSecondaryKeyboardHeight(res, Settings.getValues()) + paddingTop + paddingBottom
        setMeasuredDimension(width, height)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initialize() {
        if (this::clipboardAdapter.isInitialized) return
        clipboardAdapter = ClipboardAdapter(clipboardLayoutParams, this).apply {
            itemBackgroundId = keyBackgroundId
            pinnedIconResId = pinIconId
            onSelectionChanged = {
                populateClipboardHeader()
            }
        }
        placeholderView = findViewById(R.id.clipboard_empty_view)
        undoBar = findViewById(R.id.kb_clipboard_undo_bar)
        undoLabel = findViewById(R.id.kb_clipboard_undo_label)
        undoBtn = findViewById(R.id.kb_clipboard_undo_btn)
        undoBtn?.setOnClickListener { btn ->
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, btn, HapticEvent.KEY_PRESS)
            restorePendingDeletedEntry()
        }
        clipboardRecyclerView = findViewById<ClipboardHistoryRecyclerView>(R.id.clipboard_list).apply {
            val colCount = resources.getInteger(R.integer.config_clipboard_keyboard_col_count)
            layoutManager = StaggeredGridLayoutManager(colCount, StaggeredGridLayoutManager.VERTICAL)
            @Suppress("deprecation")
            persistentDrawingCache = PERSISTENT_NO_CACHE
            clipboardLayoutParams.setListProperties(this)
            placeholderView = this@ClipboardHistoryView.placeholderView
            onEntrySwipedForDelete = { pos ->
                handleEntrySwipedForDelete(pos)
            }
        }
        styleUndoBar()
        populateClipboardHeader()
    }

    private fun populateClipboardHeader() {
        val clipboardStrip = KeyboardSwitcher.getInstance().clipboardStrip ?: return
        val colors = Settings.getValues().mColors
        val density = context.resources.displayMetrics.density
        val btnSize = (36f * density).roundToInt()
        val btnPad = (7f * density).roundToInt()
        val iconTint = colors.get(ColorType.TOOL_BAR_KEY)
        val titleColor = colors.get(ColorType.KEY_TEXT)

        clipboardStrip.removeAllViews()
        if (colors.isGlassTransparencyActive() || colors.getTransparencyStyle() != KeyboardTransparencyStyle.FROSTED) {
            clipboardStrip.setBackgroundColor(Color.TRANSPARENT)
        } else {
            colors.setBackground(clipboardStrip, ColorType.STRIP_BACKGROUND)
        }
        clipboardStrip.gravity = Gravity.CENTER_VERTICAL
        clipboardStrip.setPadding((6f * density).roundToInt(), 0, (6f * density).roundToInt(), 0)

        if (clipboardAdapter.isDeleteMode) {
            clipboardAdapter.pruneSelection()
            pinModeButton = null
            trashModeButton = null
            if (isShowingDeleteConfirmation && clipboardAdapter.selectedIds.isNotEmpty()) {
                populateInlineDeleteConfirmHeader(clipboardStrip, titleColor, density)
            } else {
                isShowingDeleteConfirmation = false
                populateMultiSelectDeleteHeader(clipboardStrip, iconTint, titleColor, btnSize, btnPad, density)
            }
            return
        }

        isShowingDeleteConfirmation = false
        val backBtn = createHeaderButton(
            resId = R.drawable.kb_ic_chevron_left,
            tint = iconTint,
            desc = context.getString(R.string.kb_emoji_back_to_keyboard_desc),
            sizePx = btnSize,
            padPx = btnPad,
        ).apply {
            id = R.id.kb_clipboard_back_btn
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.ALPHA, it, HapticEvent.KEY_PRESS)
                if (::keyboardActionListener.isInitialized) {
                    keyboardActionListener.onCodeInput(KeyCode.ALPHA, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
                }
            }
        }
        clipboardStrip.addView(backBtn)

        val titleView = TextView(context).apply {
            text = context.getString(R.string.kb_clipboard_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(titleColor)
            if (colors.needsAdaptiveContrastShadow()) {
                val isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(titleColor, 0xFF)) >= 0.45
                setShadowLayer(2.5f * density, 0f, 0.8f * density, if (isLight) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
            }
            KeyboardTypeface.applyToTextView(this)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = (4f * density).roundToInt()
            }
        }
        clipboardStrip.addView(titleView)

        val spacer = View(context).apply {
            layoutParams = LayoutParams(0, 0, 1f)
        }
        clipboardStrip.addView(spacer)

        val manageBtn = TextView(context).apply {
            id = R.id.kb_clipboard_manage_btn
            text = context.getString(R.string.kb_clipboard_manage)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(titleColor)
            KeyboardTypeface.applyToTextView(this)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding((10f * density).roundToInt(), (4f * density).roundToInt(), (10f * density).roundToInt(), (4f * density).roundToInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(ColorUtils.setAlphaComponent(titleColor, 22))
            }
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (4f * density).roundToInt()
            }
            setOnClickListener { btn ->
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, btn, HapticEvent.KEY_PRESS)
                runCatching {
                    RhemaKeyboardBridgeRegistry.get()
                        .onOpenKeyboardSettingsPage(RhemaKeyboardBridge.SETTINGS_PAGE_CLIPBOARD)
                }
            }
        }
        clipboardStrip.addView(manageBtn)

        val pinBtn = createHeaderButton(
            resId = R.drawable.kb_ic_pin,
            tint = iconTint,
            desc = context.getString(R.string.kb_clipboard_pin_desc),
            sizePx = btnSize,
            padPx = btnPad,
        ).apply {
            id = R.id.kb_clipboard_pin_mode_btn
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                clipboardAdapter.isPinEditMode = !clipboardAdapter.isPinEditMode
                isShowingDeleteConfirmation = false
                populateClipboardHeader()
                clipboardAdapter.notifyDataSetChanged()
            }
        }
        pinModeButton = pinBtn
        clipboardStrip.addView(pinBtn)

        val trashBtn = createHeaderButton(
            resId = R.drawable.kb_ic_trash,
            tint = iconTint,
            desc = context.getString(R.string.kb_clipboard_trash_desc),
            sizePx = btnSize,
            padPx = btnPad,
        ).apply {
            id = R.id.kb_clipboard_trash_btn
            (layoutParams as LayoutParams).marginStart = (2f * density).roundToInt()
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                clipboardAdapter.isDeleteMode = true
                isShowingDeleteConfirmation = false
                populateClipboardHeader()
                clipboardAdapter.notifyDataSetChanged()
            }
            setOnLongClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_LONG_PRESS)
                if (::clipboardHistoryManager.isInitialized) {
                    clipboardHistoryManager.clearHistory()
                    clipboardAdapter.notifyDataSetChanged()
                }
                true
            }
        }
        trashModeButton = trashBtn
        clipboardStrip.addView(trashBtn)

        refreshHeaderModeStyles()
    }

    private fun populateMultiSelectDeleteHeader(
        clipboardStrip: LinearLayout,
        iconTint: Int,
        titleColor: Int,
        btnSize: Int,
        btnPad: Int,
        density: Float,
    ) {
        val unpinnedCount = clipboardAdapter.getUnpinnedIds().size
        val selectedCount = clipboardAdapter.selectedIds.size
        val allSelected = clipboardAdapter.areAllUnpinnedSelected()

        val exitBtn = createHeaderButton(
            resId = R.drawable.kb_ic_chevron_left,
            tint = iconTint,
            desc = context.getString(R.string.kb_clipboard_cancel),
            sizePx = btnSize,
            padPx = btnPad,
        ).apply {
            id = R.id.kb_clipboard_back_btn
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                isShowingDeleteConfirmation = false
                clipboardAdapter.isDeleteMode = false
                populateClipboardHeader()
                clipboardAdapter.notifyDataSetChanged()
            }
        }
        clipboardStrip.addView(exitBtn)

        val allContainer = LinearLayout(context).apply {
            id = R.id.kb_clipboard_delete_all_btn
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isEnabled = unpinnedCount > 0
            isClickable = unpinnedCount > 0
            isFocusable = unpinnedCount > 0
            alpha = if (unpinnedCount > 0) 1.0f else 0.4f
            setPadding((6f * density).roundToInt(), (4f * density).roundToInt(), (10f * density).roundToInt(), (4f * density).roundToInt())
            setOnClickListener {
                if (unpinnedCount <= 0) return@setOnClickListener
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                clipboardAdapter.toggleSelectAllUnpinned()
            }
        }
        val allCircleSize = (18f * density).roundToInt()
        val allIcon = ImageView(context).apply {
            id = R.id.kb_clipboard_delete_all_icon
            layoutParams = LayoutParams(allCircleSize, allCircleSize).apply {
                marginEnd = (6f * density).roundToInt()
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (2.5f * density).roundToInt()
            setPadding(pad, pad, pad, pad)
            ClipboardAdapter.bindSelectCircle(this, selected = allSelected, itemTextColor = titleColor)
        }
        val allLabel = TextView(context).apply {
            text = context.getString(R.string.kb_clipboard_select_all)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(titleColor)
            KeyboardTypeface.applyToTextView(this)
        }
        allContainer.addView(allIcon)
        allContainer.addView(allLabel)
        clipboardStrip.addView(allContainer)

        clipboardStrip.addView(View(context).apply {
            layoutParams = LayoutParams(0, 0, 1f)
        })

        val canDelete = selectedCount > 0
        val deleteBtn = TextView(context).apply {
            id = R.id.kb_clipboard_delete_action_btn
            text = if (canDelete) {
                "$selectedCount ${context.getString(R.string.kb_clipboard_delete_action)}"
            } else {
                context.getString(R.string.kb_clipboard_delete_action)
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(if (canDelete) Color.WHITE else ColorUtils.setAlphaComponent(titleColor, 140))
            KeyboardTypeface.applyToTextView(this)
            gravity = Gravity.CENTER
            isEnabled = canDelete
            isClickable = canDelete
            isFocusable = canDelete
            alpha = if (canDelete) 1.0f else 0.45f
            setPadding((12f * density).roundToInt(), (5f * density).roundToInt(), (12f * density).roundToInt(), (5f * density).roundToInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(if (canDelete) 0xFFEF4444.toInt() else ColorUtils.setAlphaComponent(titleColor, 28))
            }
            setOnClickListener {
                if (clipboardAdapter.selectedIds.isEmpty()) return@setOnClickListener
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                isShowingDeleteConfirmation = true
                populateClipboardHeader()
            }
        }
        clipboardStrip.addView(deleteBtn)
    }

    private fun populateInlineDeleteConfirmHeader(
        clipboardStrip: LinearLayout,
        titleColor: Int,
        density: Float,
    ) {
        val count = clipboardAdapter.selectedIds.size
        val prompt = TextView(context).apply {
            id = R.id.kb_clipboard_confirm_label
            text = if (count == 1) {
                context.getString(R.string.kb_clipboard_delete_confirm_one)
            } else {
                context.getString(R.string.kb_clipboard_delete_confirm_many, count)
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(titleColor)
            KeyboardTypeface.applyToTextView(this)
            layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }
        clipboardStrip.addView(prompt)

        val cancelPill = TextView(context).apply {
            id = R.id.kb_clipboard_confirm_cancel_btn
            text = context.getString(R.string.kb_clipboard_cancel)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(titleColor)
            KeyboardTypeface.applyToTextView(this)
            gravity = Gravity.CENTER
            setPadding((12f * density).roundToInt(), (5f * density).roundToInt(), (12f * density).roundToInt(), (5f * density).roundToInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(ColorUtils.setAlphaComponent(titleColor, 28))
            }
            layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (6f * density).roundToInt()
            }
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                isShowingDeleteConfirmation = false
                populateClipboardHeader()
            }
        }
        clipboardStrip.addView(cancelPill)

        val confirmDeletePill = TextView(context).apply {
            id = R.id.kb_clipboard_confirm_delete_btn
            text = context.getString(R.string.kb_clipboard_delete_action)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.WHITE)
            KeyboardTypeface.applyToTextView(this)
            gravity = Gravity.CENTER
            setPadding((12f * density).roundToInt(), (5f * density).roundToInt(), (12f * density).roundToInt(), (5f * density).roundToInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(0xFFEF4444.toInt())
            }
            setOnClickListener {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
                val idsToDelete = clipboardAdapter.selectedIds.toSet()
                if (::clipboardHistoryManager.isInitialized && idsToDelete.isNotEmpty()) {
                    clipboardHistoryManager.removeEntriesByIds(idsToDelete)
                }
                isShowingDeleteConfirmation = false
                clipboardAdapter.isDeleteMode = false
                populateClipboardHeader()
                clipboardAdapter.notifyDataSetChanged()
            }
        }
        clipboardStrip.addView(confirmDeletePill)
    }

    private fun createHeaderButton(
        resId: Int,
        tint: Int,
        desc: String,
        sizePx: Int,
        padPx: Int,
    ): ImageButton = ImageButton(context, null, 0).apply {
        layoutParams = LayoutParams(sizePx, sizePx)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(padPx, padPx, padPx, padPx)
        setBackgroundColor(Color.TRANSPARENT)
        contentDescription = desc
        ContextCompat.getDrawable(context, resId)?.mutate()?.let { d ->
            d.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(tint, BlendModeCompat.SRC_IN)
            setImageDrawable(d)
        }
    }

    private fun refreshHeaderModeStyles() {
        val colors = Settings.getValues().mColors
        val density = context.resources.displayMetrics.density
        val idleTint = colors.get(ColorType.TOOL_BAR_KEY)
        val accent = colors.get(ColorType.EMOJI_CATEGORY_SELECTED)
        val isHc = (colors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        styleModeButton(pinModeButton, clipboardAdapter.isPinEditMode, idleTint, accent, isHc, density)
        styleModeButton(trashModeButton, clipboardAdapter.isDeleteMode, idleTint, 0xFFEF4444.toInt(), isHc, density)
    }

    private fun styleModeButton(
        btn: ImageButton?,
        active: Boolean,
        idleTint: Int,
        activeTint: Int,
        isHighContrast: Boolean,
        density: Float,
    ) {
        if (btn == null) return
        val tint = if (active) activeTint else idleTint
        btn.drawable?.mutate()?.let { d ->
            d.colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(tint, BlendModeCompat.SRC_IN)
        }
        if (active) {
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                if (isHighContrast) {
                    setColor(Color.TRANSPARENT)
                    setStroke((1.5f * density).roundToInt().coerceAtLeast(1), activeTint)
                } else {
                    setColor(ColorUtils.setAlphaComponent(activeTint, 36))
                }
            }
        } else {
            btn.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    private fun setupClipKey(params: KeyDrawParams) {
        clipboardAdapter.apply {
            itemBackgroundId = keyBackgroundId
            itemTypeFace = params.mTypeface
            itemTextColor = params.mTextColor
            itemTextSize = params.mLabelSize.toFloat()
        }
    }

    fun setHardwareAcceleratedDrawingEnabled(enabled: Boolean) {
        if (!enabled) return
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun startClipboardHistory(
        historyManager: ClipboardHistoryManager,
        keyVisualAttr: KeyVisualAttributes?,
        editorInfo: EditorInfo,
        keyboardActionListener: KeyboardActionListener,
    ) {
        this.keyboardActionListener = keyboardActionListener
        clipboardHistoryManager = historyManager
        initialize()
        isShowingDeleteConfirmation = false
        clipboardAdapter.isPinEditMode = false
        clipboardAdapter.isDeleteMode = false
        dismissUndoBarImmediate(finalizePending = true)
        historyManager.prepareClipboardHistory()
        historyManager.setHistoryChangeListener(this)
        clipboardAdapter.clipboardHistoryManager = historyManager

        val params = KeyDrawParams()
        params.updateParams(clipboardLayoutParams.bottomRowKeyboardHeight, keyVisualAttr)
        val settings = Settings.getInstance()
        KeyboardTypeface.customTypeface()?.let { params.mTypeface = it }
        setupClipKey(params)
        populateClipboardHeader()

        placeholderView.apply {
            text = context.getString(R.string.kb_clipboard_empty)
            KeyboardTypeface.applyToTextView(this)
            val emptyColor = ColorUtils.setAlphaComponent(params.mTextColor, 170)
            setTextColor(emptyColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            val colors = Settings.getValues().mColors
            if (colors.needsAdaptiveContrastShadow()) {
                val density = context.resources.displayMetrics.density
                val isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(params.mTextColor, 0xFF)) >= 0.45
                setShadowLayer(2.5f * density, 0f, 0.8f * density, if (isLight) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
            } else {
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }
        clipboardRecyclerView.apply {
            adapter = clipboardAdapter
            val keyboardWidth = ResourceUtils.getKeyboardWidth(context, settings.current)
            layoutParams.width = keyboardWidth
            ClipboardLayoutParams(context).setListProperties(this)

            val keyboardAttr = context.obtainStyledAttributes(
                null,
                R.styleable.Keyboard,
                R.attr.keyboardStyle,
                R.style.Keyboard,
            )
            val leftPadding = (keyboardAttr.getFraction(
                R.styleable.Keyboard_keyboardLeftPadding,
                keyboardWidth,
                keyboardWidth,
                0f,
            ) * settings.current.mSidePaddingScale).toInt()
            val rightPadding = (keyboardAttr.getFraction(
                R.styleable.Keyboard_keyboardRightPadding,
                keyboardWidth,
                keyboardWidth,
                0f,
            ) * settings.current.mSidePaddingScale).toInt()
            keyboardAttr.recycle()
            setPadding(leftPadding, paddingTop, rightPadding, paddingBottom)
        }
    }

    fun refreshThemeColors() {
        if (!this::clipboardAdapter.isInitialized) return
        val sv = Settings.getValues() ?: return
        val colors = sv.mColors ?: return
        populateClipboardHeader()
        styleUndoBar()
        val textColor = colors.get(ColorType.KEY_TEXT)
        clipboardAdapter.itemTextColor = textColor
        placeholderView.setTextColor(ColorUtils.setAlphaComponent(textColor, 170))
        if (colors.needsAdaptiveContrastShadow()) {
            val density = context.resources.displayMetrics.density
            val isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(textColor, 0xFF)) >= 0.45
            placeholderView.setShadowLayer(2.5f * density, 0f, 0.8f * density, if (isLight) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
        } else {
            placeholderView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        clipboardAdapter.notifyDataSetChanged()
    }

    fun stopClipboardHistory() {
        if (!this::clipboardAdapter.isInitialized) return
        dismissUndoBarImmediate(finalizePending = true)
        isShowingDeleteConfirmation = false
        clipboardAdapter.isPinEditMode = false
        clipboardAdapter.isDeleteMode = false
        clipboardRecyclerView.adapter = null
        clipboardHistoryManager.setHistoryChangeListener(null)
        clipboardAdapter.clipboardHistoryManager = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        dismissUndoBarImmediate(finalizePending = true)
    }

    private fun handleEntrySwipedForDelete(position: Int) {
        if (!::clipboardHistoryManager.isInitialized) return
        pendingUndoEntry?.let { prior ->
            clipboardHistoryManager.finalizeDeletedEntry(prior)
        }
        pendingUndoEntry = null
        undoHandler.removeCallbacks(undoTimeoutRunnable)

        val removed = clipboardHistoryManager.removeEntryForUndo(position)
        clipboardAdapter.notifyDataSetChanged()
        if (removed == null) return

        pendingUndoEntry = removed
        showUndoBar()
        undoHandler.postDelayed(undoTimeoutRunnable, UNDO_TIMEOUT_MS)
    }

    private fun restorePendingDeletedEntry() {
        val pending = pendingUndoEntry ?: return
        pendingUndoEntry = null
        undoHandler.removeCallbacks(undoTimeoutRunnable)
        if (::clipboardHistoryManager.isInitialized) {
            clipboardHistoryManager.restoreDeletedEntry(pending)
        }
        clipboardAdapter.notifyDataSetChanged()
        hideUndoBar()
    }

    private fun styleUndoBar() {
        val bar = undoBar ?: return
        val colors = Settings.getValues()?.mColors ?: return
        val density = context.resources.displayMetrics.density
        val surface = colors.get(ColorType.KEY_BACKGROUND)
        val opaqueSurface = if (Color.alpha(surface) == 0) 0xFF1E2026.toInt() else ColorUtils.setAlphaComponent(surface, 245)
        val textColor = colors.get(ColorType.KEY_TEXT)
        val accent = colors.get(ColorType.CLIPBOARD_PIN)
        bar.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(opaqueSurface)
            setStroke((1f * density).roundToInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(textColor, 48))
        }
        undoLabel?.setTextColor(textColor)
        undoLabel?.let { KeyboardTypeface.applyToTextView(it) }
        undoBtn?.setTextColor(accent)
        undoBtn?.let { KeyboardTypeface.applyToTextView(it) }
    }

    private fun showUndoBar() {
        val bar = undoBar ?: return
        styleUndoBar()
        bar.animate().cancel()
        bar.visibility = View.VISIBLE
        if (KeyboardMotionUtil.areAnimationsEnabled(context)) {
            bar.alpha = 0f
            bar.animate()
                .alpha(1f)
                .setDuration(KeyboardMotionUtil.DURATION_UNDO_FADE_MS)
                .setInterpolator(KeyboardMotionUtil.EXIT_INTERPOLATOR)
                .start()
        } else {
            bar.alpha = 1f
        }
    }

    private fun hideUndoBar() {
        val bar = undoBar ?: return
        bar.animate().cancel()
        if (bar.visibility != View.VISIBLE) return
        if (KeyboardMotionUtil.areAnimationsEnabled(context)) {
            bar.animate()
                .alpha(0f)
                .setDuration(KeyboardMotionUtil.DURATION_UNDO_FADE_MS)
                .setInterpolator(KeyboardMotionUtil.EXIT_INTERPOLATOR)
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

    private fun dismissUndoBar(finalizePending: Boolean) {
        undoHandler.removeCallbacks(undoTimeoutRunnable)
        val pending = pendingUndoEntry
        pendingUndoEntry = null
        if (finalizePending && pending != null && ::clipboardHistoryManager.isInitialized) {
            clipboardHistoryManager.finalizeDeletedEntry(pending)
        }
        hideUndoBar()
    }

    private fun dismissUndoBarImmediate(finalizePending: Boolean) {
        undoHandler.removeCallbacks(undoTimeoutRunnable)
        val pending = pendingUndoEntry
        pendingUndoEntry = null
        if (finalizePending && pending != null && ::clipboardHistoryManager.isInitialized) {
            clipboardHistoryManager.finalizeDeletedEntry(pending)
        }
        undoBar?.let { bar ->
            bar.animate().cancel()
            bar.visibility = View.GONE
            bar.alpha = 1f
        }
    }

    companion object {
        const val UNDO_TIMEOUT_MS = 5_000L
    }

    override fun onKeyDown(clipId: Long) {
        if (::keyboardActionListener.isInitialized) {
            keyboardActionListener.onPressKey(KeyCode.NOT_SPECIFIED, 0, 1, HapticEvent.KEY_PRESS)
        }
    }

    override fun onKeyUp(clipId: Long) {
        val clipContent = clipboardHistoryManager.getHistoryEntryContent(clipId)
        if (clipContent?.filename != null) keyboardActionListener.onContent(clipContent.getContentInfo(context))
        else keyboardActionListener.onTextInput(clipContent?.text)
        keyboardActionListener.onReleaseKey(KeyCode.NOT_SPECIFIED, false)
        if (Settings.getValues().mAlphaAfterClipHistoryEntry) {
            keyboardActionListener.onCodeInput(KeyCode.ALPHA, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
        }
    }

    override fun onClipInserted(position: Int) {
        clipboardAdapter.notifyItemInserted(position)
        clipboardRecyclerView.smoothScrollToPosition(position)
    }

    override fun onClipsRemoved(position: Int, count: Int) {
        clipboardAdapter.notifyItemRangeRemoved(position, count)
    }

    override fun onClipMoved(oldPosition: Int, newPosition: Int) {
        clipboardAdapter.notifyItemMoved(oldPosition, newPosition)
        clipboardAdapter.notifyItemChanged(newPosition)
        if (newPosition < oldPosition) clipboardRecyclerView.smoothScrollToPosition(newPosition)
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (::clipboardHistoryManager.isInitialized && key == Settings.PREF_CLIPBOARD_HISTORY_PINNED_FIRST) {
            Settings.getInstance().onSharedPreferenceChanged(prefs, key)
            clipboardHistoryManager.sortHistoryEntries()
            clipboardAdapter.notifyDataSetChanged()
        }
    }
}
