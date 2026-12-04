package helium314.keyboard.latin.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.define.DebugFlags
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.settings.setFloatingKeyboardEnabled
import helium314.keyboard.latin.settings.setFullFloatKeyboardEnabled

/**
 * Samsung One UI-style floating & Full Float keyboard card controller with rounded card framing,
 * true frosted-glass surface routing (ZERO View.alpha washout — all views stay 1.0f alpha),
 * cobalt drag border feedback, single centered bottom drag pill, preview-lift support, and
 * drag-to-bottom snap-to-dock back into Standard mode.
 */
object FloatingKeyboardUtils {
    private val TAG = this::class.java.simpleName
    private val windowFrame = Rect()
    private var extraHeight = 0f

    private const val COLOR_COBALT = 0xFF2563EB.toInt()
    private const val COLOR_DOCK_CUE = 0xFF3B82F6.toInt()
    private const val COLOR_RESTING_BORDER = 0x552563EB

    @JvmStatic
    fun setFloating(view: View?) {
        val lp = view?.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val sv = Settings.getValues() ?: return
        view.getWindowVisibleDisplayFrame(windowFrame)
        // On Android 15+ (edge-to-edge) getWindowVisibleDisplayFrame includes the area behind the navbar, so we remove it here
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val navBarBottom = ViewCompat.getRootWindowInsets(view)
                ?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            windowFrame.bottom -= navBarBottom
        }
        val switcher = runCatching { KeyboardSwitcher.getInstance() }.getOrNull()
        val isResizeShowing = switcher?.isShowingResizeOverlay() == true
        val stripHeight = if (isResizeShowing) 0 else getSuggestionStripHeight(view)
        extraHeight = stripHeight + getFloatingHandleHeight(view.resources)
        val availableWidth = (windowFrame.right - windowFrame.left).coerceAtLeast(sv.mFloatingWidth)
        val availableHeight = (windowFrame.bottom - windowFrame.top).coerceAtLeast(extraHeight.toInt() + sv.mFloatingHeight)
        val maxX = (availableWidth - sv.mFloatingWidth).coerceAtLeast(0)
        val maxY = (availableHeight - extraHeight.toInt() - sv.mFloatingHeight).coerceAtLeast(0)
        val (savedX, savedY) = readPosition(view.context, maxX, maxY)
        val x = savedX
        val y = savedY
        if (DebugFlags.DEBUG_ENABLED) {
            Log.d(TAG, "place floating view at $x, $y, width ${sv.mFloatingWidth}, height ${sv.mFloatingHeight}")
        }
        ViewLayoutUtils.placeViewAt(view, x, y, sv.mFloatingWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        view.layoutParams = lp
        view.requestLayout()

        val frame = view.findViewById<View>(R.id.main_keyboard_frame)
        enforceFullViewAlpha(frame)
        if (isResizeShowing) {
            applyFloatingResizeAppearance(frame)
        } else {
            applyFloatingCardAppearance(frame, isDragging = false, inDockZone = false)
        }

        val handleContainer = view.findViewById<View>(R.id.float_handle_container)
        val dragPill = view.findViewById<View>(R.id.kb_floating_drag_pill)
        handleContainer?.isVisible = true
        styleDragPill(dragPill, isDragging = false, inDockZone = false)
        handleContainer?.setDragListener(view, frame, dragPill)
    }

    @JvmStatic
    fun disableFloating(view: View?) {
        val lp = view?.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val frame = view.findViewById<View>(R.id.main_keyboard_frame)
        enforceFullViewAlpha(frame)
        clearFloatingCardAppearance(frame)
        view.findViewById<View>(R.id.float_handle_container)?.isGone = true
        if (lp.width == ViewGroup.LayoutParams.MATCH_PARENT && lp.topMargin == 0 && lp.leftMargin == 0) return
        if (DebugFlags.DEBUG_ENABLED) {
            Log.d(TAG, "disable floating view")
        }
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT
        lp.height = ViewGroup.LayoutParams.MATCH_PARENT
        lp.leftMargin = 0
        lp.topMargin = 0
        view.layoutParams = lp
        view.requestLayout()
    }

