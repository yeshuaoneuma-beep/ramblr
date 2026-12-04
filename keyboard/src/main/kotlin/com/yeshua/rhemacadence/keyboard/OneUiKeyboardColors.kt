// SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
package com.yeshua.rhemacadence.keyboard

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.TypedArray
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.widget.ImageView
import androidx.annotation.ColorInt
import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.drawable.toDrawable
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.ColorType.*
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.utils.ResourceUtils

/**
 * [Colors] implementation rendering One UI 9 / 9.5, 4 High-Contrast, and Theme Park palettes
 * with pure Android rounded-card drawables, frosted-glass translucency, 2-color gradient strands,
 * and SRC_IN icon tinting (no PorterDuff.MULTIPLY on key cards).
 */
class OneUiKeyboardColors(
    context: Context,
    val spec: OneUiPaletteSpec,
    override val hasKeyBorders: Boolean,
    private val followSystemNightMode: Boolean = false,
    private var keyboardBackground: Drawable? = null,
    val surfaceGlassAlphaPercent: Int = 100,
    @JvmField val transparencyStyle: KeyboardTransparencyStyle = KeyboardTransparencyStyle.FROSTED,
) : Colors {

    override val themeStyle: String = KeyboardTheme.STYLE_ROUNDED

    private val initialNightMode: Boolean = ResourceUtils.isNight(context.resources)
    private var backgroundSetupDone = false

    val effectiveFillAlphaPercent: Int =
        if (spec.isHighContrast) 100
        else spec.keyFillAlphaPercent.coerceIn(CustomThemeColors.MIN_ALPHA_PERCENT, CustomThemeColors.MAX_ALPHA_PERCENT)

    val effectiveSurfaceGlassAlphaPercent: Int = when {
        transparencyStyle == KeyboardTransparencyStyle.OUTLINED ||
            transparencyStyle == KeyboardTransparencyStyle.MINIMAL -> 0
        spec.isHighContrast -> 100
        else -> surfaceGlassAlphaPercent.coerceIn(0, 100)
    }

    val effectiveKeyCapStyle: OneUiKeyCapStyle =
        if (spec.isHighContrast) OneUiKeyCapStyle.DEFAULT else spec.keyCapStyle

    val hasCanvasGradient: Boolean = !spec.isHighContrast && spec.canvasGradientEnd != null

    val hasKeyFillGradient: Boolean = !spec.isHighContrast && spec.keyFillGradientEnd != null

    private val isDarkSurface: Boolean = ColorUtils.calculateLuminance(spec.canvasBackground) < 0.45

    private val liftedShiftIconColor: Int = if (spec.isHighContrast) {
        spec.activeShiftIcon
    } else {
        val shiftSurface = if (transparencyStyle == KeyboardTransparencyStyle.FROSTED) {
            spec.functionalFill
        } else {
            spec.canvasBackground
        }
        OneUiKeyboardPalettes.liftAccentForSurface(spec.activeShiftIcon, shiftSurface, 4.5)
    }

    private val liftedActiveStripAccent: Int = if (spec.isHighContrast) {
        spec.accent
    } else {
        OneUiKeyboardPalettes.liftAccentForSurface(spec.accent, spec.stripBackground, 4.5)
    }

    private val resolvedActionIconColor: Int = if (
        !spec.isHighContrast &&
        (transparencyStyle != KeyboardTransparencyStyle.FROSTED || effectiveSurfaceGlassAlphaPercent < 45)
    ) {
        OneUiKeyboardPalettes.liftAccentForSurface(spec.accent, spec.canvasBackground, 4.5)
    } else {
        spec.actionIcon
    }

    private val keyPreviewStrokeColor: Int = spec.keyBorder
        ?: ColorUtils.setAlphaComponent(
            spec.keyPreviewText,
            if (ColorUtils.calculateLuminance(spec.keyPreviewBackground) < 0.45) 56 else 44,
        )

    private val toolbarBadgeColor: Int = spec.toolbarBadge

    // K2.4A: Resting toolbar icons render at full crisp visibility (never dim 140 alpha).
    private val toolbarKeyStateList: ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_activated), intArrayOf(-android.R.attr.state_activated)),
        intArrayOf(spec.toolbarIcon, spec.toolbarIcon),
    )

    private val iconColorFilters = HashMap<Int, android.graphics.ColorFilter?>()

    override fun haveColorsChanged(context: Context): Boolean =
        followSystemNightMode && ResourceUtils.isNight(context.resources) != initialNightMode

    override fun getTransparencyStyle(): KeyboardTransparencyStyle = transparencyStyle

    override fun isGlassTransparencyActive(): Boolean = when (transparencyStyle) {
        KeyboardTransparencyStyle.OUTLINED, KeyboardTransparencyStyle.MINIMAL -> true
        KeyboardTransparencyStyle.FROSTED -> !spec.isHighContrast && effectiveSurfaceGlassAlphaPercent < 98
    }

    override fun needsAdaptiveContrastShadow(): Boolean =
        transparencyStyle == KeyboardTransparencyStyle.OUTLINED ||
            transparencyStyle == KeyboardTransparencyStyle.MINIMAL ||
            (isGlassTransparencyActive() && effectiveSurfaceGlassAlphaPercent < 45)

    override fun getToolbarIconBadgeColor(): Int = toolbarBadgeColor

    override fun useExactPaletteTextColors(): Boolean = true

    override fun useNormalKeyStyleForPunctuation(): Boolean = spec.punctuationUsesNormalKeyStyle

    override fun getNumberRowTextColor(): Int? = spec.numberRowText

    @ColorInt
    private fun applySurfaceGlassAlpha(@ColorInt color: Int): Int {
        if (transparencyStyle != KeyboardTransparencyStyle.FROSTED) return Color.TRANSPARENT
        if (!isGlassTransparencyActive()) return color
        if (effectiveSurfaceGlassAlphaPercent <= 0) return Color.TRANSPARENT
        val alpha = ((Color.alpha(color) * effectiveSurfaceGlassAlphaPercent) / 100f).toInt().coerceIn(0, 255)
        return ColorUtils.setAlphaComponent(color, alpha)
    }

    @ColorInt
    fun getSideDockRailColor(): Int = when (transparencyStyle) {
        KeyboardTransparencyStyle.OUTLINED, KeyboardTransparencyStyle.MINIMAL -> Color.TRANSPARENT
        KeyboardTransparencyStyle.FROSTED -> applySurfaceGlassAlpha(spec.canvasBackground)
    }

    @ColorInt
    fun getDualRowToolbarBackground(): Int {
        if (transparencyStyle != KeyboardTransparencyStyle.FROSTED || effectiveSurfaceGlassAlphaPercent <= 0) {
            return Color.TRANSPARENT
        }
        if (spec.isHighContrast) {
            return spec.stripBackground
        }
        val shaded = if (isDarkSurface) {
            ColorUtils.blendARGB(spec.canvasBackground, Color.WHITE, 0.08f)
        } else {
            ColorUtils.blendARGB(spec.canvasBackground, Color.BLACK, 0.05f)
        }
        return applySurfaceGlassAlpha(shaded)
    }

    @ColorInt
    fun getDualRowPredictionBackground(): Int {
        if (transparencyStyle != KeyboardTransparencyStyle.FROSTED || effectiveSurfaceGlassAlphaPercent <= 0) {
            return Color.TRANSPARENT
        }
        return applySurfaceGlassAlpha(spec.canvasBackground)
    }

    @ColorInt
    fun getHairlineDividerColor(): Int = if (spec.isHighContrast) {
        ColorUtils.setAlphaComponent(spec.keyText, 128)
    } else {
        ColorUtils.setAlphaComponent(spec.toolbarIcon, if (isDarkSurface) 34 else 28)
    }

    @ColorInt
    override fun get(color: ColorType): Int = when (color) {
        MAIN_BACKGROUND -> applySurfaceGlassAlpha(spec.canvasBackground)
        NAVIGATION_BAR -> spec.canvasBackground
        STRIP_BACKGROUND -> applySurfaceGlassAlpha(spec.stripBackground)
        AUTOFILL_BACKGROUND_CHIP -> spec.keyFill
        TOOL_BAR_KEY -> spec.toolbarIcon
        TOOL_BAR_KEY_ENABLED_BACKGROUND -> liftedActiveStripAccent
        TOOL_BAR_EXPAND_KEY -> spec.toolbarIcon
        TOOL_BAR_EXPAND_KEY_BACKGROUND -> spec.toolbarBadge

        KEY_BACKGROUND -> spec.keyFill
        KEY_TEXT -> spec.keyText
        KEY_HINT_TEXT -> spec.keyHintText

        FUNCTIONAL_KEY_BACKGROUND -> spec.functionalFill
        FUNCTIONAL_KEY_TEXT -> spec.functionalText
        KEY_ICON -> spec.functionalText
        SHIFT_KEY_ICON -> liftedShiftIconColor

        SPACE_BAR_BACKGROUND -> spec.spacebarFill
        SPACE_BAR_TEXT -> spec.spacebarText

        ACTION_KEY_BACKGROUND -> spec.actionFill
        ACTION_KEY_ICON -> resolvedActionIconColor
        ACTION_KEY_POPUP_KEYS_BACKGROUND -> spec.actionFill

        SUGGESTED_WORD, SUGGESTION_TYPED_WORD, SUGGESTION_VALID_WORD -> spec.suggestionText
        SUGGESTION_AUTO_CORRECT -> spec.suggestionAutoCorrectText
        MORE_SUGGESTIONS_HINT -> spec.keyHintText
        MORE_SUGGESTIONS_BACKGROUND -> spec.popupBackground
        MORE_SUGGESTIONS_WORD_BACKGROUND -> spec.popupKeyFill

        POPUP_KEYS_BACKGROUND -> spec.popupBackground
        POPUP_KEY_TEXT, POPUP_KEY_ICON -> spec.popupKeyText

        KEY_PREVIEW_BACKGROUND -> spec.keyPreviewBackground
        KEY_PREVIEW_TEXT -> spec.keyPreviewText

        GESTURE_TRAIL, GESTURE_PREVIEW -> spec.accent
        CLIPBOARD_PIN, EMOJI_CATEGORY_SELECTED -> liftedActiveStripAccent
        EMOJI_KEY_TEXT, EMOJI_SEARCH_TEXT -> spec.keyText
        EMOJI_SEARCH_BACKGROUND -> spec.functionalFill
        EMOJI_CATEGORY, REMOVE_SUGGESTION_ICON, ONE_HANDED_MODE_BUTTON -> spec.toolbarIcon
        CLIPBOARD_SUGGESTION_BACKGROUND -> spec.keyFill
        CLIPBOARD_SUGGESTION_ICON -> spec.keyText
    }

    override fun selectAndColorDrawable(attr: TypedArray, color: ColorType): Drawable = when (color) {
        KEY_BACKGROUND -> buildKeyCardDrawable(attr.resources, KeySlot.NORMAL)
        FUNCTIONAL_KEY_BACKGROUND -> buildKeyCardDrawable(attr.resources, KeySlot.FUNCTIONAL)
        SPACE_BAR_BACKGROUND -> buildKeyCardDrawable(attr.resources, KeySlot.SPACEBAR)
        ACTION_KEY_BACKGROUND, ACTION_KEY_POPUP_KEYS_BACKGROUND -> buildKeyCardDrawable(attr.resources, KeySlot.ACTION)
        POPUP_KEYS_BACKGROUND, MORE_SUGGESTIONS_WORD_BACKGROUND -> buildKeyCardDrawable(attr.resources, KeySlot.POPUP_KEY)
        else -> buildKeyCardDrawable(attr.resources, KeySlot.NORMAL)
    }

    override fun selectActiveShiftBackground(context: Context): Drawable =
        buildKeyCardDrawable(context.resources, KeySlot.ACTIVE_SHIFT)

    override fun selectNumberRowKeyBackground(context: Context): Drawable? =
        if (spec.numberRowFill != null) buildKeyCardDrawable(context.resources, KeySlot.NUMBER_ROW) else null

    override fun setColor(drawable: Drawable, color: ColorType) {
        if (color == TOOL_BAR_KEY) {
            val mutated = DrawableCompat.wrap(drawable.mutate())
            DrawableCompat.setTintMode(mutated, PorterDuff.Mode.SRC_IN)
            DrawableCompat.setTintList(mutated, toolbarKeyStateList)
            return
        }
        drawable.colorFilter = srcInFilter(get(color))
    }

    override fun setColor(view: ImageView, color: ColorType) {
        if (color == TOOL_BAR_KEY) {
            view.drawable?.let { setColor(it, color) }
            view.imageTintMode = PorterDuff.Mode.SRC_IN
            view.imageTintList = toolbarKeyStateList
            return
        }
        view.imageTintList = null
        view.colorFilter = srcInFilter(get(color))
    }

    override fun setBackground(view: View, color: ColorType) {
        val res = view.resources
        when (color) {
            MAIN_BACKGROUND -> {
                if (transparencyStyle != KeyboardTransparencyStyle.FROSTED || effectiveSurfaceGlassAlphaPercent <= 0) {
                    view.background = ColorDrawable(Color.TRANSPARENT)
                } else if (keyboardBackground != null) {
                    if (!backgroundSetupDone && view.width > 0 && view.height > 0) {
                        keyboardBackground = keyboardBackground!!
                            .toBitmap(view.width, view.height)
                            .toDrawable(res)
                        backgroundSetupDone = true
                    }
                    val bg = keyboardBackground!!
                    bg.alpha = if (isGlassTransparencyActive()) {
                        ((255f * effectiveSurfaceGlassAlphaPercent) / 100f).toInt().coerceIn(0, 255)
                    } else {
                        255
                    }
                    view.background = bg
                } else if (hasCanvasGradient) {
                    view.background = GradientDrawable(
                        gradientOrientation(spec.gradientAngleDegrees),
                        intArrayOf(
                            applySurfaceGlassAlpha(spec.canvasBackground),
                            applySurfaceGlassAlpha(spec.canvasGradientEnd!!),
                        ),
                    )
                } else {
                    view.background = ColorDrawable(applySurfaceGlassAlpha(spec.canvasBackground))
                }
            }
            STRIP_BACKGROUND -> {
                if (view.id == R.id.suggestions_strip_toolbar_key && view.background != null) {
                    view.background.clearColorFilter()
                } else if (view is android.widget.ImageButton || view is ImageView || view is android.widget.TextView) {
                    val pressedHighlight = if (isGlassTransparencyActive() || transparencyStyle != KeyboardTransparencyStyle.FROSTED) {
                        ColorUtils.setAlphaComponent(spec.toolbarIcon, 44)
                    } else {
                        spec.toolbarBadge
                    }
                    view.background = buildPressedOverlayDrawable(
                        normalColor = Color.TRANSPARENT,
                        pressedColor = pressedHighlight,
                        cornerDp = 16f,
                        res = res,
                    )
                } else if (transparencyStyle != KeyboardTransparencyStyle.FROSTED || effectiveSurfaceGlassAlphaPercent <= 0) {
                    view.background = ColorDrawable(Color.TRANSPARENT)
                } else if (hasCanvasGradient) {
                    val startStrip = ColorUtils.blendARGB(spec.stripBackground, spec.canvasBackground, 0.20f)
                    val endStrip = ColorUtils.blendARGB(spec.stripBackground, spec.canvasGradientEnd!!, 0.38f)
                    view.background = GradientDrawable(
                        gradientOrientation(spec.gradientAngleDegrees),
                        intArrayOf(
                            applySurfaceGlassAlpha(startStrip),
                            applySurfaceGlassAlpha(endStrip),
                        ),
                    )
                } else {
                    view.background = ColorDrawable(applySurfaceGlassAlpha(spec.stripBackground))
                }
            }
            CLIPBOARD_SUGGESTION_BACKGROUND -> {
                val pill = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(res, 24f)
                    setColor(spec.keyFill)
                    val borderColor = spec.keyBorder ?: ColorUtils.setAlphaComponent(spec.accent, 110)
                    setStroke(dpPx(res, 1f).coerceAtLeast(1), borderColor)
                }
                view.background = pill
            }
            KEY_PREVIEW_BACKGROUND -> {
                // K2.4D: Reuse GradientDrawable, padding & elevation once per pooled KeyPreviewView for this theme instance.
                if (view.getTag(R.id.kb_preview_theme_tag) === this && view.background is GradientDrawable) {
                    return
                }
                val padL = view.paddingLeft.coerceAtLeast(dpPx(res, 8f))
                val padT = view.paddingTop.coerceAtLeast(dpPx(res, 6f))
                val padR = view.paddingRight.coerceAtLeast(dpPx(res, 8f))
                val padB = view.paddingBottom
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(res, 10f)
                    setColor(spec.keyPreviewBackground)
                    setStroke(dpPx(res, 1.2f).coerceAtLeast(1), keyPreviewStrokeColor)
                }
                view.setPadding(padL, padT, padR, padB)
                view.elevation = dp(res, 6f)
                view.setTag(R.id.kb_preview_theme_tag, this)
            }
            POPUP_KEYS_BACKGROUND, MORE_SUGGESTIONS_BACKGROUND -> {
                val panel = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(res, 12f)
                    setColor(spec.popupBackground)
                    val borderColor = spec.keyBorder ?: ColorUtils.setAlphaComponent(spec.keyText, 40)
                    setStroke(dpPx(res, 1f).coerceAtLeast(1), borderColor)
                }
                view.background = panel
            }
            KEY_BACKGROUND -> view.background = buildKeyCardDrawable(res, KeySlot.NORMAL)
            FUNCTIONAL_KEY_BACKGROUND -> view.background = buildKeyCardDrawable(res, KeySlot.FUNCTIONAL)
            SPACE_BAR_BACKGROUND -> view.background = buildKeyCardDrawable(res, KeySlot.SPACEBAR)
            ACTION_KEY_BACKGROUND -> view.background = buildKeyCardDrawable(res, KeySlot.ACTION)
            MORE_SUGGESTIONS_WORD_BACKGROUND -> view.background = buildKeyCardDrawable(res, KeySlot.POPUP_KEY)
            ONE_HANDED_MODE_BUTTON -> {
                val pressedColor = if (isGlassTransparencyActive() || transparencyStyle != KeyboardTransparencyStyle.FROSTED) {
                    ColorUtils.setAlphaComponent(spec.toolbarIcon, 44)
                } else {
                    spec.toolbarBadge
                }
                view.background = buildPressedOverlayDrawable(
                    normalColor = Color.TRANSPARENT,
                    pressedColor = pressedColor,
                    cornerDp = 18f,
                    res = res,
                )
            }
            else -> view.background = ColorDrawable(get(color))
        }
    }

    private fun srcInFilter(@ColorInt colorInt: Int): android.graphics.ColorFilter? =
        iconColorFilters.getOrPut(colorInt) {
            BlendModeColorFilterCompat.createBlendModeColorFilterCompat(colorInt, BlendModeCompat.SRC_IN)
        }

    enum class KeySlot {
        NORMAL,
        FUNCTIONAL,
        SPACEBAR,
        ACTION,
        ACTIVE_SHIFT,
        NUMBER_ROW,
        POPUP_KEY,
    }

    @ColorInt
    fun resolveWireframeOutlineColor(slot: KeySlot = KeySlot.NORMAL): Int {
        val rawBorderColor = when (slot) {
            KeySlot.NORMAL, KeySlot.POPUP_KEY -> spec.keyBorder
            KeySlot.FUNCTIONAL -> spec.functionalBorder
            KeySlot.SPACEBAR -> spec.spacebarBorder
            KeySlot.ACTION -> spec.actionBorder
            KeySlot.ACTIVE_SHIFT -> spec.activeShiftBorder
            KeySlot.NUMBER_ROW -> spec.numberRowBorder ?: spec.keyBorder
        }
        return when {
            spec.isHighContrast -> when {
                rawBorderColor != null -> rawBorderColor
                (spec.keyFill and 0x00FFFFFF) != 0 -> spec.keyFill
                else -> spec.keyText
            }
            spec.isCustomTheme -> {
                if ((slot == KeySlot.ACTIVE_SHIFT || slot == KeySlot.ACTION) && spec.accent != spec.keyBorder) {
                    OneUiKeyboardPalettes.liftAccentForSurface(spec.accent, spec.canvasBackground, 3.0)
                } else {
                    val base = rawBorderColor ?: spec.keyBorder ?: spec.keyText
                    OneUiKeyboardPalettes.liftAccentForSurface(base, spec.canvasBackground, 3.0)
                }
            }
            isDarkSurface -> WIREFRAME_DARK_OUTLINE
            else -> WIREFRAME_LIGHT_OUTLINE
        }
    }

    private fun buildOutlinedKeyDrawable(
        res: android.content.res.Resources,
        slot: KeySlot,
        radiusPx: Float,
        isPressed: Boolean,
    ): Drawable {
        val strokeColor = resolveWireframeOutlineColor(slot)
        if (isPressed) {
            val glowBase = if (spec.isHighContrast) strokeColor else liftedActiveStripAccent
            val fillGlow = ColorUtils.setAlphaComponent(glowBase, 58)
            val strokePx = dpPx(res, 1.5f).coerceAtLeast(2)
            return GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(fillGlow)
                setStroke(strokePx, glowBase)
            }
        }
        val strokeDp = if (spec.isHighContrast) 1.5f else 1.25f
        val strokePx = dpPx(res, strokeDp).coerceAtLeast(1)
        val strokeIsLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(strokeColor, 0xFF)) >= 0.45
        val haloColor = if (strokeIsLight) 0x61000000 else 0x61FFFFFF
        val haloStrokePx = strokePx + dpPx(res, 1.2f).coerceAtLeast(1)
        val haloLayer = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.TRANSPARENT)
            setStroke(haloStrokePx, haloColor)
        }
        val strokeLayer = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.TRANSPARENT)
            setStroke(strokePx, strokeColor)
        }
        return LayerDrawable(arrayOf(haloLayer, strokeLayer))
    }

    private fun buildMinimalKeyDrawable(
        res: android.content.res.Resources,
        radiusPx: Float,
        isPressed: Boolean,
    ): Drawable {
        if (!isPressed) {
            return ColorDrawable(Color.TRANSPARENT)
        }
        val glowBase = if (spec.isHighContrast) spec.keyText else liftedActiveStripAccent
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(ColorUtils.setAlphaComponent(glowBase, 56))
            setStroke(dpPx(res, 1f).coerceAtLeast(1), ColorUtils.setAlphaComponent(glowBase, 155))
        }
    }

    private fun isElevatedPrimarySlot(slot: KeySlot): Boolean =
        slot == KeySlot.NORMAL || slot == KeySlot.SPACEBAR || slot == KeySlot.NUMBER_ROW || slot == KeySlot.POPUP_KEY

    private fun buildKeyCardDrawable(res: android.content.res.Resources, slot: KeySlot): StateListDrawable {
        val (normalColor, pressedColor, rawBorderColor, rawBorderWidthDp) = when (slot) {
            KeySlot.NORMAL -> Quad(spec.keyFill, spec.keyPressedFill, spec.keyBorder, spec.keyBorderWidthDp)
            KeySlot.FUNCTIONAL -> Quad(spec.functionalFill, spec.functionalPressedFill, spec.functionalBorder, spec.functionalBorderWidthDp)
            KeySlot.SPACEBAR -> Quad(spec.spacebarFill, spec.spacebarPressedFill, spec.spacebarBorder, spec.keyBorderWidthDp)
            KeySlot.ACTION -> Quad(spec.actionFill, spec.actionPressedFill, spec.actionBorder, spec.actionBorderWidthDp)
            KeySlot.ACTIVE_SHIFT -> Quad(spec.activeShiftFill, spec.activeShiftPressedFill, spec.activeShiftBorder, spec.activeShiftBorderWidthDp)
            KeySlot.NUMBER_ROW -> Quad(
                spec.numberRowFill ?: spec.keyFill,
                spec.numberRowPressedFill ?: spec.keyPressedFill,
                spec.numberRowBorder ?: spec.keyBorder,
                spec.keyBorderWidthDp,
            )
            KeySlot.POPUP_KEY -> Quad(spec.popupKeyFill, spec.keyPressedFill, spec.keyBorder, spec.keyBorderWidthDp)
        }

        val showBorder = when {
            spec.isHighContrast -> rawBorderColor != null && rawBorderWidthDp > 0f
            effectiveKeyCapStyle == OneUiKeyCapStyle.OUTLINE ||
                effectiveKeyCapStyle == OneUiKeyCapStyle.PILL_OUTLINE -> true
            else -> hasKeyBorders && rawBorderColor != null && rawBorderWidthDp > 0f
        }

        val effectiveBorderColor = when {
            !showBorder -> null
            rawBorderColor != null -> rawBorderColor
            spec.isHighContrast && (slot == KeySlot.ACTION || slot == KeySlot.ACTIVE_SHIFT) -> spec.accent
            else -> spec.keyText
        }

        val effectiveBorderWidthDp = when {
            !showBorder -> 0f
            effectiveKeyCapStyle == OneUiKeyCapStyle.OUTLINE ||
                effectiveKeyCapStyle == OneUiKeyCapStyle.PILL_OUTLINE -> 1.5f
            rawBorderWidthDp > 0f -> rawBorderWidthDp
            else -> 1f
        }

        val normalCard = createKeyCapCard(
            res = res,
            slot = slot,
            fillColor = normalColor,
            borderColor = effectiveBorderColor,
            borderWidthDp = effectiveBorderWidthDp,
            isPressed = false,
        )
        val pressedCard = createKeyCapCard(
            res = res,
            slot = slot,
            fillColor = pressedColor,
            borderColor = effectiveBorderColor,
            borderWidthDp = effectiveBorderWidthDp,
            isPressed = true,
        )

        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_empty, android.R.attr.state_pressed), pressedCard)
            addState(intArrayOf(android.R.attr.state_empty), ColorDrawable(Color.TRANSPARENT))
            addState(intArrayOf(android.R.attr.state_pressed), pressedCard)
            addState(intArrayOf(), normalCard)
        }
    }

    private fun createFaceDrawable(
        res: android.content.res.Resources,
        slot: KeySlot,
        @ColorInt fillColor: Int,
        radiusPx: Float,
        @ColorInt borderColor: Int?,
        borderWidthDp: Float,
        isPressed: Boolean,
        isRestingBorderlessDefault: Boolean,
        style: OneUiKeyCapStyle,
    ): GradientDrawable {
        val isGlass = isGlassTransparencyActive() && !isRestingBorderlessDefault
        val isFrosted = !spec.isHighContrast && (effectiveFillAlphaPercent < 100 || isGlass) && !isRestingBorderlessDefault
        val resolvedStart = if (isRestingBorderlessDefault) {
            Color.TRANSPARENT
        } else {
            applyKeyFillAlpha(fillColor, style)
        }

        val drawable = when {
            !isRestingBorderlessDefault && hasKeyFillGradient -> {
                val baseEnd = if (isElevatedPrimarySlot(slot)) {
                    spec.keyFillGradientEnd!!
                } else {
                    ColorUtils.blendARGB(fillColor, spec.keyFillGradientEnd!!, 0.45f)
                }
                val endForState = if (isPressed) pressShift(baseEnd) else baseEnd
                val resolvedEnd = applyKeyFillAlpha(endForState, style)
                GradientDrawable(
                    gradientOrientation(spec.gradientAngleDegrees),
                    intArrayOf(resolvedStart, resolvedEnd),
                )
            }
            isFrosted -> {
                val topSheenBase = ColorUtils.blendARGB(
                    fillColor,
                    Color.WHITE,
                    if (isDarkSurface) 0.14f else 0.24f,
                )
                val topSheen = applyKeyFillAlpha(topSheenBase, style)
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(topSheen, resolvedStart),
                )
            }
            else -> GradientDrawable().apply {
                setColor(resolvedStart)
            }
        }

        drawable.shape = GradientDrawable.RECTANGLE
        drawable.cornerRadius = radiusPx

        val strokeWidthPx = dpPx(res, if (borderWidthDp > 0f) borderWidthDp else 1f).coerceAtLeast(1)
        when {
            isGlass -> {
                if (effectiveSurfaceGlassAlphaPercent > 0) {
                    // Fade etched frosted-glass rim smoothly to 0 at 0% so 0% Frosted has zero leftover boxes.
                    val rimFactor = (effectiveSurfaceGlassAlphaPercent / 25f).coerceIn(0f, 1f)
                    val rimAlpha = (175f * rimFactor).toInt().coerceIn(0, 175)
                    if (rimAlpha > 0) {
                        val baseRim = borderColor ?: if (isDarkSurface) Color.WHITE else 0xFF334155.toInt()
                        val rimColor = ColorUtils.setAlphaComponent(baseRim, rimAlpha)
                        drawable.setStroke(dpPx(res, 1f).coerceAtLeast(1), rimColor)
                    }
                }
            }
            isFrosted -> {
                val rimColor = if (isDarkSurface) 0x52FFFFFF else 0x4564748B
                drawable.setStroke(dpPx(res, 1f).coerceAtLeast(1), rimColor)
            }
            !isRestingBorderlessDefault && borderColor != null && borderWidthDp > 0f -> {
                val resolvedBorderColor = if (
                    !spec.isHighContrast &&
                    (isDarkSurface || spec.isCustomTheme) &&
                    style != OneUiKeyCapStyle.OUTLINE &&
                    style != OneUiKeyCapStyle.PILL_OUTLINE
                ) {
                    val softenedAlpha = (Color.alpha(borderColor) * 0.30f).toInt().coerceIn(0x40, 0x59)
                    ColorUtils.setAlphaComponent(borderColor, softenedAlpha)
                } else {
                    borderColor
                }
                drawable.setStroke(strokeWidthPx, resolvedBorderColor)
            }
        }
        return drawable
    }

    private fun createKeyCapCard(
        res: android.content.res.Resources,
        slot: KeySlot,
        @ColorInt fillColor: Int,
        @ColorInt borderColor: Int?,
        borderWidthDp: Float,
        isPressed: Boolean,
    ): Drawable {
        val radiusPx = dp(
            res,
            when (effectiveKeyCapStyle) {
                OneUiKeyCapStyle.PILL_FILLED, OneUiKeyCapStyle.PILL_OUTLINE -> 20f
                else -> 6.5f
            },
        )

        if (slot != KeySlot.POPUP_KEY) {
            when (transparencyStyle) {
                KeyboardTransparencyStyle.OUTLINED -> {
                    return InsetDrawable(buildOutlinedKeyDrawable(res, slot, radiusPx, isPressed), 0)
                }
                KeyboardTransparencyStyle.MINIMAL -> {
                    return InsetDrawable(buildMinimalKeyDrawable(res, radiusPx, isPressed), 0)
                }
                KeyboardTransparencyStyle.FROSTED -> {
                    if (!spec.isHighContrast && effectiveSurfaceGlassAlphaPercent <= 0) {
                        return InsetDrawable(buildMinimalKeyDrawable(res, radiusPx, isPressed), 0)
                    }
                }
            }
        }

        val isRestingBorderlessDefault =
            !isPressed &&
                !spec.isHighContrast &&
                !spec.forceBorders &&
                !hasKeyBorders &&
                effectiveKeyCapStyle == OneUiKeyCapStyle.DEFAULT &&
                (slot == KeySlot.NORMAL || slot == KeySlot.FUNCTIONAL || slot == KeySlot.NUMBER_ROW)

        val allowElevationLip = transparencyStyle == KeyboardTransparencyStyle.FROSTED &&
            effectiveSurfaceGlassAlphaPercent >= 45

        val card: Drawable = when (effectiveKeyCapStyle) {
            OneUiKeyCapStyle.SOFT_DEPTH -> {
                val topShape = createFaceDrawable(
                    res = res,
                    slot = slot,
                    fillColor = fillColor,
                    radiusPx = radiusPx,
                    borderColor = borderColor,
                    borderWidthDp = borderWidthDp,
                    isPressed = isPressed,
                    isRestingBorderlessDefault = false,
                    style = OneUiKeyCapStyle.SOFT_DEPTH,
                )
                if (isPressed || !allowElevationLip) {
                    topShape
                } else {
                    val bottomInsetPx = dpPx(res, 1.5f).coerceAtLeast(1)
                    val lipColor = ColorUtils.blendARGB(fillColor, Color.BLACK, 0.32f)
                    val lipShape = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radiusPx
                        setColor(applyKeyFillAlpha(lipColor, OneUiKeyCapStyle.DEFAULT))
                    }
                    val addTopHighlight = !spec.isHighContrast && hasKeyBorders && (isDarkSurface || spec.isCustomTheme)
                    buildElevatedKeyCard(res, lipShape, topShape, radiusPx, bottomInsetPx, addTopHighlight)
                }
            }

            OneUiKeyCapStyle.GLASS -> {
                val specularColor = ColorUtils.setAlphaComponent(borderColor ?: Color.WHITE, 72)
                createFaceDrawable(
                    res = res,
                    slot = slot,
                    fillColor = fillColor,
                    radiusPx = radiusPx,
                    borderColor = specularColor,
                    borderWidthDp = 1f,
                    isPressed = isPressed,
                    isRestingBorderlessDefault = false,
                    style = OneUiKeyCapStyle.GLASS,
                ).apply {
                    setStroke(dpPx(res, 1f).coerceAtLeast(1), specularColor)
                }
            }

            OneUiKeyCapStyle.BOTTOM_BORDER -> {
                val barColor = when {
                    spec.isHighContrast && (slot == KeySlot.ACTION || slot == KeySlot.ACTIVE_SHIFT) -> spec.accent
                    borderColor != null -> borderColor
                    else -> spec.functionalBorder ?: spec.keyBorder ?: spec.accent
                }
                val barShape = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(barColor)
                }
                val faceShape = createFaceDrawable(
                    res = res,
                    slot = slot,
                    fillColor = fillColor,
                    radiusPx = radiusPx,
                    borderColor = null,
                    borderWidthDp = 0f,
                    isPressed = isPressed,
                    isRestingBorderlessDefault = false,
                    style = OneUiKeyCapStyle.BOTTOM_BORDER,
                )
                LayerDrawable(arrayOf(barShape, faceShape)).apply {
                    setLayerInset(1, 0, 0, 0, dpPx(res, 2f).coerceAtLeast(2))
                }
            }

            OneUiKeyCapStyle.OUTLINE, OneUiKeyCapStyle.PILL_OUTLINE -> {
                val outlineFillAlpha = if (isPressed) 110 else 36
                val outlineStrokeColor = borderColor ?: spec.keyText
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(ColorUtils.setAlphaComponent(fillColor, outlineFillAlpha))
                    setStroke(dpPx(res, borderWidthDp.coerceAtLeast(1.5f)).coerceAtLeast(2), outlineStrokeColor)
                }
            }

            OneUiKeyCapStyle.PILL_FILLED -> {
                createFaceDrawable(
                    res = res,
                    slot = slot,
                    fillColor = fillColor,
                    radiusPx = radiusPx,
                    borderColor = borderColor,
                    borderWidthDp = borderWidthDp,
                    isPressed = isPressed,
                    isRestingBorderlessDefault = false,
                    style = OneUiKeyCapStyle.PILL_FILLED,
                )
            }

            OneUiKeyCapStyle.DEFAULT -> {
                val faceShape = createFaceDrawable(
                    res = res,
                    slot = slot,
                    fillColor = fillColor,
                    radiusPx = radiusPx,
                    borderColor = borderColor,
                    borderWidthDp = borderWidthDp,
                    isPressed = isPressed,
                    isRestingBorderlessDefault = isRestingBorderlessDefault,
                    style = OneUiKeyCapStyle.DEFAULT,
                )
                // K2.4A: Subtle 2-layer elevation on letter/number/spacebar keys when borders enabled;
                // suppressed in Outlined/Minimal or translucent Frosted < 45% to keep glass crisp.
                val shouldAddElevationLip =
                    allowElevationLip &&
                        !spec.isHighContrast &&
                        hasKeyBorders &&
                        !isPressed &&
                        isElevatedPrimarySlot(slot)
                if (shouldAddElevationLip) {
                    val bottomInsetPx = dpPx(res, 1f).coerceAtLeast(1)
                    val lipBlend = if (isDarkSurface) 0.42f else 0.16f
                    val lipColor = ColorUtils.blendARGB(fillColor, Color.BLACK, lipBlend)
                    val lipShape = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radiusPx
                        setColor(applyKeyFillAlpha(lipColor, OneUiKeyCapStyle.DEFAULT))
                    }
                    val addTopHighlight = isDarkSurface || spec.isCustomTheme
                    buildElevatedKeyCard(res, lipShape, faceShape, radiusPx, bottomInsetPx, addTopHighlight)
                } else {
                    faceShape
                }
            }
        }

        return InsetDrawable(card, 0)
    }

    private fun buildElevatedKeyCard(
        res: android.content.res.Resources,
        lipShape: GradientDrawable,
        faceShape: GradientDrawable,
        radiusPx: Float,
        bottomInsetPx: Int,
        addTopHighlight: Boolean,
    ): LayerDrawable {
        if (!addTopHighlight) {
            return LayerDrawable(arrayOf(lipShape, faceShape)).apply {
                setLayerInset(1, 0, 0, 0, bottomInsetPx)
            }
        }
        val highlightColor = if (isDarkSurface) 0x1EFFFFFF else 0x38FFFFFF
        val topHighlightShape = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(highlightColor)
        }
        val topInsetPx = dpPx(res, 1f).coerceAtLeast(1)
        return LayerDrawable(arrayOf(lipShape, topHighlightShape, faceShape)).apply {
            setLayerInset(1, 0, 0, 0, bottomInsetPx)
            setLayerInset(2, 0, topInsetPx, 0, bottomInsetPx)
        }
    }

    @ColorInt
    private fun applyKeyFillAlpha(@ColorInt color: Int, style: OneUiKeyCapStyle): Int {
        if (transparencyStyle != KeyboardTransparencyStyle.FROSTED) return Color.TRANSPARENT
        if (spec.isHighContrast) return color
        val basePercent = when (style) {
            OneUiKeyCapStyle.GLASS -> minOf(effectiveFillAlphaPercent, 82)
            else -> effectiveFillAlphaPercent
        }
        val combinedPercent = if (isGlassTransparencyActive()) {
            ((basePercent * effectiveSurfaceGlassAlphaPercent) / 100f).toInt().coerceIn(0, 100)
        } else {
            basePercent
        }
        if (combinedPercent <= 0) return Color.TRANSPARENT
        if (combinedPercent >= 100) return color
        val alpha = ((Color.alpha(color) * combinedPercent) / 100f).toInt().coerceIn(0, 255)
        return ColorUtils.setAlphaComponent(color, alpha)
    }

    private fun buildPressedOverlayDrawable(
        @ColorInt normalColor: Int,
        @ColorInt pressedColor: Int,
        cornerDp: Float,
        res: android.content.res.Resources,
    ): StateListDrawable {
        val radius = dp(res, cornerDp)
        val normal = if (normalColor == Color.TRANSPARENT) {
            ColorDrawable(Color.TRANSPARENT)
        } else {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(normalColor)
            }
        }
        val pressed = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(pressedColor)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    @ColorInt
    private fun pressShift(@ColorInt color: Int): Int {
        val isDark = ColorUtils.calculateLuminance(color) < 0.35
        return if (isDark) {
            ColorUtils.blendARGB(color, Color.WHITE, 0.16f)
        } else {
            ColorUtils.blendARGB(color, Color.BLACK, 0.14f)
        }
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun dp(res: android.content.res.Resources, dpValue: Float): Float =
        dpValue * res.displayMetrics.density

    private fun dpPx(res: android.content.res.Resources, dpValue: Float): Int =
        (dpValue * res.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val WIREFRAME_DARK_OUTLINE = 0xF2FFFFFF.toInt()
        const val WIREFRAME_LIGHT_OUTLINE = 0xEB1F2937.toInt()

        fun gradientOrientation(angleDegrees: Int): GradientDrawable.Orientation =
            when (CustomThemeColors.normalizeGradientAngle(angleDegrees)) {
                45 -> GradientDrawable.Orientation.TL_BR
                90 -> GradientDrawable.Orientation.TOP_BOTTOM
                135 -> GradientDrawable.Orientation.BL_TR
                else -> GradientDrawable.Orientation.LEFT_RIGHT
            }
    }
}
