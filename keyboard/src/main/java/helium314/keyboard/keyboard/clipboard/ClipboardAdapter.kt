// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.yeshua.rhemacadence.keyboard.KeyboardMotionUtil
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.ClipboardHistoryEntry
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.settings.Settings
import kotlin.math.roundToInt

class ClipboardAdapter(
    val clipboardLayoutParams: ClipboardLayoutParams,
    val keyEventListener: OnKeyEventListener,
) : RecyclerView.Adapter<ClipboardAdapter.ViewHolder>() {

    var clipboardHistoryManager: ClipboardHistoryManager? = null

    var pinnedIconResId = 0
    var itemBackgroundId = 0
    var itemTypeFace: Typeface? = null
    var itemTextColor = 0
    var itemTextSize = 0f

    val selectedIds: MutableSet<Long> = linkedSetOf()
    var onSelectionChanged: (() -> Unit)? = null
    var onUndoClicked: (() -> Unit)? = null

    var pendingUndoPosition: Int = -1
    var pendingUndoEntry: ClipboardHistoryEntry? = null
    private var animateNextUndoBind: Boolean = false

    fun hasPendingUndoSlot(): Boolean = pendingUndoEntry != null && pendingUndoPosition >= 0

    fun isUndoSlotPosition(adapterPosition: Int): Boolean =
        hasPendingUndoSlot() && adapterPosition == pendingUndoPosition

    fun toManagerPosition(adapterPosition: Int): Int {
        if (!hasPendingUndoSlot()) return adapterPosition
        return when {
            adapterPosition < pendingUndoPosition -> adapterPosition
            adapterPosition > pendingUndoPosition -> adapterPosition - 1
            else -> -1
        }
    }

    fun setPendingUndoSlot(position: Int, entry: ClipboardHistoryEntry?) {
        pendingUndoPosition = if (entry != null) position.coerceAtLeast(0) else -1
        pendingUndoEntry = entry
        animateNextUndoBind = entry != null
    }

    fun clearPendingUndoSlot() {
        pendingUndoPosition = -1
        pendingUndoEntry = null
        animateNextUndoBind = false
    }

    var isPinEditMode = false
        set(value) {
            field = value
            if (value) {
                isDeleteMode = false
                selectedIds.clear()
            }
        }

    var isDeleteMode = false
        set(value) {
            field = value
            if (value) {
                isPinEditMode = false
                selectedIds.clear()
            } else {
                selectedIds.clear()
            }
        }

    fun getUnpinnedIds(): List<Long> {
        val manager = clipboardHistoryManager ?: return emptyList()
        val count = manager.getHistorySize()
        val ids = ArrayList<Long>(count)
        for (i in 0 until count) {
            val entry = manager.getHistoryEntry(i)
            if (entry != null && !entry.isPinned) {
                ids.add(entry.id)
            }
        }
        return ids
    }

    fun areAllUnpinnedSelected(): Boolean {
        val unpinned = getUnpinnedIds()
        return unpinned.isNotEmpty() && selectedIds.containsAll(unpinned)
    }

    fun toggleSelection(id: Long) {
        val entry = clipboardHistoryManager?.getHistoryEntryContent(id) ?: return
        if (entry.isPinned) return
        if (!selectedIds.add(id)) {
            selectedIds.remove(id)
        }
        onSelectionChanged?.invoke()
        notifyDataSetChanged()
    }

    fun toggleSelectAllUnpinned() {
        val unpinned = getUnpinnedIds()
        if (unpinned.isEmpty()) {
            selectedIds.clear()
        } else if (selectedIds.containsAll(unpinned)) {
            selectedIds.clear()
        } else {
            selectedIds.clear()
            selectedIds.addAll(unpinned)
        }
        onSelectionChanged?.invoke()
        notifyDataSetChanged()
    }

    fun pruneSelection() {
        val unpinnedSet = getUnpinnedIds().toHashSet()
        selectedIds.retainAll(unpinnedSet)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.clipboard_entry_key, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        if (isUndoSlotPosition(position)) {
            val shouldAnimate = animateNextUndoBind
            animateNextUndoBind = false
            holder.bindUndoSlot(animate = shouldAnimate)
        } else {
            holder.setContent(getItem(position), position)
        }
    }

    private fun getItem(position: Int): ClipboardHistoryEntry? {
        val managerPos = toManagerPosition(position)
        if (managerPos < 0) return null
        return clipboardHistoryManager?.getHistoryEntry(managerPos)
    }

    override fun getItemCount(): Int {
        val baseCount = clipboardHistoryManager?.getHistorySize() ?: 0
        return baseCount + if (hasPendingUndoSlot()) 1 else 0
    }

    inner class ViewHolder(
        view: View,
    ) : RecyclerView.ViewHolder(view), View.OnClickListener, View.OnTouchListener, View.OnLongClickListener {

        private val normalContentView: View
        private val undoCardView: View
        private val undoBtnView: TextView
        private val selectCheckboxView: ImageView
        private val pinnedIconView: ImageView
        private val contentTextView: TextView
        private val shortcutBadgeView: TextView
        private val contentImageView: ImageView

        init {
            view.apply {
                setOnClickListener(this@ViewHolder)
                setOnTouchListener(this@ViewHolder)
                setOnLongClickListener(this@ViewHolder)
                isHapticFeedbackEnabled = false
            }
            normalContentView = view.findViewById(R.id.kb_clipboard_normal_content)
            undoCardView = view.findViewById(R.id.kb_clipboard_undo_card)
            undoBtnView = view.findViewById<TextView>(R.id.kb_clipboard_undo_btn).apply {
                typeface = itemTypeFace
                setOnClickListener { btn ->
                    AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, btn, HapticEvent.KEY_PRESS)
                    onUndoClicked?.invoke()
                }
            }
            selectCheckboxView = view.findViewById<ImageView>(R.id.kb_clipboard_select_checkbox).apply {
                visibility = View.GONE
            }
            pinnedIconView = view.findViewById<ImageView>(R.id.clipboard_entry_pinned_icon).apply {
                visibility = View.GONE
                setImageResource(pinnedIconResId)
            }
            contentTextView = view.findViewById<TextView>(R.id.clipboard_entry_text_content).apply {
                typeface = itemTypeFace
                setTextColor(itemTextColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, itemTextSize)
                maxLines = 3
            }
            shortcutBadgeView = view.findViewById<TextView>(R.id.kb_clipboard_shortcut_badge).apply {
                typeface = itemTypeFace
                visibility = View.GONE
            }
            contentImageView = view.findViewById<ImageView>(R.id.clipboard_entry_image_content).apply {
                val cornerPx = 8f * view.resources.displayMetrics.density
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: Outline) {
                        outline.setRoundRect(0, 0, v.width, v.height, cornerPx)
                    }
                }
            }
            clipboardLayoutParams.setItemProperties(view)
            val colors = Settings.getValues().mColors
            colors.setColor(pinnedIconView, ColorType.CLIPBOARD_PIN)
            view.background = createCardStateBackground(
                context = view.context,
                colors = colors,
                isPinned = false,
                pinEditMode = isPinEditMode,
                deleteMode = isDeleteMode,
                canRemove = true,
                isSelectedForDelete = false,
            )
        }

        fun bindUndoSlot(animate: Boolean) {
            itemView.animate().cancel()
            itemView.tag = UNDO_SLOT_TAG
            normalContentView.visibility = View.GONE
            undoCardView.visibility = View.VISIBLE
            undoBtnView.setTextColor(UNDO_CARD_TEXT_COLOR)
            val density = itemView.resources.displayMetrics.density
            itemView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(Color.WHITE)
            }
            itemView.isSelected = false
            if (animate && KeyboardMotionUtil.areAnimationsEnabled(itemView.context)) {
                itemView.alpha = 0f
                itemView.animate()
                    .alpha(1f)
                    .setDuration(KeyboardMotionUtil.DURATION_UNDO_FADE_MS)
                    .setInterpolator(KeyboardMotionUtil.EXIT_INTERPOLATOR)
                    .start()
            } else {
                itemView.alpha = 1.0f
            }
        }

        fun setContent(historyEntry: ClipboardHistoryEntry?, position: Int) {
            if (historyEntry == null) return
            itemView.animate().cancel()
            normalContentView.visibility = View.VISIBLE
            undoCardView.visibility = View.GONE
            itemView.tag = historyEntry.id
            if (historyEntry.filename != null) {
                historyEntry.setImageAndDescription(contentImageView, contentTextView)
            } else {
                contentTextView.text = historyEntry.text?.take(1000) // truncate displayed text for performance reasons
            }
            pinnedIconView.visibility = if (historyEntry.isPinned) View.VISIBLE else View.GONE
            contentImageView.visibility = if (historyEntry.filename != null) View.VISIBLE else View.GONE
            contentTextView.visibility = if (contentTextView.text.isNullOrEmpty()) View.GONE else View.VISIBLE

            val colors = Settings.getValues().mColors
            val shortcutValue = historyEntry.shortcut
            if (!shortcutValue.isNullOrBlank()) {
                val accent = colors.get(ColorType.CLIPBOARD_PIN)
                val density = itemView.resources.displayMetrics.density
                shortcutBadgeView.visibility = View.VISIBLE
                shortcutBadgeView.text = shortcutValue
                shortcutBadgeView.setTextColor(accent)
                shortcutBadgeView.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(ColorUtils.setAlphaComponent(accent, 34))
                    setStroke((1f * density).roundToInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(accent, 110))
                }
            } else {
                shortcutBadgeView.visibility = View.GONE
            }
            colors.setColor(pinnedIconView, ColorType.CLIPBOARD_PIN)
            contentTextView.setTextColor(itemTextColor)
            if (colors.needsAdaptiveContrastShadow()) {
                val density = itemView.resources.displayMetrics.density
                val isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(itemTextColor, 0xFF)) >= 0.45
                contentTextView.setShadowLayer(2.5f * density, 0f, 0.8f * density, if (isLight) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
            } else {
                contentTextView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            val canRemove = !historyEntry.isPinned
            val isSelectedForDelete = isDeleteMode && canRemove && (historyEntry.id in selectedIds)
            if (isDeleteMode && canRemove) {
                selectCheckboxView.visibility = View.VISIBLE
                bindSelectCircle(selectCheckboxView, selected = isSelectedForDelete, itemTextColor = itemTextColor)
            } else {
                selectCheckboxView.visibility = View.GONE
            }
            itemView.isSelected = isSelectedForDelete
            itemView.background = createCardStateBackground(
                context = itemView.context,
                colors = colors,
                isPinned = historyEntry.isPinned,
                pinEditMode = isPinEditMode,
                deleteMode = isDeleteMode,
                canRemove = canRemove,
                isSelectedForDelete = isSelectedForDelete,
            )
            itemView.alpha = if (isDeleteMode && !canRemove) 0.55f else 1.0f
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            if (view.tag === UNDO_SLOT_TAG) return false
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                if (isPinEditMode || isDeleteMode) {
                    AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
                } else {
                    (view.tag as? Long)?.let { keyEventListener.onKeyDown(it) }
                }
            }
            return false
        }

        override fun onClick(view: View) {
            if (view.tag === UNDO_SLOT_TAG) {
                AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_PRESS)
                onUndoClicked?.invoke()
                return
            }
            val id = view.tag as? Long ?: return
            if (isPinEditMode) {
                clipboardHistoryManager?.toggleClipPinned(id)
                notifyDataSetChanged()
                return
            }
            if (isDeleteMode) {
                toggleSelection(id)
                return
            }
            keyEventListener.onKeyUp(id)
        }

        override fun onLongClick(view: View): Boolean {
            if (view.tag === UNDO_SLOT_TAG) return false
            val id = view.tag as? Long ?: return false
            if (isDeleteMode) {
                // Pin & Delete modes are strictly mutually exclusive: long-press in Delete mode NEVER pins.
                toggleSelection(id)
                return true
            }
            AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, view, HapticEvent.KEY_LONG_PRESS)
            clipboardHistoryManager?.toggleClipPinned(id)
            notifyDataSetChanged()
            return true
        }
    }

    companion object {
        private const val FALLBACK_DARK_CARD_FILL = 0xFF282B31.toInt()
        private const val DELETE_MODE_STROKE = 0xFFEF4444.toInt()
        private const val UNDO_CARD_TEXT_COLOR = 0xFF111318.toInt()
        private val UNDO_SLOT_TAG = Any()
        const val SELECT_COBALT_COLOR = 0xFF2563EB.toInt()

        internal fun bindSelectCircle(view: ImageView, selected: Boolean, itemTextColor: Int) {
            val density = view.resources.displayMetrics.density
            if (selected) {
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(SELECT_COBALT_COLOR)
                }
                view.setImageResource(R.drawable.kb_ic_check)
            } else {
                val ringColor = ColorUtils.setAlphaComponent(
                    if (itemTextColor != 0) itemTextColor else Color.WHITE,
                    160,
                )
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke((1.5f * density).roundToInt().coerceAtLeast(1), ringColor)
                }
                view.setImageDrawable(null)
            }
        }

        fun createCardBackground(
            context: Context,
            colors: Colors,
            isPinned: Boolean = false,
            pinEditMode: Boolean = false,
            deleteMode: Boolean = false,
            canRemove: Boolean = true,
            isSelectedForDelete: Boolean = false,
        ): GradientDrawable {
            val density = context.resources.displayMetrics.density
            val oneUi = colors as? OneUiKeyboardColors
            val spec = oneUi?.spec
            val style = colors.getTransparencyStyle()
            val glassAlpha = oneUi?.effectiveSurfaceGlassAlphaPercent ?: 100
            val rawFill = spec?.keyFill ?: colors.get(ColorType.KEY_BACKGROUND)
            val opaqueFill = if (Color.alpha(rawFill) == 0) FALLBACK_DARK_CARD_FILL else rawFill
            val accent = colors.get(ColorType.CLIPBOARD_PIN)
            val baseBorder = spec?.keyBorder
                ?: ColorUtils.setAlphaComponent(spec?.keyText ?: colors.get(ColorType.KEY_TEXT), 32)
            val wireframeColor = oneUi?.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.NORMAL)
                ?: (spec?.keyText ?: colors.get(ColorType.KEY_TEXT))

            val resolvedFill: Int
            val strokeDp: Float
            val strokeColor: Int

            when (style) {
                KeyboardTransparencyStyle.OUTLINED -> {
                    resolvedFill = Color.TRANSPARENT
                    val pair = when {
                        isSelectedForDelete -> 1.75f to SELECT_COBALT_COLOR
                        deleteMode && canRemove -> 1.25f to ColorUtils.setAlphaComponent(DELETE_MODE_STROKE, 180)
                        pinEditMode && isPinned -> 1.5f to accent
                        isPinned -> 1.25f to accent
                        else -> 1.25f to wireframeColor
                    }
                    strokeDp = pair.first
                    strokeColor = pair.second
                }
                KeyboardTransparencyStyle.MINIMAL -> {
                    resolvedFill = Color.TRANSPARENT
                    val pair = when {
                        isSelectedForDelete -> 1.75f to SELECT_COBALT_COLOR
                        deleteMode && canRemove -> 1.25f to ColorUtils.setAlphaComponent(DELETE_MODE_STROKE, 180)
                        pinEditMode && isPinned -> 1.25f to accent
                        else -> 0f to Color.TRANSPARENT
                    }
                    strokeDp = pair.first
                    strokeColor = pair.second
                }
                KeyboardTransparencyStyle.FROSTED -> {
                    if (spec?.isHighContrast == true || !colors.isGlassTransparencyActive()) {
                        // 100% Frosted stays opaque even with key borders OFF.
                        resolvedFill = opaqueFill
                        val pair = when {
                            isSelectedForDelete -> 1.75f to SELECT_COBALT_COLOR
                            deleteMode && canRemove -> 1.15f to ColorUtils.setAlphaComponent(DELETE_MODE_STROKE, 160)
                            pinEditMode && isPinned -> 1.5f to accent
                            isPinned -> 1.15f to ColorUtils.setAlphaComponent(accent, 140)
                            else -> 1f to baseBorder
                        }
                        strokeDp = pair.first
                        strokeColor = pair.second
                    } else if (glassAlpha <= 0) {
                        resolvedFill = Color.TRANSPARENT
                        val pair = when {
                            isSelectedForDelete -> 1.75f to SELECT_COBALT_COLOR
                            deleteMode && canRemove -> 1.25f to ColorUtils.setAlphaComponent(DELETE_MODE_STROKE, 180)
                            pinEditMode && isPinned -> 1.25f to accent
                            else -> 0f to Color.TRANSPARENT
                        }
                        strokeDp = pair.first
                        strokeColor = pair.second
                    } else {
                        val scaledAlpha = ((Color.alpha(opaqueFill) * glassAlpha) / 100f).roundToInt().coerceIn(0, 255)
                        resolvedFill = ColorUtils.setAlphaComponent(opaqueFill, scaledAlpha)
                        val rimAlpha = ((glassAlpha / 25f).coerceIn(0f, 1f) * 150f).roundToInt()
                        val pair = when {
                            isSelectedForDelete -> 1.75f to SELECT_COBALT_COLOR
                            deleteMode && canRemove -> 1.15f to ColorUtils.setAlphaComponent(DELETE_MODE_STROKE, 160)
                            pinEditMode && isPinned -> 1.5f to accent
                            isPinned -> 1.15f to ColorUtils.setAlphaComponent(accent, 160)
                            rimAlpha > 0 -> 1f to ColorUtils.setAlphaComponent(baseBorder, rimAlpha)
                            else -> 0f to Color.TRANSPARENT
                        }
                        strokeDp = pair.first
                        strokeColor = pair.second
                    }
                }
            }

            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(resolvedFill)
                if (strokeDp > 0f && Color.alpha(strokeColor) > 0) {
                    setStroke((strokeDp * density).roundToInt().coerceAtLeast(1), strokeColor)
                }
            }
        }

        private fun createCardStateBackground(
            context: Context,
            colors: Colors,
            isPinned: Boolean,
            pinEditMode: Boolean,
            deleteMode: Boolean,
            canRemove: Boolean,
            isSelectedForDelete: Boolean,
        ): Drawable {
            val normal = createCardBackground(context, colors, isPinned, pinEditMode, deleteMode, canRemove, isSelectedForDelete)
            val style = colors.getTransparencyStyle()
            val oneUi = colors as? OneUiKeyboardColors
            val needsPressGlow = style != KeyboardTransparencyStyle.FROSTED ||
                (oneUi != null && oneUi.effectiveSurfaceGlassAlphaPercent == 0)
            if (!needsPressGlow) return normal
            val density = context.resources.displayMetrics.density
            val accent = colors.get(ColorType.CLIPBOARD_PIN)
            val pressed = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(ColorUtils.setAlphaComponent(accent, 56))
                setStroke((1f * density).roundToInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(accent, 160))
            }
            return StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), pressed)
                addState(intArrayOf(), normal)
            }
        }
    }
}