    /**
     * K2.4D: Strictly guarantees View.alpha == 1.0f on all keyboard containers/views so text and
     * icons never wash out. Translucent frosted glass is routed purely via drawable/color alpha.
     */
    @JvmStatic
    fun enforceFullViewAlpha(frame: View?) {
        if (frame == null) return
        frame.alpha = 1.0f
        frame.findViewById<View>(R.id.keyboard_view)?.alpha = 1.0f
        frame.findViewById<View>(R.id.kb_strip_row)?.alpha = 1.0f
        frame.findViewById<View>(R.id.strip_container)?.alpha = 1.0f
        frame.findViewById<View>(R.id.float_handle_container)?.alpha = 1.0f
        frame.findViewById<View>(R.id.kb_resize_overlay_view)?.alpha = 1.0f
    }

    @JvmStatic
    fun getFloatingHandleHeight(resources: Resources): Float =
        resources.getDimension(R.dimen.config_floating_handle_height)

    @JvmStatic
    fun readPosition(context: Context, maxX: Int, maxY: Int): Pair<Int, Int> {
        val clampedMaxX = maxX.coerceAtLeast(0)
        val clampedMaxY = maxY.coerceAtLeast(0)
        val dm = context.resources.displayMetrics
        val width = dm.widthPixels
        val isFullFloat = Settings.getValues()?.mIsFullFloatKeyboard == true
        val posXPrefix = if (isFullFloat) Settings.PREF_FULL_FLOAT_POS_X_PREFIX else Settings.PREF_FLOATING_POS_X_PREFIX
        val posYPrefix = if (isFullFloat) Settings.PREF_FULL_FLOAT_POS_Y_PREFIX else Settings.PREF_FLOATING_POS_Y_PREFIX
        val defaultX = clampedMaxX / 2
        val defaultY = if (isFullFloat) {
            // Hover ~64dp above the bottom so chat composer / Send button stays unobstructed underneath.
            val hoverPx = (64f * dm.density).toInt()
            (clampedMaxY - hoverPx).coerceIn(0, clampedMaxY)
        } else {
            (clampedMaxY * 0.72f).toInt()
        }
        val x = context.prefs().getInt(posXPrefix + width, defaultX)
        val y = context.prefs().getInt(posYPrefix + width, defaultY)
        if (x > clampedMaxX || y > clampedMaxY) {
            savePosition(context, x.coerceIn(0, clampedMaxX), y.coerceIn(0, clampedMaxY), isFullFloat)
        }
        return x.coerceIn(0, clampedMaxX) to y.coerceIn(0, clampedMaxY)
    }

    private fun savePosition(context: Context, x: Int, y: Int, isFullFloat: Boolean) {
        val width = context.resources.displayMetrics.widthPixels
        val posXPrefix = if (isFullFloat) Settings.PREF_FULL_FLOAT_POS_X_PREFIX else Settings.PREF_FLOATING_POS_X_PREFIX
        val posYPrefix = if (isFullFloat) Settings.PREF_FULL_FLOAT_POS_Y_PREFIX else Settings.PREF_FLOATING_POS_Y_PREFIX
        context.prefs().edit {
            putInt(posXPrefix + width, x)
            putInt(posYPrefix + width, y)
        }
    }

    private fun isZeroBackdropCard(sv: helium314.keyboard.latin.settings.SettingsValues?): Boolean {
        val colors = sv?.mColors ?: return false
        if (colors.getTransparencyStyle() != KeyboardTransparencyStyle.FROSTED) return true
        val oneUi = colors as? OneUiKeyboardColors
        return oneUi != null && oneUi.effectiveSurfaceGlassAlphaPercent == 0
    }

    private fun getSuggestionStripHeight(rootView: View): Int {
        if (Settings.getValues()?.mToolbarMode == ToolbarMode.HIDDEN) return 0
        val strip = rootView.findViewById<helium314.keyboard.latin.suggestions.SuggestionStripView>(R.id.suggestion_strip_view)
        if (strip != null) {
            return strip.getDesiredStripHeightPx()
        }
        return rootView.resources.getDimension(R.dimen.config_suggestions_strip_height).toInt()
    }

