/*
 * Copyright (C) 2010 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.keyboard;

import static helium314.keyboard.keyboard.KeyboardTheme.STYLE_ROUNDED;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Paint.Align;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.NinePatchDrawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.yeshua.rhemacadence.keyboard.OneUiKeyCapStyle;
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors;

import helium314.keyboard.keyboard.emoji.EmojiPageKeyboardView;
import helium314.keyboard.keyboard.internal.KeyDrawParams;
import helium314.keyboard.keyboard.internal.KeyVisualAttributes;
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode;
import helium314.keyboard.latin.R;
import helium314.keyboard.latin.common.ColorType;
import helium314.keyboard.latin.common.Colors;
import helium314.keyboard.latin.common.Constants;
import helium314.keyboard.latin.common.StringUtilsKt;
import helium314.keyboard.latin.settings.Settings;
import helium314.keyboard.latin.settings.SettingsValues;
import helium314.keyboard.latin.suggestions.MoreSuggestions;
import helium314.keyboard.latin.suggestions.MoreSuggestionsView;
import helium314.keyboard.latin.utils.TypefaceUtils;

import java.util.HashSet;

/** A view that renders a virtual {@link Keyboard}. */
// todo: this ThemeStyle-dependent stuff really should not be in here!
public class KeyboardView extends View {
    // XML attributes
    private final KeyVisualAttributes mKeyVisualAttributes;
    // Default keyLabelFlags from {@link KeyboardTheme}.
    // Currently only "alignHintLabelToBottom" is supported.
    private final int mDefaultKeyLabelFlags;
    private final float mKeyHintLetterPadding;
    private final String mKeyPopupHintLetter;
    private final float mKeyPopupHintLetterPadding;
    private final float mKeyShiftedLetterHintPadding;
    private final float mKeyTextShadowRadius;
    private final float mVerticalCorrection;
    private Drawable mKeyBackground;
    private Drawable mFunctionalKeyBackground;
    private Drawable mActionKeyBackground;
    private Drawable mSpacebarBackground;
    @Nullable
    private Drawable mActiveShiftKeyBackground;
    @Nullable
    private Drawable mNumberRowKeyBackground;
    private final float mSpacebarIconWidthRatio;
    private final Rect mKeyBackgroundPadding = new Rect();
    private static final float KET_TEXT_SHADOW_RADIUS_DISABLED = -1.0f;
    protected Colors mColors;
    private float mKeyScaleForText;
    protected float mFontSizeMultiplier;
    protected float mHintFontSizeMultiplier;

    // The maximum key label width in the proportion to the key width.
    private static final float MAX_LABEL_RATIO = 0.90f;

    // Main keyboard
    // TODO: Consider having a dummy keyboard object to make this @NonNull
    @Nullable
    private Keyboard mKeyboard;
    @NonNull
    private final KeyDrawParams mKeyDrawParams = new KeyDrawParams();

    // Drawing
    /** True if all keys should be drawn */
    private boolean mInvalidateAllKeys;
    /** The keys that should be drawn */
    private final HashSet<Key> mInvalidatedKeys = new HashSet<>();
    /** The working rectangle for clipping */
    private final Rect mClipRect = new Rect();
    /** The keyboard bitmap buffer for faster updates */
    private Bitmap mOffscreenBuffer;
    /** Flag for whether the key hints should be displayed */
    private boolean mShowsHints;
    /** Scale for downscaling icons and fixed size backgrounds if keyboard height is set below 80% */
    private float mIconScaleFactor;
    /** The canvas for the above mutable keyboard bitmap */
    @NonNull
    private final Canvas mOffscreenCanvas = new Canvas();
    @NonNull
    private final Paint mPaint = new Paint();
    private final Paint.FontMetrics mFontMetrics = new Paint.FontMetrics();
    @NonNull
    private final Paint mAccentGlowFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    @NonNull
    private final Paint mAccentGlowStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    @NonNull
    private final RectF mAccentGlowRect = new RectF();

    public KeyboardView(final Context context, final AttributeSet attrs) {
        this(context, attrs, R.attr.keyboardViewStyle);
    }