    @JvmStatic
    fun applyFloatingCardAppearance(frame: View?, isDragging: Boolean, inDockZone: Boolean) {
        if (frame == null) return
        val sv = Settings.getValues() ?: return
        val res = frame.resources
        val density = res.displayMetrics.density
        val cornerPx = 16f * density
        val isHighContrast = (sv.mColors as? OneUiKeyboardColors)?.spec?.isHighContrast == true
        val zeroBackdrop = isZeroBackdropCard(sv)

        // K2.4D: NEVER use View.alpha to fake transparency; keep every view crisp 1.0f alpha.
        enforceFullViewAlpha(frame)
        if (zeroBackdrop) {
            frame.setBackgroundColor(Color.TRANSPARENT)
            frame.elevation = 0f
        } else {
            frame.elevation = 8f * density
        }
        frame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, cornerPx)
            }
        }
        frame.clipToOutline = !zeroBackdrop

        val borderStrokePx = ((if (inDockZone) 2.5f else if (isDragging) 2f else 1.5f) * density + 0.5f).toInt().coerceAtLeast(2)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (zeroBackdrop && !isDragging && !inDockZone) {
                frame.foreground = null
            } else {
                val borderColor = when {
                    inDockZone -> COLOR_DOCK_CUE
                    isDragging -> COLOR_COBALT
                    isHighContrast -> sv.mColors.get(helium314.keyboard.latin.common.ColorType.KEY_TEXT)
                    else -> COLOR_RESTING_BORDER
                }
                frame.foreground = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerPx
                    setColor(Color.TRANSPARENT)
                    setStroke(borderStrokePx, borderColor)
                }
            }
        }
    }

    @JvmStatic
    fun applyFloatingResizeAppearance(frame: View?) {
        if (frame == null) return
        val sv = Settings.getValues()
        val res = frame.resources
        val density = res.displayMetrics.density
        val cornerPx = 16f * density
        val zeroBackdrop = isZeroBackdropCard(sv)
        enforceFullViewAlpha(frame)
        if (zeroBackdrop) {
            frame.setBackgroundColor(Color.TRANSPARENT)
            frame.elevation = 0f
        } else {
            frame.elevation = 8f * density
        }
        frame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, cornerPx)
            }
        }
        frame.clipToOutline = !zeroBackdrop
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            frame.foreground = null
        }
    }

    @JvmStatic
    fun applyFloatingResizeAlphaIsolation(frame: View?, alphaPercent: Int, isHighContrast: Boolean) {
        // K2.4D: Transparency is now true frosted-glass drawable alpha via OneUiKeyboardColors.
        // Keep all views at 1.0f alpha and apply clean rounded card outline.
        applyFloatingResizeAppearance(frame)
    }

    @JvmStatic
    fun clearFloatingResizeAlphaIsolation(frame: View?) {
        if (frame == null) return
        enforceFullViewAlpha(frame)
        if (Settings.getValues()?.mIsFloatingKeyboard == true) {
            applyFloatingCardAppearance(frame, isDragging = false, inDockZone = false)
        }
    }

    private fun clearFloatingCardAppearance(frame: View?) {
        if (frame == null) return
        frame.alpha = 1.0f
        frame.elevation = 0f
        frame.clipToOutline = false
        frame.outlineProvider = ViewOutlineProvider.BACKGROUND
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            frame.foreground = null
        }
    }

    private fun styleDragPill(pill: View?, isDragging: Boolean, inDockZone: Boolean) {
        if (pill == null) return
        val sv = Settings.getValues() ?: return
        val density = pill.resources.displayMetrics.density
        val adaptive = isZeroBackdropCard(sv) || sv.mColors.needsAdaptiveContrastShadow()
        val fillColor = when {
            inDockZone -> COLOR_DOCK_CUE
            isDragging -> COLOR_COBALT
            adaptive -> {
                val base = sv.mColors.get(helium314.keyboard.latin.common.ColorType.TOOL_BAR_KEY)
                androidx.core.graphics.ColorUtils.setAlphaComponent(base, 235)
            }
            else -> {
                val base = sv.mColors.get(helium314.keyboard.latin.common.ColorType.TOOL_BAR_KEY)
                androidx.core.graphics.ColorUtils.setAlphaComponent(base, 145)
            }
        }
        pill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 3f * density
            setColor(fillColor)
            if (adaptive && !isDragging && !inDockZone) {
                val isLight = androidx.core.graphics.ColorUtils.calculateLuminance(
                    androidx.core.graphics.ColorUtils.setAlphaComponent(fillColor, 0xFF),
                ) >= 0.45
                val halo = if (isLight) 0x99000000.toInt() else 0x99FFFFFF.toInt()
                setStroke((1f * density).toInt().coerceAtLeast(1), halo)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun View.setDragListener(rootView: View, frame: View?, dragPill: View?) {
        var startX = 0f
        var startY = 0f
        var inDockZone = false
        val dockZoneThresholdPx = 36f * resources.displayMetrics.density
        setOnTouchListener { v, event ->
            val lp = rootView.layoutParams as? ViewGroup.MarginLayoutParams ?: return@setOnTouchListener false
            val sv = Settings.getValues() ?: return@setOnTouchListener false
            val availableWidth = (windowFrame.right - windowFrame.left).coerceAtLeast(sv.mFloatingWidth)
            val availableHeight = (windowFrame.bottom - windowFrame.top).coerceAtLeast(extraHeight.toInt() + sv.mFloatingHeight)
            val maxX = (availableWidth - sv.mFloatingWidth).coerceAtLeast(0).toFloat()
            val maxY = (availableHeight - extraHeight - sv.mFloatingHeight).coerceAtLeast(0f)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    rootView.getWindowVisibleDisplayFrame(windowFrame)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                        val navBarBottom = ViewCompat.getRootWindowInsets(rootView)
                            ?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
                        windowFrame.bottom -= navBarBottom
                    }
                    startX = event.rawX
                    startY = event.rawY
                    inDockZone = false
                    val isResizeActive = runCatching { KeyboardSwitcher.getInstance().isShowingResizeOverlay() }.getOrDefault(false)
                    if (!isResizeActive) {
                        applyFloatingCardAppearance(frame, isDragging = true, inDockZone = false)
                    }
                    styleDragPill(dragPill, isDragging = true, inDockZone = false)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    startX = event.rawX
                    startY = event.rawY
                    val liveCardHeight = frame?.height?.takeIf { it > 0 }?.toFloat()
                        ?: (extraHeight + sv.mFloatingHeight)
                    val liveMaxY = (availableHeight - liveCardHeight).coerceAtLeast(0f)
                    val nextX = (lp.leftMargin + dx).coerceIn(0f, maxX)
                    val nextY = (lp.topMargin + dy).coerceIn(0f, liveMaxY)
                    lp.leftMargin = nextX.toInt()
                    lp.topMargin = nextY.toInt()
                    savePosition(context, lp.leftMargin, lp.topMargin, sv.mIsFullFloatKeyboard)
                    rootView.layoutParams = lp
                    rootView.requestLayout()

                    val nowInDockZone = liveMaxY > dockZoneThresholdPx && nextY >= (liveMaxY - dockZoneThresholdPx)
                    if (nowInDockZone != inDockZone) {
                        inDockZone = nowInDockZone
                        if (inDockZone) {
                            AudioAndHapticFeedbackManager.getInstance()
                                .performHapticFeedback(v, HapticEvent.GESTURE_MOVE)
                        }
                        val isResizeActive = runCatching { KeyboardSwitcher.getInstance().isShowingResizeOverlay() }.getOrDefault(false)
                        if (!isResizeActive) {
                            applyFloatingCardAppearance(frame, isDragging = true, inDockZone = inDockZone)
                        }
                        styleDragPill(dragPill, isDragging = true, inDockZone = inDockZone)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (inDockZone) {
                        // Snap cleanly back to docked Standard mode (clears both Floating and Full Float).
                        KeyboardSwitcher.getInstance().dismissResizeOverlay()
                        setFullFloatKeyboardEnabled(context, false)
                        setFloatingKeyboardEnabled(context, false)
                        disableFloating(rootView)
                        Settings.getInstance().loadSettings(
                            context,
                            sv.mLocale,
                            sv.mInputAttributes,
                        )
                        KeyboardSwitcher.getInstance().reloadKeyboard()
                    } else {
                        val isResizeActive = runCatching { KeyboardSwitcher.getInstance().isShowingResizeOverlay() }.getOrDefault(false)
                        if (!isResizeActive) {
                            applyFloatingCardAppearance(frame, isDragging = false, inDockZone = false)
                        }
                        styleDragPill(dragPill, isDragging = false, inDockZone = false)
                    }
                    inDockZone = false
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    inDockZone = false
                    val isResizeActive = runCatching { KeyboardSwitcher.getInstance().isShowingResizeOverlay() }.getOrDefault(false)
                    if (!isResizeActive) {
                        applyFloatingCardAppearance(frame, isDragging = false, inDockZone = false)
                    }
                    styleDragPill(dragPill, isDragging = false, inDockZone = false)
                    true
                }

                else -> false
            }
        }
    }
}