    public KeyboardView(final Context context, final AttributeSet attrs, final int defStyle) {
        super(context, attrs, defStyle);
        mColors = Settings.getValues().mColors;

        final TypedArray keyboardViewAttr = context.obtainStyledAttributes(attrs,
                R.styleable.KeyboardView, defStyle, R.style.KeyboardView);
        if (this instanceof MoreSuggestionsView)
            mKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.MORE_SUGGESTIONS_WORD_BACKGROUND);
        else if (this instanceof PopupKeysKeyboardView)
            mKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.POPUP_KEYS_BACKGROUND);
        else
            mKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.KEY_BACKGROUND);
        mKeyBackground.getPadding(mKeyBackgroundPadding);
        mFunctionalKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.FUNCTIONAL_KEY_BACKGROUND);
        mSpacebarBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.SPACE_BAR_BACKGROUND);
        if (this instanceof PopupKeysKeyboardView)
            mActionKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.ACTION_KEY_POPUP_KEYS_BACKGROUND);
        else
            mActionKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.ACTION_KEY_BACKGROUND);
        mActiveShiftKeyBackground = mColors.selectActiveShiftBackground(context);
        mNumberRowKeyBackground = mColors.selectNumberRowKeyBackground(context);

        mSpacebarIconWidthRatio = keyboardViewAttr.getFloat(
                R.styleable.KeyboardView_spacebarIconWidthRatio, 1.0f);
        mKeyHintLetterPadding = keyboardViewAttr.getDimension(
                R.styleable.KeyboardView_keyHintLetterPadding, 0.0f);
        mKeyPopupHintLetter = Settings.getValues().mShowsPopupHints
                ? keyboardViewAttr.getString(R.styleable.KeyboardView_keyPopupHintLetter)
                : "";
        mKeyPopupHintLetterPadding = keyboardViewAttr.getDimension(
                R.styleable.KeyboardView_keyPopupHintLetterPadding, 0.0f);
        mKeyShiftedLetterHintPadding = keyboardViewAttr.getDimension(
                R.styleable.KeyboardView_keyShiftedLetterHintPadding, 0.0f);
        mKeyTextShadowRadius = keyboardViewAttr.getFloat(
                R.styleable.KeyboardView_keyTextShadowRadius, KET_TEXT_SHADOW_RADIUS_DISABLED);
        mVerticalCorrection = keyboardViewAttr.getDimension(
                R.styleable.KeyboardView_verticalCorrection, 0.0f);
        keyboardViewAttr.recycle();

        final TypedArray keyAttr = context.obtainStyledAttributes(attrs,
                R.styleable.Keyboard_Key, defStyle, R.style.KeyboardView);
        mDefaultKeyLabelFlags = keyAttr.getInt(R.styleable.Keyboard_Key_keyLabelFlags, 0);
        mKeyVisualAttributes = KeyVisualAttributes.newInstance(keyAttr);
        keyAttr.recycle();

        mPaint.setAntiAlias(true);
        mAccentGlowFillPaint.setStyle(Paint.Style.FILL);
        mAccentGlowStrokePaint.setStyle(Paint.Style.STROKE);
        mAccentGlowStrokePaint.setStrokeWidth(1.5f * context.getResources().getDisplayMetrics().density);
        setFitsSystemWindows(true);
    }

    @Nullable
    public KeyVisualAttributes getKeyVisualAttribute() {
        return mKeyVisualAttributes;
    }

    /**
     * Re-applies active [Colors] (e.g. frosted-glass transparency slider changes) in place
     * without tearing down the InputView or dismissing overlays.
     */
    public void refreshColorsInPlace(@NonNull final Colors colors) {
        mColors = colors;
        final Context context = getContext();
        final TypedArray keyboardViewAttr = context.obtainStyledAttributes(
                null, R.styleable.KeyboardView, R.attr.keyboardViewStyle, R.style.KeyboardView);
        try {
            if (this instanceof MoreSuggestionsView) {
                mKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.MORE_SUGGESTIONS_WORD_BACKGROUND);
            } else if (this instanceof PopupKeysKeyboardView) {
                mKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.POPUP_KEYS_BACKGROUND);
            } else {
                mKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.KEY_BACKGROUND);
            }
            mKeyBackground.getPadding(mKeyBackgroundPadding);
            mFunctionalKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.FUNCTIONAL_KEY_BACKGROUND);
            mSpacebarBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.SPACE_BAR_BACKGROUND);
            if (this instanceof PopupKeysKeyboardView) {
                mActionKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.ACTION_KEY_POPUP_KEYS_BACKGROUND);
            } else {
                mActionKeyBackground = mColors.selectAndColorDrawable(keyboardViewAttr, ColorType.ACTION_KEY_BACKGROUND);
            }
            mActiveShiftKeyBackground = mColors.selectActiveShiftBackground(context);
            mNumberRowKeyBackground = mColors.selectNumberRowKeyBackground(context);
        } finally {
            keyboardViewAttr.recycle();
        }
        if (mOffscreenBuffer != null) {
            mOffscreenBuffer.eraseColor(Color.TRANSPARENT);
        }
        invalidateAllKeys();
    }

    private static void blendAlpha(@NonNull final Paint paint, final int alpha) {
        final int color = paint.getColor();
        paint.setARGB((paint.getAlpha() * alpha) / Constants.Color.ALPHA_OPAQUE,
                Color.red(color), Color.green(color), Color.blue(color));
    }

    public void setHardwareAcceleratedDrawingEnabled(final boolean enabled) {
        if (!enabled) return;
        // TODO: Should use LAYER_TYPE_SOFTWARE when hardware acceleration is off?
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    /**
     * Attaches a keyboard to this view. The keyboard can be switched at any time and the
     * view will re-layout itself to accommodate the keyboard.
     * @see Keyboard
     * @see #getKeyboard()
     * @param keyboard the keyboard to display in this view
     */
    public void setKeyboard(@NonNull final Keyboard keyboard) {
        if (keyboard instanceof MoreSuggestions) {
            mColors.setBackground(this, ColorType.MORE_SUGGESTIONS_BACKGROUND);
        } else if (keyboard instanceof PopupKeysKeyboard) {
            mColors.setBackground(this, ColorType.POPUP_KEYS_BACKGROUND);
        } else {
            // actual background color/drawable is applied to main_keyboard_frame
            setBackgroundColor(Color.TRANSPARENT);
        }

        mKeyboard = keyboard;
        mKeyScaleForText = (float) Math.sqrt(1 / Settings.getValues().mKeyboardHeightScale);
        int scale = Math.min(2 * keyboard.mMostCommonKeyWidth, keyboard.mMostCommonKeyHeight - keyboard.mVerticalGap);
        int scaledKeySize = (int) (scale * mKeyScaleForText);
        mKeyDrawParams.updateParams(scaledKeySize, mKeyVisualAttributes);
        mKeyDrawParams.updateParams(scaledKeySize, keyboard.mKeyVisualAttributes);
        invalidateAllKeys();
        requestLayout();
        mFontSizeMultiplier = mKeyboard.mId.getElement().isEmojiLayout()
                // In the case of EmojiKeyFit, the size of emojis is taken care of by the size of the keys
                ? (Settings.getValues().mEmojiKeyFit ? 1 : Settings.getValues().mFontSizeMultiplierEmoji)
                : Settings.getValues().mFontSizeMultiplier;
        mHintFontSizeMultiplier = Settings.getValues().mHintFontSizeMultiplier;
    }

    /**
     * Returns the current keyboard being displayed by this view.
     * @return the currently attached keyboard
     * @see #setKeyboard(Keyboard)
     */
    @Nullable
    public Keyboard getKeyboard() {
        return mKeyboard;
    }

    protected float getVerticalCorrection() {
        return mVerticalCorrection;
    }

    @NonNull
    protected KeyDrawParams getKeyDrawParams() {
        return mKeyDrawParams;
    }

    protected void updateKeyDrawParams(final int keyHeight) {
        mKeyDrawParams.updateParams(keyHeight, mKeyVisualAttributes);
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec) {
        final Keyboard keyboard = getKeyboard();
        if (keyboard == null) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        // The main keyboard expands to the entire this {@link KeyboardView}.
        final int width = keyboard.mOccupiedWidth + getPaddingLeft() + getPaddingRight();
        final int height = keyboard.mOccupiedHeight + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(@NonNull final Canvas canvas) {
        super.onDraw(canvas);
        if (canvas.isHardwareAccelerated()) {
            onDrawKeyboard(canvas);
            return;
        }

        final boolean bufferNeedsUpdates = mInvalidateAllKeys || !mInvalidatedKeys.isEmpty();
        if (bufferNeedsUpdates || mOffscreenBuffer == null) {
            if (maybeAllocateOffscreenBuffer()) {
                mInvalidateAllKeys = true;
                // TODO: Stop using the offscreen canvas even when in software rendering
                mOffscreenCanvas.setBitmap(mOffscreenBuffer);
            }
            onDrawKeyboard(mOffscreenCanvas);
        }
        canvas.drawBitmap(mOffscreenBuffer, 0.0f, 0.0f, null);
    }

    private boolean maybeAllocateOffscreenBuffer() {
        final int width = getWidth();
        final int height = getHeight();
        if (width == 0 || height == 0) {
            return false;
        }
        if (mOffscreenBuffer != null && mOffscreenBuffer.getWidth() == width
                && mOffscreenBuffer.getHeight() == height) {
            return false;
        }
        freeOffscreenBuffer();
        mOffscreenBuffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        return true;
    }

    private void freeOffscreenBuffer() {
        mOffscreenCanvas.setBitmap(null);
        mOffscreenCanvas.setMatrix(null);
        if (mOffscreenBuffer != null) {
            mOffscreenBuffer.recycle();
            mOffscreenBuffer = null;
        }
    }

    private void onDrawKeyboard(@NonNull final Canvas canvas) {
        final Keyboard keyboard = getKeyboard();
        if (keyboard == null) {
            return;
        }

        mShowsHints = Settings.getValues().mShowsHints;
        final float scale = Settings.getValues().mKeyboardHeightScale;
        mIconScaleFactor = scale < 0.8f ? scale + 0.2f : 1f;
        final Paint paint = mPaint;
        final Drawable background = getBackground();
        // Calculate clip region and set.
        final boolean drawAllKeys = mInvalidateAllKeys || mInvalidatedKeys.isEmpty();
        final boolean isHardwareAccelerated = canvas.isHardwareAccelerated();
        // TODO: Confirm if it's really required to draw all keys when hardware acceleration is on.
        if (drawAllKeys || isHardwareAccelerated) {
            if (!isHardwareAccelerated && background != null) {
                // Need to draw keyboard background on {@link #mOffscreenBuffer}.
                canvas.drawColor(Color.BLACK, PorterDuff.Mode.CLEAR);
                background.draw(canvas);
            }
            // Draw all keys.
            for (final Key key : keyboard.getSortedKeys()) {
                onDrawKey(key, canvas, paint);
            }
        } else {
            for (final Key key : mInvalidatedKeys) {
                if (!keyboard.hasKey(key)) {
                    continue;
                }
                if (background != null) {
                    // Need to redraw key's background on {@link #mOffscreenBuffer}.
                    final int x = key.getX() + getPaddingLeft();
                    final int y = key.getY() + getPaddingTop();
                    mClipRect.set(x, y, x + key.getWidth(), y + key.getHeight());
                    canvas.save();
                    canvas.clipRect(mClipRect);
                    canvas.drawColor(Color.BLACK, PorterDuff.Mode.CLEAR);
                    background.draw(canvas);
                    canvas.restore();
                }
                onDrawKey(key, canvas, paint);
            }
        }

        mInvalidatedKeys.clear();
        mInvalidateAllKeys = false;
    }

    private void onDrawKey(@NonNull final Key key, @NonNull final Canvas canvas,
            @NonNull final Paint paint) {
        final int keyDrawX = key.getDrawX() + getPaddingLeft();
        final int keyDrawY = key.getY() + getPaddingTop();
        canvas.translate(keyDrawX, keyDrawY);

        final KeyVisualAttributes attr = key.getVisualAttributes();
        // don't use the raw key height, linear font scaling with height is too extreme
        final KeyDrawParams params = mKeyDrawParams.mayCloneAndUpdateParams((int) (key.getHeight() * mKeyScaleForText), attr);
        params.mAnimAlpha = Constants.Color.ALPHA_OPAQUE;

        if (!key.isSpacer()) {
            final Keyboard keyboard = getKeyboard();
            final Drawable background;
            if (mActiveShiftKeyBackground != null
                    && key.isShift()
                    && keyboard != null
                    && keyboard.mId.getElement().isAlphabetShifted()) {
                mActiveShiftKeyBackground.setState(key.getCurrentDrawableState());
                background = mActiveShiftKeyBackground;
            } else if (mNumberRowKeyBackground != null && isNumberRowKey(key, keyboard)) {
                mNumberRowKeyBackground.setState(key.getCurrentDrawableState());
                background = mNumberRowKeyBackground;
            } else if (mColors.useNormalKeyStyleForPunctuation() && isCommaOrPeriodKey(key)) {
                mKeyBackground.setState(key.getCurrentDrawableState());
                background = mKeyBackground;
            } else {
                background = key.selectBackgroundDrawable(
                        mKeyBackground, mFunctionalKeyBackground, mSpacebarBackground, mActionKeyBackground);
            }
            onDrawKeyBackground(key, canvas, background);
            onDrawKeyAccentGlow(key, canvas);
        }
        onDrawKeyTopVisuals(key, canvas, paint, params);

        canvas.translate(-keyDrawX, -keyDrawY);
    }

    private static boolean isNumberRowKey(@NonNull final Key key, @Nullable final Keyboard keyboard) {
        return keyboard != null
                && keyboard.mId.getNumberRowEnabled()
                && keyboard.mId.getElement().isAlphabet()
                && key.getBackgroundType() == Key.BACKGROUND_TYPE_NORMAL
                && key.getCode() >= '0'
                && key.getCode() <= '9'
                && key.getY() < keyboard.mMostCommonKeyHeight;
    }

    private static boolean isCommaOrPeriodKey(@NonNull final Key key) {
        final int code = key.getCode();
        return (code == ',' || code == '.') && key.hasFunctionalBackground();
    }

    // Draw key background.
    protected void onDrawKeyBackground(@NonNull final Key key, @NonNull final Canvas canvas,
            @NonNull final Drawable background) {
        final int keyWidth = key.getDrawWidth();
        final int keyHeight = key.getHeight();
        final int bgWidth, bgHeight, bgX, bgY;
        if (key.needsToKeepBackgroundAspectRatio(mDefaultKeyLabelFlags)
                // HACK: To disable expanding normal/functional key background.
                && !key.hasCustomActionLabel()
                && background.getIntrinsicWidth() > 0
                && background.getIntrinsicHeight() > 0) {
            bgWidth = (int) (background.getIntrinsicWidth() * mIconScaleFactor);
            bgHeight = (int) (background.getIntrinsicHeight() * mIconScaleFactor);
            bgX = (keyWidth - bgWidth) / 2;
            bgY = (keyHeight - bgHeight) / 2;
        } else {
            final Rect padding = mKeyBackgroundPadding;
            bgWidth = keyWidth + padding.left + padding.right;
            bgHeight = keyHeight + padding.top + padding.bottom;
            bgY = -padding.top;
            bgX = -padding.left;
        }
        background.setBounds(0, 0, bgWidth, bgHeight);
        canvas.translate(bgX, bgY);
        background.draw(canvas);
        canvas.translate(-bgX, -bgY);
    }

    protected float getKeyAccentGlowAlpha(@NonNull final Key key) {
        return 0f;
    }

    private void onDrawKeyAccentGlow(@NonNull final Key key, @NonNull final Canvas canvas) {
        final SettingsValues sv = Settings.getValues();
        if (sv == null || !sv.mKeyPressAccentGlow) {
            return;
        }
        if (mColors instanceof OneUiKeyboardColors oneUi && oneUi.getSpec().isHighContrast()) {
            return;
        }
        final float glowAlpha = getKeyAccentGlowAlpha(key);
        if (glowAlpha <= 0f) {
            return;
        }
        final int accent = mColors.get(ColorType.GESTURE_TRAIL);
        final float density = getResources().getDisplayMetrics().density;
        boolean isPill = false;
        if (mColors instanceof OneUiKeyboardColors oneUi) {
            final OneUiKeyCapStyle capStyle = oneUi.getEffectiveKeyCapStyle();
            isPill = capStyle == OneUiKeyCapStyle.PILL_FILLED || capStyle == OneUiKeyCapStyle.PILL_OUTLINE;
        }
        final float cornerRadius = (isPill ? 20f : 6.5f) * density;
        final float halfStroke = mAccentGlowStrokePaint.getStrokeWidth() * 0.5f;
        mAccentGlowRect.set(
                halfStroke,
                halfStroke,
                key.getDrawWidth() - halfStroke,
                key.getHeight() - halfStroke
        );
        final int fillAlpha = Math.max(0, Math.min(255, Math.round(255f * 0.18f * glowAlpha)));
        final int strokeAlpha = Math.max(0, Math.min(255, Math.round(255f * 0.55f * glowAlpha)));
        mAccentGlowFillPaint.setColor(ColorUtils.setAlphaComponent(accent, fillAlpha));
        mAccentGlowStrokePaint.setColor(ColorUtils.setAlphaComponent(accent, strokeAlpha));
        canvas.drawRoundRect(mAccentGlowRect, cornerRadius, cornerRadius, mAccentGlowFillPaint);
        canvas.drawRoundRect(mAccentGlowRect, cornerRadius, cornerRadius, mAccentGlowStrokePaint);
    }

    // Draw key top visuals.
    protected void onDrawKeyTopVisuals(@NonNull final Key key, @NonNull final Canvas canvas,
            @NonNull final Paint paint, @NonNull final KeyDrawParams params) {
        final int keyWidth = key.getDrawWidth();
        final int keyHeight = key.getHeight();
        final float centerX = keyWidth * 0.5f;
        final float centerY = keyHeight * 0.5f;

        // Draw key label.
        final Keyboard keyboard = getKeyboard();
        final Drawable icon = (keyboard == null) ? null
                : key.getIcon(keyboard.mIconsSet, params.mAnimAlpha);
        float labelX = centerX;
        float labelBaseline = centerY;
        final String label = key.getLabel();
        if (label != null) {
            paint.setTypeface(KeyboardTypeface.resolve(label, key.selectTypeface(params)));
            float textSize = key.selectTextSize(params) * mFontSizeMultiplier;
            if (this instanceof EmojiPageKeyboardView) {
                final float emojiMultiplier = Settings.getValues() != null
                        ? Settings.getValues().mFontSizeMultiplierEmoji
                        : 1.0f;
                if (Settings.getValues() != null && Settings.getValues().mEmojiKeyFit && emojiMultiplier > 1.0f) {
                    // Gently boost glyph size toward user's tier even if cell height was clamped on short keyboards.
                    textSize *= (float) Math.pow(emojiMultiplier, 0.25);
                }
                final float maxEmojiSize = Math.min(keyWidth * 0.76f, keyHeight * 0.74f);
                if (maxEmojiSize > 0f && textSize > maxEmojiSize) {
                    textSize = maxEmojiSize;
                }
            }
            paint.setTextSize(textSize);
            final float labelCharWidth = TypefaceUtils.getReferenceCharWidth(paint);

            // Optical vertical label text alignment across any active system font (including FlipFonts).
            paint.getFontMetrics(mFontMetrics);
            labelBaseline = centerY - (mFontMetrics.ascent + mFontMetrics.descent) * 0.5f;

            // Horizontal label text alignment
            if (key.isAlignLabelOffCenter() && mShowsHints) {
                // The label is placed off center of the key. Currently used only on "phone number" layout
                // to have letter hints shown nicely. We don't want to align it off center if hints are off.
                // use a non-negative number to avoid label starting left of the letter for high keyboard scale on holo phone layout
                labelX = Math.max(0f, centerX + params.mLabelOffCenterRatio * labelCharWidth);
                paint.setTextAlign(Align.LEFT);
            } else {
                labelX = centerX;
                paint.setTextAlign(Align.CENTER);
            }
            if (key.needsAutoXScale()) {
                final int width;
                if (key.needsToKeepBackgroundAspectRatio(mDefaultKeyLabelFlags)) {
                    // make sure the text stays inside bounds of background drawable
                    Drawable bg = key.selectBackgroundDrawable(mKeyBackground, mFunctionalKeyBackground, mSpacebarBackground, mActionKeyBackground);
                    int boundMin = Math.min(bg.getBounds().bottom, bg.getBounds().right);
                    width = boundMin > 0 ? boundMin : keyWidth;
                } else width = keyWidth;
                final float ratio = Math.min(1.0f, (width * MAX_LABEL_RATIO) / TypefaceUtils.getStringWidth(label, paint));
                if (key.needsAutoScale()) {
                    final float autoSize = paint.getTextSize() * ratio;
                    paint.setTextSize(autoSize);
                } else {
                    paint.setTextScaleX(ratio);
                }
            }

            if (key.isEnabled()) {
                if (StringUtilsKt.isEmoji(label))
                    paint.setColor(key.selectTextColor(params) | 0xFF000000); // ignore alpha for emojis (though actually color isn't applied anyway and we could just set white)
                else if (key.hasActionKeyBackground())
                    paint.setColor(mColors.get(ColorType.ACTION_KEY_ICON));
                else if (this instanceof EmojiPageKeyboardView)
                    paint.setColor(mColors.get(ColorType.EMOJI_KEY_TEXT));
                else if (this instanceof PopupKeysKeyboardView)
                    paint.setColor(mColors.get(ColorType.POPUP_KEY_TEXT));
                else if (mColors.getNumberRowTextColor() != null && isNumberRowKey(key, keyboard))
                    paint.setColor(mColors.getNumberRowTextColor());
                else if (mColors.useNormalKeyStyleForPunctuation() && isCommaOrPeriodKey(key))
                    paint.setColor(mColors.get(ColorType.KEY_TEXT));
                else if (key.hasFunctionalBackground())
                    paint.setColor(mColors.get(ColorType.FUNCTIONAL_KEY_TEXT));
                else if (mColors.useExactPaletteTextColors())
                    paint.setColor(mColors.get(ColorType.KEY_TEXT));
                else
                    paint.setColor(key.selectTextColor(params));
                // Adaptive contrast drop shadow/halo for Outlined, Minimal, and translucent Frosted modes.
                if (mColors.needsAdaptiveContrastShadow() && !StringUtilsKt.isEmoji(label)) {
                    final float density = getResources().getDisplayMetrics().density;
                    final boolean isLightText = ColorUtils.calculateLuminance(paint.getColor()) >= 0.45;
                    final int shadowColor = isLightText ? 0xCC000000 : 0xCCFFFFFF;
                    paint.setShadowLayer(3.0f * density, 0.0f, 0.8f * density, shadowColor);
                } else if (mColors.isGlassTransparencyActive() && !StringUtilsKt.isEmoji(label)) {
                    final float density = getResources().getDisplayMetrics().density;
                    final boolean isLightText = ColorUtils.calculateLuminance(paint.getColor()) >= 0.45;
                    final int shadowColor = isLightText ? 0x88000000 : 0x88FFFFFF;
                    paint.setShadowLayer(2.0f * density, 0.0f, 0.8f * density, shadowColor);
                } else if (mKeyTextShadowRadius > 0.0f) {
                    paint.setShadowLayer(mKeyTextShadowRadius, 0.0f, 0.0f, params.mTextShadowColor);
                } else {
                    paint.clearShadowLayer();
                }
            } else {
                // Make label invisible
                paint.setColor(Color.TRANSPARENT);
                paint.clearShadowLayer();
            }
            blendAlpha(paint, params.mAnimAlpha);
            canvas.drawText(label, 0, label.length(), labelX, labelBaseline, paint);
            // Turn off drop shadow and reset x-scale.
            paint.clearShadowLayer();
            paint.setTextScaleX(1.0f);
        }

        // Draw hint label (skip top-right emoji hint label on EmojiPageKeyboardView;
        // EmojiPageKeyboardView renders a dedicated bottom-right corner variant triangle).
        String hintLabel = (this instanceof EmojiPageKeyboardView) ? null : key.getHintLabel();
        Drawable hintIcon = (keyboard == null || !mShowsHints || hintLabel != null) ? null
                        : key.getHintIcon(keyboard.mIconsSet, params.mAnimAlpha);
        if (hintLabel != null && mShowsHints) {
            paint.setTextSize(key.selectHintTextSize(params) * mHintFontSizeMultiplier);
            paint.setColor(mColors.useExactPaletteTextColors()
                    ? mColors.get(ColorType.KEY_HINT_TEXT)
                    : key.selectHintTextColor(params));
            // TODO: Should add a way to specify type face for hint letters
            paint.setTypeface(KeyboardTypeface.resolve(hintLabel, Typeface.DEFAULT_BOLD));
            blendAlpha(paint, params.mAnimAlpha);
            final float labelCharHeight = TypefaceUtils.getReferenceCharHeight(paint);
            final float labelCharWidth = TypefaceUtils.getReferenceCharWidth(paint);
            final boolean isFunctionalKeyAndRoundedStyle = mColors.getThemeStyle().equals(STYLE_ROUNDED) && key.hasFunctionalBackground();
            final float hintX, hintBaseline;
            if (key.hasHintLabel()) {
                // The hint label is placed just right of the key label. Used mainly on
                // "phone number" layout.
                hintX = labelX + params.mHintLabelOffCenterRatio * labelCharWidth;
                if (key.isAlignHintLabelToBottom(mDefaultKeyLabelFlags)) {
                    hintBaseline = labelBaseline;
                } else {
                    hintBaseline = centerY + labelCharHeight / 2.0f;
                }
                paint.setTextAlign(Align.LEFT);
                // shrink hint label before it's off the key
                // looks bad, but still better than the alternative
                final float ratio = Math.min(1.0f, (keyWidth - hintX) * 0.95f / TypefaceUtils.getStringWidth(hintLabel, paint));
                final float autoSize = paint.getTextSize() * ratio;
                paint.setTextSize(autoSize);
            } else if (key.hasShiftedLetterHint()) {
                // The hint label is placed at top-right corner of the key. Used mainly on tablet.
                hintX = keyWidth - mKeyShiftedLetterHintPadding - labelCharWidth / 2.0f;
                paint.getFontMetrics(mFontMetrics);
                hintBaseline = -mFontMetrics.top;
                paint.setTextAlign(Align.CENTER);
            } else { // key.hasHintLetter()
                // The hint letter is placed at top-right corner of the key. Used mainly on phone.
                final float hintDigitWidth = TypefaceUtils.getReferenceDigitWidth(paint);
                final float hintLabelWidth = TypefaceUtils.getStringWidth(hintLabel, paint);
                hintBaseline = -paint.ascent();
                hintX = isFunctionalKeyAndRoundedStyle
                        ? keyWidth - hintBaseline
                        : keyWidth - mKeyHintLetterPadding - Math.max(hintDigitWidth, hintLabelWidth) / 2.0f;
                paint.setTextAlign(Align.CENTER);
            }
            final float adjustmentY = isFunctionalKeyAndRoundedStyle
                    ? hintBaseline * 0.5f
                    : params.mHintLabelVerticalAdjustment * labelCharHeight;
            if (mColors.needsAdaptiveContrastShadow()) {
                final float density = getResources().getDisplayMetrics().density;
                final boolean isLightHint = ColorUtils.calculateLuminance(paint.getColor()) >= 0.45;
                final int shadowColor = isLightHint ? 0xCC000000 : 0xCCFFFFFF;
                paint.setShadowLayer(2.5f * density, 0.0f, 0.6f * density, shadowColor);
            } else {
                paint.clearShadowLayer();
            }
            canvas.drawText(hintLabel, 0, hintLabel.length(), hintX, hintBaseline + adjustmentY, paint);
            paint.clearShadowLayer();
        } else if (hintIcon != null) {
            int iconSize = (int) (key.selectHintTextSize(params) * mHintFontSizeMultiplier);
            boolean isFunctionalKeyAndRoundedStyle = mColors.getThemeStyle().equals(STYLE_ROUNDED) && (key.hasFunctionalBackground() || key.hasActionKeyBackground());
            float hintX, hintBaseline;
            if (key.hasHintLabel()) {
                // The hint icon is placed just right of the key label. Used mainly on "phone number" layout.
                hintX = labelX + params.mHintLabelOffCenterRatio * iconSize;
                hintBaseline = centerY + iconSize / 2.0f;
            } else if (key.hasShiftedLetterHintIcon()) {
                // The hint label is placed at top-right corner of the key. Used mainly on tablet.
                hintX = keyWidth - mKeyShiftedLetterHintPadding - iconSize / 2.0f;
                paint.getFontMetrics(mFontMetrics);
                hintBaseline = -mFontMetrics.top;
            } else { // key.hasHintLetter()
                // The hint letter is placed at top-right corner of the key. Used mainly on phone.
                hintBaseline = 0;
                hintX = isFunctionalKeyAndRoundedStyle
                        ? keyWidth - iconSize * 1.5f
                        : keyWidth - mKeyHintLetterPadding - iconSize;
            }
            float adjustmentY = isFunctionalKeyAndRoundedStyle
                                      ? iconSize * 0.5f
                                      : params.mHintLabelVerticalAdjustment * iconSize;
            if (mColors.useExactPaletteTextColors()) {
                mColors.setColor(hintIcon, ColorType.KEY_HINT_TEXT);
            } else {
                hintIcon.setColorFilter(key.selectHintTextColor(params), PorterDuff.Mode.MULTIPLY);
            }
            drawIcon(canvas, hintIcon, (int)hintX, (int)(hintBaseline + adjustmentY), iconSize, iconSize);
        } else if (key.getPopupKeys() != null && ! key.hasNoPanelAutoPopupKey()
                        && (key.hasActionKeyBackground() || key.getBackgroundType() == Key.BACKGROUND_TYPE_FUNCTIONAL)) {
            drawKeyPopupHint(key, canvas, paint, params);
        }

        // Draw key icon.
        if (label == null && icon != null) {
            int iconWidth = key.getCode() == Constants.CODE_SPACE && icon instanceof NinePatchDrawable
                ? (int) (keyWidth * mSpacebarIconWidthRatio * mIconScaleFactor)
                : (int) (Math.min(icon.getIntrinsicWidth(), keyWidth) * mIconScaleFactor);
            int iconHeight = (int) (icon.getIntrinsicHeight() * mIconScaleFactor);
            int iconY = key.isAlignIconToBottom()
                ? keyHeight - iconHeight
                : (keyHeight - iconHeight) / 2; // Align vertically center.
            int iconX = (keyWidth - iconWidth) / 2; // Align horizontally center.
            setKeyIconColor(key, icon, keyboard);
            if (mColors.needsAdaptiveContrastShadow()) {
                final int fgColor = resolveKeyIconColor(key, keyboard);
                final boolean isLightIcon = ColorUtils.calculateLuminance(fgColor) >= 0.45;
                final int shadowColor = isLightIcon ? 0x88000000 : 0x88FFFFFF;
                final int offsetPx = Math.max(1, Math.round(getResources().getDisplayMetrics().density));
                final android.graphics.ColorFilter prevFilter = icon.getColorFilter();
                icon.setColorFilter(new android.graphics.PorterDuffColorFilter(shadowColor, PorterDuff.Mode.SRC_IN));
                drawIcon(canvas, icon, iconX, iconY + offsetPx, iconWidth, iconHeight);
                icon.setColorFilter(prevFilter);
            }
            drawIcon(canvas, icon, iconX, iconY, iconWidth, iconHeight);
        }

        // Subtle non-overlapping top-right hints for comma-mic shortcut and period (!?) popup on alphabet layout.
        if (keyboard != null && keyboard.mId.getElement().isAlphabet()) {
            final int keyCode = key.getCode();
            final helium314.keyboard.latin.settings.SettingsValues sv = Settings.getValues();
            if (keyCode == Constants.CODE_COMMA && sv != null && sv.mCommaMicLongPressEnabled) {
                final Drawable micHint = androidx.core.content.ContextCompat.getDrawable(getContext(), R.drawable.kb_ic_mic);
                if (micHint != null) {
                    final Drawable tinted = micHint.mutate();
                    final int hintColor = mColors.get(ColorType.KEY_HINT_TEXT);
                    tinted.setColorFilter(new android.graphics.PorterDuffColorFilter(hintColor, PorterDuff.Mode.SRC_IN));
                    final float density = getResources().getDisplayMetrics().density;
                    final int iconSize = Math.max(Math.round(9f * density), Math.min(Math.round(11f * density), Math.round(Math.min(keyWidth, keyHeight) * 0.24f)));
                    final int padX = Math.max(Math.round(3f * density), Math.round(mKeyHintLetterPadding));
                    final int padY = Math.max(Math.round(3f * density), Math.round(keyHeight * 0.10f));
                    final int x = Math.max(0, keyWidth - padX - iconSize);
                    drawIcon(canvas, tinted, x, padY, iconSize, iconSize);
                }
            } else if (keyCode == Constants.CODE_PERIOD) {
                final float density = getResources().getDisplayMetrics().density;
                final int hintColor = mColors.get(ColorType.KEY_HINT_TEXT);
                paint.setTextSize(Math.max(8f * density, params.mHintLetterSize * 0.88f));
                paint.setColor(hintColor);
                paint.setTypeface(Typeface.DEFAULT_BOLD);
                paint.setTextAlign(Align.RIGHT);
                blendAlpha(paint, params.mAnimAlpha);
                if (mColors.needsAdaptiveContrastShadow()) {
                    final boolean isLightHint = ColorUtils.calculateLuminance(hintColor) >= 0.45;
                    final int shadowColor = isLightHint ? 0xCC000000 : 0xCCFFFFFF;
                    paint.setShadowLayer(2.2f * density, 0.0f, 0.6f * density, shadowColor);
                } else {
                    paint.clearShadowLayer();
                }
                final float hintX = keyWidth - Math.max(3f * density, mKeyHintLetterPadding);
                final float hintBaseline = Math.max(3f * density, keyHeight * 0.08f) - paint.ascent();
                canvas.drawText("!?", hintX, hintBaseline, paint);
                paint.clearShadowLayer();
            }
        }
    }

    // Draw popup hint "..." at the center or bottom right corner of the key, depending on style.
    protected void drawKeyPopupHint(@NonNull final Key key, @NonNull final Canvas canvas,
            @NonNull final Paint paint, @NonNull final KeyDrawParams params) {
        if (TextUtils.isEmpty(mKeyPopupHintLetter)) {
            return;
        }
        final int keyWidth = key.getDrawWidth();
        final int keyHeight = key.getHeight();
        final float labelCharWidth = TypefaceUtils.getReferenceCharWidth(paint);
        final float hintX;
        final float hintBaseline = paint.ascent();
        paint.setTypeface(params.mTypeface);
        paint.setTextSize(params.mHintLetterSize);
        paint.setColor(mColors.useExactPaletteTextColors()
                ? mColors.get(ColorType.KEY_HINT_TEXT)
                : params.mHintLabelColor);
        paint.setTextAlign(Align.CENTER);
        if (mColors.getThemeStyle().equals(STYLE_ROUNDED)) {
            if (key.getBackgroundType() == Key.BACKGROUND_TYPE_SPACEBAR)
                hintX = keyWidth + hintBaseline + labelCharWidth * 0.1f;
            else
                hintX = key.hasFunctionalBackground() || key.hasActionKeyBackground() ? keyWidth / 2.0f : keyWidth - mKeyHintLetterPadding - labelCharWidth / 2.0f;
        } else {
            hintX = keyWidth - mKeyHintLetterPadding - TypefaceUtils.getReferenceCharWidth(paint) / 2.0f;
        }
        final float hintY = keyHeight - mKeyPopupHintLetterPadding;
        canvas.drawText(mKeyPopupHintLetter, hintX, hintY, paint);
    }

    protected static void drawIcon(@NonNull final Canvas canvas,@NonNull final Drawable icon,
            final int x, final int y, final int width, final int height) {
        canvas.translate(x, y);
        icon.setBounds(0, 0, width, height);
        icon.draw(canvas);
        canvas.translate(-x, -y);
    }

    public Paint newLabelPaint(@Nullable final Key key) {
        final Paint paint = new Paint();
        paint.setAntiAlias(true);
        if (key == null) {
            paint.setTypeface(mKeyDrawParams.mTypeface);
            paint.setTextSize(mKeyDrawParams.mLabelSize);
        } else {
            paint.setColor(key.selectTextColor(mKeyDrawParams));
            paint.setTypeface(key.selectTypeface(mKeyDrawParams));
            paint.setTextSize(key.selectTextSize(mKeyDrawParams) * mFontSizeMultiplier);
        }
        return paint;
    }

    /**
     * Requests a redraw of the entire keyboard. Calling {@link #invalidate} is not sufficient
     * because the keyboard renders the keys to an off-screen buffer and an invalidate() only
     * draws the cached buffer.
     * @see #invalidateKey(Key)
     */
    public void invalidateAllKeys() {
        mInvalidatedKeys.clear();
        mInvalidateAllKeys = true;
        invalidate();
    }

    /**
     * Invalidates a key so that it will be redrawn on the next repaint. Use this method if only
     * one key is changing it's content. Any changes that affect the position or size of the key
     * may not be honored.
     * @param key key in the attached {@link Keyboard}.
     * @see #invalidateAllKeys
     */
    public void invalidateKey(@Nullable final Key key) {
        if (mInvalidateAllKeys || key == null) {
            return;
        }
        mInvalidatedKeys.add(key);
        final int x = key.getX() + getPaddingLeft();
        final int y = key.getY() + getPaddingTop();
        invalidate(x, y, x + key.getWidth(), y + key.getHeight());
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        freeOffscreenBuffer();
    }

    public void deallocateMemory() {
        freeOffscreenBuffer();
    }

    private int resolveKeyIconColor(Key key, Keyboard keyboard) {
        if (key.hasActionKeyBackground()) {
            return mColors.get(ColorType.ACTION_KEY_ICON);
        } else if (key.isShift() && keyboard != null) {
            return keyboard.mId.getElement().isAlphabetShifted()
                    ? mColors.get(ColorType.SHIFT_KEY_ICON)
                    : mColors.get(ColorType.KEY_ICON);
        } else if (key.getBackgroundType() != Key.BACKGROUND_TYPE_NORMAL) {
            return mColors.get(ColorType.KEY_ICON);
        } else if (this instanceof PopupKeysKeyboardView) {
            return mColors.get(ColorType.POPUP_KEY_ICON);
        } else if (key.getCode() == Constants.CODE_SPACE || key.getCode() == KeyCode.ZWNJ) {
            return (mColors.useExactPaletteTextColors() && key.getCode() == Constants.CODE_SPACE)
                    ? mColors.get(ColorType.SPACE_BAR_TEXT)
                    : mColors.get(ColorType.KEY_ICON);
        } else {
            return mColors.get(ColorType.KEY_TEXT);
        }
    }

    private void setKeyIconColor(Key key, Drawable icon, Keyboard keyboard) {
        icon.mutate();
        if (key.hasActionKeyBackground()) {
            mColors.setColor(icon, ColorType.ACTION_KEY_ICON);
        } else if (key.isShift() && keyboard != null) {
            if (keyboard.mId.getElement().isAlphabetShifted())
                mColors.setColor(icon, ColorType.SHIFT_KEY_ICON);
            else
                mColors.setColor(icon, ColorType.KEY_ICON); // normal key if not shifted
        } else if (key.getBackgroundType() != Key.BACKGROUND_TYPE_NORMAL) {
            mColors.setColor(icon, ColorType.KEY_ICON);
        } else if (this instanceof PopupKeysKeyboardView) {
            mColors.setColor(icon, ColorType.POPUP_KEY_ICON);
        } else if (key.getCode() == Constants.CODE_SPACE || key.getCode() == KeyCode.ZWNJ) {
            // set color of default number pad space bar icon for Holo style, or for zero-width non-joiner (zwnj) on some layouts like nepal
            if (mColors.useExactPaletteTextColors() && key.getCode() == Constants.CODE_SPACE) {
                mColors.setColor(icon, ColorType.SPACE_BAR_TEXT);
            } else {
                mColors.setColor(icon, ColorType.KEY_ICON);
            }
        } else {
            mColors.setColor(icon, ColorType.KEY_TEXT);
        }
    }

}
