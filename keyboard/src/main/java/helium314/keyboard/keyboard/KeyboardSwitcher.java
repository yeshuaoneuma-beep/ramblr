/*
 * Copyright (C) 2008 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.keyboard;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodSubtype;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.BlendModeColorFilterCompat;
import androidx.core.graphics.BlendModeCompat;
import androidx.core.graphics.ColorUtils;

import com.yeshua.rhemacadence.keyboard.EmojiSearchEngine;
import com.yeshua.rhemacadence.keyboard.KeyboardAiPanelView;
import com.yeshua.rhemacadence.keyboard.KeyboardLayoutsPanelView;
import com.yeshua.rhemacadence.keyboard.KeyboardModesBarView;
import com.yeshua.rhemacadence.keyboard.KeyboardMotionUtil;
import com.yeshua.rhemacadence.keyboard.KeyboardOverflowPanelView;
import com.yeshua.rhemacadence.keyboard.KeyboardResizeOverlayView;
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle;
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors;
import com.yeshua.rhemacadence.keyboard.RhemaLatinIME;

import helium314.keyboard.event.Event;
import helium314.keyboard.event.HapticEvent;
import helium314.keyboard.keyboard.clipboard.ClipboardHistoryView;
import helium314.keyboard.keyboard.emoji.EmojiPalettesView;
import helium314.keyboard.keyboard.emoji.EmojiVariantPreferences;
import helium314.keyboard.keyboard.internal.KeyboardState;
import helium314.keyboard.keyboard.internal.LayoutDirective;
import helium314.keyboard.keyboard.internal.ShiftMode;
import helium314.keyboard.keyboard.internal.keyboard_parser.EmojiParserKt;
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode;
import helium314.keyboard.latin.AudioAndHapticFeedbackManager;
import helium314.keyboard.latin.CapsMode;
import helium314.keyboard.latin.InputView;
import helium314.keyboard.latin.KeyboardWrapperView;
import helium314.keyboard.latin.LatinIME;
import helium314.keyboard.latin.R;
import helium314.keyboard.latin.RichInputMethodManager;
import helium314.keyboard.latin.RichInputMethodSubtype;
import helium314.keyboard.latin.common.ColorType;
import helium314.keyboard.latin.common.Colors;
import helium314.keyboard.latin.common.Constants;
import helium314.keyboard.latin.settings.Settings;
import helium314.keyboard.latin.settings.SettingsKt;
import helium314.keyboard.latin.settings.SettingsValues;
import helium314.keyboard.latin.suggestions.SuggestionStripView;
import helium314.keyboard.latin.utils.CapsModeUtils;
import helium314.keyboard.latin.utils.FloatingKeyboardUtils;
import helium314.keyboard.latin.utils.FoldableUtils;
import helium314.keyboard.latin.utils.KtxKt;
import helium314.keyboard.latin.utils.LanguageOnSpacebarUtils;
import helium314.keyboard.latin.utils.Log;
import helium314.keyboard.latin.utils.RecapitalizeMode;
import helium314.keyboard.latin.utils.ResourceUtils;
import helium314.keyboard.latin.utils.ScriptUtils;
import helium314.keyboard.latin.utils.SubtypeUtilsAdditional;
import helium314.keyboard.latin.utils.ToolbarMode;

import java.util.List;

import kotlin.Unit;

public final class KeyboardSwitcher {
    private static final String TAG = KeyboardSwitcher.class.getSimpleName();

    private InputView mCurrentInputView;
    private KeyboardWrapperView mKeyboardViewWrapper;
    private View mMainKeyboardFrame;
    private MainKeyboardView mKeyboardView;
    private EmojiPalettesView mEmojiPalettesView;
    private View mEmojiTabStripView;
    private LinearLayout mClipboardStripView;
    private HorizontalScrollView mClipboardStripScrollView;
    private SuggestionStripView mSuggestionStripView;
    private LinearLayout mStripRow;
    private View mOneHandedRailTopCap;
    private View mDockedBottomSpacer;
    private LinearLayout mEmojiSearchPanel;
    private TextView mEmojiSearchQueryView;
    private ImageButton mEmojiSearchClearBtn;
    private LinearLayout mEmojiSearchResultsRow;
    private TextView mEmojiSearchEmptyView;
    private boolean mEmojiSearchActive = false;
    private String mEmojiSearchQuery = "";
    private FrameLayout mStripContainer;
    private ClipboardHistoryView mClipboardHistoryView;
    public enum KeyboardDisplayMode {
        FULL,
        ONE_HAND,
        FLOAT,
        THUMB
    }

    private KeyboardOverflowPanelView mOverflowToolsView;
    private KeyboardAiPanelView mAiPolishPanelView;
    private KeyboardLayoutsPanelView mLayoutsPanelView;
    private KeyboardModesBarView mModesBarView;
    private KeyboardResizeOverlayView mResizeOverlayView;
    @Nullable private Runnable mOnDismissExternalInlineBar;
    private TextView mFakeToastView;
    private ImageView mBackgroundGatheringIndicator;
    private LatinIME mLatinIME;
    private RichInputMethodManager mRichImm;
    private boolean mIsHardwareAcceleratedDrawingEnabled;

    private KeyboardState mState;

    private KeyboardLayoutSet mKeyboardLayoutSet;

    private KeyboardTheme mKeyboardTheme;
    private Context mThemeContext;
    private int mCurrentUiMode;
    private int mCurrentOrientation;
    private int mCurrentDpi;
    private boolean mThemeNeedsReload;
    private boolean mSuppressNextPanelCloseAnimation = false;
    private boolean mIsOverflowToolsClosing = false;
    private boolean mIsAiPolishClosing = false;
    private boolean mIsLayoutsPanelClosing = false;
    private boolean mIsModesBarShowing = false;
    private static final Interpolator ONE_UI_DECELERATE_INTERPOLATOR = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private static final long PANEL_OPEN_DURATION_MS = KeyboardMotionUtil.DURATION_PANEL_ENTER_MS;
    private static final long PANEL_CLOSE_DURATION_MS = KeyboardMotionUtil.DURATION_PANEL_EXIT_MS;

    @SuppressLint("StaticFieldLeak") // this is a keyboard, we want to keep it alive in background
    private static final KeyboardSwitcher sInstance = new KeyboardSwitcher();

    public static KeyboardSwitcher getInstance() {
        return sInstance;
    }

    private KeyboardSwitcher() {
        // Intentional empty constructor for singleton.
    }

    public static void init(final LatinIME latinIme) {
        sInstance.initInternal(latinIme);
    }

    private void initInternal(final LatinIME latinIme) {
        mLatinIME = latinIme;
        mRichImm = RichInputMethodManager.getInstance();
        mState = new KeyboardState(new SwitchActions());
        mIsHardwareAcceleratedDrawingEnabled = mLatinIME.enableHardwareAcceleration();
    }

    public void updateKeyboardTheme(@NonNull Context displayContext) {
        final boolean themeUpdated = updateKeyboardThemeAndContextThemeWrapper(
                displayContext, KeyboardTheme.getKeyboardTheme(displayContext));
        if (themeUpdated) {
            Settings settings = Settings.getInstance();
            final SettingsValues current = settings.getCurrent();
            if (current != null) {
                settings.loadSettings(displayContext, current.mLocale, current.mInputAttributes);
            } else {
                settings.loadSettings(displayContext);
            }
            if (mKeyboardView != null)
                mLatinIME.setInputView(onCreateInputView(displayContext, mIsHardwareAcceleratedDrawingEnabled));
        } else if (mCurrentInputView != null && Settings.getValues() != null && mLatinIME.hasSuggestionStripView()
                    == (Settings.getValues().mToolbarMode == ToolbarMode.HIDDEN || mLatinIME.isEmojiSearch())) {
            mLatinIME.updateSuggestionStripView(mCurrentInputView);
        }
    }

    private boolean updateKeyboardThemeAndContextThemeWrapper(final Context context, final KeyboardTheme keyboardTheme) {
        final Resources res = context.getResources();
        if (mThemeNeedsReload
                || mThemeContext == null
                || !keyboardTheme.equals(mKeyboardTheme)
                || mCurrentDpi != res.getDisplayMetrics().densityDpi
                || mCurrentOrientation != res.getConfiguration().orientation
                || (mCurrentUiMode & Configuration.UI_MODE_NIGHT_MASK) != (res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                || (Settings.getValues() != null && Settings.getValues().mColors.haveColorsChanged(context))) {
            mThemeNeedsReload = false;
            mKeyboardTheme = keyboardTheme;
            mThemeContext = new ContextThemeWrapper(context, keyboardTheme.mStyleId);
            mCurrentUiMode = res.getConfiguration().uiMode;
            mCurrentOrientation = res.getConfiguration().orientation;
            mCurrentDpi = res.getDisplayMetrics().densityDpi;
            KeyboardLayoutSet.Companion.onKeyboardThemeChanged();
            return true;
        }
        return false;
    }

    public void loadKeyboard(EditorInfo editorInfo, SettingsValues settingsValues, int currentAutoCapsState,
                             @Nullable RecapitalizeMode currentRecapitalizeState, KeyboardLayoutSet.InternalAction internalAction) {
        KeyboardLayoutSet.Builder builder = new KeyboardLayoutSet.Builder(mThemeContext, editorInfo, settingsValues);
        int keyboardWidth = ResourceUtils.getKeyboardWidth(mThemeContext, settingsValues);
        int keyboardHeight = ResourceUtils.getKeyboardHeight(mThemeContext.getResources(), settingsValues);
        mKeyboardLayoutSet = builder.setKeyboardGeometry(keyboardWidth, keyboardHeight)
                .setSubtype(mRichImm.getCurrentSubtype())
                .setInternalAction(internalAction)
                .build();
        try {
            mState.onLoadKeyboard(currentAutoCapsState, currentRecapitalizeState, settingsValues.mOneHandedModeEnabled);
        } catch (KeyboardLayoutSet.Companion.KeyboardLayoutSetException e) {
            Log.e(TAG, "loading keyboard failed: " + e.getKeyboardId(), e.getCause());
            try {
                InputMethodSubtype defaults = SubtypeUtilsAdditional.INSTANCE.createDefaultSubtype(mRichImm.getCurrentSubtypeLocale());
                mKeyboardLayoutSet = builder.setKeyboardGeometry(keyboardWidth, keyboardHeight)
                        .setSubtype(RichInputMethodSubtype.Companion.get(defaults))
                        .build();
                mState.onLoadKeyboard(currentAutoCapsState, currentRecapitalizeState, false);
                showToast("error loading the keyboard, falling back to defaults", false);
            } catch (KeyboardLayoutSet.Companion.KeyboardLayoutSetException e2) {
                Log.e(TAG, "even fallback to defaults failed: " + e2.getKeyboardId(), e2.getCause());
            }
        }
    }

    public void saveKeyboardState() {
        if (getKeyboard() != null || isShowingEmojiPalettes() || isShowingClipboardHistory()) {
            mState.onSaveKeyboardState();
        }
    }

    public void onHideWindow() {
        mSuppressNextPanelCloseAnimation = true;
        exitEmojiSearchMode(false);
        cancelPanelAnimator(mEmojiPalettesView);
        cancelPanelAnimator(mClipboardHistoryView);
        dismissExternalInlineBarIfAny();
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        dismissLayoutsPanelImmediate();
        dismissModesBar();
        dismissResizeOverlay();
        if (mKeyboardView != null) {
            mKeyboardView.onHideWindow();
        }
        mSuppressNextPanelCloseAnimation = false;
    }

    @Nullable public Keyboard getKeyboard() {
        if (mKeyboardView != null) {
            return mKeyboardView.getKeyboard();
        }
        return null;
    }

    // TODO: Remove this method. Come up with a more comprehensive way to reset the keyboard layout
    // when a keyboard layout set doesn't get reloaded in LatinIME.onStartInputViewInternal().
    public void resetKeyboardStateToAlphabet() {
        mState.onResetKeyboardStateToAlphabet(mLatinIME.getCurrentAutoCapsState(), mLatinIME.getCurrentRecapitalizeState());
    }

    public void onPressKey(int code, int pointerCount, int currentAutoCapsState,
            @Nullable RecapitalizeMode currentRecapitalizeState) {
        mState.onPressKey(code, pointerCount, currentAutoCapsState, currentRecapitalizeState);
    }

    public void onReleaseKey(final int code, final boolean withSliding,
            final int currentAutoCapsState, @Nullable final RecapitalizeMode currentRecapitalizeState) {
        mState.onReleaseKey(code, withSliding, currentAutoCapsState, currentRecapitalizeState);
    }

    public void onFinishSlidingInput(final int currentAutoCapsState,
            @Nullable final RecapitalizeMode currentRecapitalizeState) {
        mState.onFinishSlidingInput(currentAutoCapsState, currentRecapitalizeState);
    }

    public void setEmojiKeyboard() {
        mState.setLayout(LayoutDirective.Utility.EMOJI);
    }

    public void setClipboardKeyboard() {
        mState.setLayout(LayoutDirective.Utility.CLIPBOARD);
    }

    public boolean isImeSuppressedByHardwareKeyboard(
            @NonNull final SettingsValues settingsValues,
            @NonNull final KeyboardSwitchState toggleState) {
        return settingsValues.mHasHardwareKeyboard && toggleState == KeyboardSwitchState.HIDDEN;
    }

    private void setMainKeyboardFrame(
            @NonNull final SettingsValues settingsValues,
            @NonNull final KeyboardSwitchState toggleState) {
        final int visibility = isImeSuppressedByHardwareKeyboard(settingsValues, toggleState) ? View.GONE : View.VISIBLE;
        final int stripVisibility = mLatinIME.hasSuggestionStripView()? View.VISIBLE : View.GONE;
        final boolean allowSlideOut = (visibility == View.VISIBLE) && !mSuppressNextPanelCloseAnimation;
        mSuppressNextPanelCloseAnimation = false;
        final boolean wasEmojiVisible = mEmojiPalettesView != null && mEmojiPalettesView.getVisibility() == View.VISIBLE;
        final boolean wasClipboardVisible = mClipboardHistoryView != null && mClipboardHistoryView.getVisibility() == View.VISIBLE;

        if (mStripRow != null) {
            mStripRow.setVisibility(isShowingResizeOverlay() && settingsValues.mIsFloatingKeyboard ? View.GONE : View.VISIBLE);
        }
        mStripContainer.setVisibility(stripVisibility);
        PointerTracker.switchTo(mKeyboardView);
        mKeyboardView.setVisibility(visibility);
        // The visibility of {@link #mKeyboardView} must be aligned with {@link #MainKeyboardFrame}.
        // @see #getVisibleKeyboardView() and
        // @see LatinIME#onComputeInset(android.inputmethodservice.InputMethodService.Insets)
        mMainKeyboardFrame.setVisibility(visibility);
        mKeyboardViewWrapper.setVisibility(Settings.getInstance().readShowToolbarOnly() ? View.GONE : View.VISIBLE);

        if (wasEmojiVisible && allowSlideOut) {
            mEmojiPalettesView.bringToFront();
            animatePanelOut(mEmojiPalettesView, () -> mEmojiPalettesView.stopEmojiPalettes());
        } else if (mEmojiPalettesView != null) {
            cancelPanelAnimator(mEmojiPalettesView);
            mEmojiPalettesView.setVisibility(View.GONE);
            mEmojiPalettesView.stopEmojiPalettes();
        }
        mEmojiTabStripView.setVisibility(View.GONE);
        mClipboardStripScrollView.setVisibility(View.GONE);
        mSuggestionStripView.setVisibility(stripVisibility);
        if (wasClipboardVisible && allowSlideOut) {
            mClipboardHistoryView.bringToFront();
            animatePanelOut(mClipboardHistoryView, () -> mClipboardHistoryView.stopClipboardHistory());
        } else if (mClipboardHistoryView != null) {
            cancelPanelAnimator(mClipboardHistoryView);
            mClipboardHistoryView.setVisibility(View.GONE);
            mClipboardHistoryView.stopClipboardHistory();
        }
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        dismissLayoutsPanelImmediate();
        updateOneHandedStripAlignment(settingsValues);
        applyDockedBottomOffset(settingsValues);
        applySizePreviewLiftState();
    }

    @SuppressLint("RtlHardcoded")
    private void updateOneHandedStripAlignment(@NonNull final SettingsValues settingsValues) {
        if (mStripContainer == null) return;
        final ViewGroup.LayoutParams rawLp = mStripContainer.getLayoutParams();
        if (!(rawLp instanceof LinearLayout.LayoutParams lp)) return;
        final boolean oneHandedActive = settingsValues.mOneHandedModeEnabled && !settingsValues.mIsFloatingKeyboard;
        final int targetWidth;
        final int targetGravity;
        if (oneHandedActive) {
            final Context ctx = mThemeContext != null ? mThemeContext : mStripContainer.getContext();
            final int totalWidth = ResourceUtils.getDefaultKeyboardWidth(ctx);
            targetWidth = Math.min(totalWidth, ResourceUtils.getKeyboardWidth(ctx, settingsValues));
            final int spareWidth = Math.max(0, totalWidth - targetWidth);
            final boolean dockedLeft = settingsValues.mOneHandedModeGravity == Gravity.LEFT;
            targetGravity = Gravity.NO_GRAVITY;

            if (mOneHandedRailTopCap != null) {
                final ViewGroup.LayoutParams capRawLp = mOneHandedRailTopCap.getLayoutParams();
                if (capRawLp instanceof LinearLayout.LayoutParams capLp) {
                    capLp.width = spareWidth;
                    capLp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                    mOneHandedRailTopCap.setLayoutParams(capLp);
                }
                mOneHandedRailTopCap.setVisibility(spareWidth > 0 ? View.VISIBLE : View.GONE);
                // Keep rail top cap transparent so mMainKeyboardFrame's exact active surface/gradient/alpha spans seamlessly.
                mOneHandedRailTopCap.setBackgroundColor(Color.TRANSPARENT);

                if (mStripRow != null) {
                    final int capIndex = mStripRow.indexOfChild(mOneHandedRailTopCap);
                    final int stripIndex = mStripRow.indexOfChild(mStripContainer);
                    if (dockedLeft && capIndex < stripIndex) {
                        mStripRow.removeView(mOneHandedRailTopCap);
                        mStripRow.addView(mOneHandedRailTopCap);
                    } else if (!dockedLeft && capIndex > stripIndex) {
                        mStripRow.removeView(mOneHandedRailTopCap);
                        mStripRow.addView(mOneHandedRailTopCap, 0);
                    }
                }
            }
        } else {
            targetWidth = ViewGroup.LayoutParams.MATCH_PARENT;
            targetGravity = Gravity.NO_GRAVITY;
            if (mOneHandedRailTopCap != null) {
                mOneHandedRailTopCap.setVisibility(View.GONE);
            }
        }
        if (lp.width != targetWidth || lp.gravity != targetGravity) {
            lp.width = targetWidth;
            lp.gravity = targetGravity;
            mStripContainer.setLayoutParams(lp);
        }
        if (mSuggestionStripView != null) {
            mSuggestionStripView.applyProportionalSizing();
        }
        updateStripRowHeight();
    }

    public void updateStripRowHeight() {
        if (mStripRow == null) return;
        final ViewGroup.LayoutParams stripRowLp = mStripRow.getLayoutParams();
        if (stripRowLp == null) return;
        final SettingsValues sv = Settings.getValues();
        final Resources res = mStripRow.getResources();
        final int singleRowHeight = (sv != null && sv.isCompactWidthMode())
                ? Math.round(36f * res.getDisplayMetrics().density)
                : res.getDimensionPixelSize(R.dimen.config_suggestions_strip_height);
        final boolean showingMainStrip = mSuggestionStripView != null
                && mSuggestionStripView.getVisibility() == View.VISIBLE;
        final int desiredHeight = showingMainStrip
                ? mSuggestionStripView.getDesiredStripHeightPx()
                : singleRowHeight;
        if (stripRowLp.height != desiredHeight) {
            stripRowLp.height = desiredHeight;
            mStripRow.setLayoutParams(stripRowLp);
            if (mLatinIME != null) {
                mLatinIME.requestInsetsRecompute();
            }
        }
    }

    private void applyDockedBottomOffset(@Nullable final SettingsValues settingsValues) {
        if (mDockedBottomSpacer == null || settingsValues == null) return;
        final ViewGroup.LayoutParams lp = mDockedBottomSpacer.getLayoutParams();
        if (!settingsValues.mIsFloatingKeyboard && settingsValues.mDockedBottomOffsetDp > 0) {
            final float density = mDockedBottomSpacer.getResources().getDisplayMetrics().density;
            final int heightPx = Math.max(0, Math.round(settingsValues.mDockedBottomOffsetDp * density));
            if (lp != null && lp.height != heightPx) {
                lp.height = heightPx;
                mDockedBottomSpacer.setLayoutParams(lp);
            }
            if (settingsValues.mColors != null) {
                if (useUnifiedTransparentSurface(settingsValues.mColors)) {
                    mDockedBottomSpacer.setBackgroundColor(Color.TRANSPARENT);
                } else {
                    settingsValues.mColors.setBackground(mDockedBottomSpacer, ColorType.MAIN_BACKGROUND);
                }
            }
            mDockedBottomSpacer.setVisibility(View.VISIBLE);
        } else {
            if (lp != null && lp.height != 0) {
                lp.height = 0;
                mDockedBottomSpacer.setLayoutParams(lp);
            }
            mDockedBottomSpacer.setVisibility(View.GONE);
        }
    }

    public int getDockedBottomSpacerHeight() {
        if (mDockedBottomSpacer == null || mDockedBottomSpacer.getVisibility() != View.VISIBLE) {
            return 0;
        }
        final int measured = mDockedBottomSpacer.getHeight();
        if (measured > 0) return measured;
        final ViewGroup.LayoutParams lp = mDockedBottomSpacer.getLayoutParams();
        return lp != null ? Math.max(0, lp.height) : 0;
    }

    public int getMainKeyboardFrameWidth() {
        return mMainKeyboardFrame != null ? mMainKeyboardFrame.getWidth() : 0;
    }

    public int getEmojiSearchPanelHeight() {
        if (!mEmojiSearchActive || mEmojiSearchPanel == null || mEmojiSearchPanel.getVisibility() != View.VISIBLE) {
            return 0;
        }
        return Math.max(0, mEmojiSearchPanel.getHeight());
    }

    public boolean isInEmojiSearchMode() {
        return mEmojiSearchActive;
    }

    public void enterEmojiSearchMode() {
        if (mEmojiSearchPanel == null || mLatinIME == null) return;
        mEmojiSearchActive = true;
        mEmojiSearchQuery = "";
        mState.onResetKeyboardStateToAlphabet(mLatinIME.getCurrentAutoCapsState(), mLatinIME.getCurrentRecapitalizeState());
        renderEmojiSearchPanel();
        mEmojiSearchPanel.animate().cancel();
        mEmojiSearchPanel.setVisibility(View.VISIBLE);
        final Context ctx = mThemeContext != null ? mThemeContext : mEmojiSearchPanel.getContext();
        if (KeyboardMotionUtil.INSTANCE.areAnimationsEnabled(ctx)) {
            final float glidePx = 8f * ctx.getResources().getDisplayMetrics().density;
            mEmojiSearchPanel.setAlpha(0f);
            mEmojiSearchPanel.setTranslationY(-glidePx);
            mEmojiSearchPanel.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(KeyboardMotionUtil.DURATION_PANEL_ENTER_MS)
                    .setInterpolator(KeyboardMotionUtil.INSTANCE.getENTER_INTERPOLATOR())
                    .start();
        } else {
            mEmojiSearchPanel.setAlpha(1f);
            mEmojiSearchPanel.setTranslationY(0f);
        }
    }

    public void exitEmojiSearchMode(final boolean returnToEmojiPanel) {
        if (!mEmojiSearchActive && (mEmojiSearchPanel == null || mEmojiSearchPanel.getVisibility() == View.GONE)) {
            return;
        }
        mEmojiSearchActive = false;
        mEmojiSearchQuery = "";
        if (mEmojiSearchPanel != null) {
            mEmojiSearchPanel.animate().cancel();
            mEmojiSearchPanel.setAlpha(1f);
            mEmojiSearchPanel.setTranslationY(0f);
            mEmojiSearchPanel.setVisibility(View.GONE);
        }
        if (returnToEmojiPanel) {
            setEmojiKeyboard();
        }
    }

    /**
     * Handles typing keys locally while offline in-IME Emoji search is active so the host
     * application's InputConnection is never mutated by search keywords.
     *
     * @return true if the event was consumed by emoji search, false to forward normally.
     */
    public boolean handleEmojiSearchEvent(@NonNull final Event event) {
        if (!mEmojiSearchActive) return false;
        final int code = event.getKeyCode();
        if (code == KeyCode.EMOJI || code == KeyCode.ALPHA) {
            exitEmojiSearchMode(code == KeyCode.EMOJI);
            return true;
        }
        if (code == KeyCode.MORE_TOOLS || code == KeyCode.CLIPBOARD || code == KeyCode.VOICE_INPUT || code == KeyCode.AI_POLISH || code == KeyCode.TOGGLE_BUBBLE_PARK) {
            exitEmojiSearchMode(false);
            return false;
        }
        if (code == KeyCode.SHIFT || code == KeyCode.CAPS_LOCK
                || code == KeyCode.SYMBOL || code == KeyCode.SYMBOL_ALPHA) {
            mState.onEvent(event, mLatinIME.getCurrentAutoCapsState(), mLatinIME.getCurrentRecapitalizeState());
            return true;
        }
        if (code == KeyCode.DELETE) {
            if (!mEmojiSearchQuery.isEmpty()) {
                final int prevIdx = mEmojiSearchQuery.offsetByCodePoints(mEmojiSearchQuery.length(), -1);
                mEmojiSearchQuery = mEmojiSearchQuery.substring(0, prevIdx);
                updateEmojiSearchResults();
            }
            return true;
        }
        if (code == Constants.CODE_ENTER) {
            exitEmojiSearchMode(false);
            return true;
        }
        final int cp = event.getCodePoint();
        if (cp > 0 && !Character.isISOControl(cp)) {
            mEmojiSearchQuery += new String(Character.toChars(cp));
            updateEmojiSearchResults();
            return true;
        }
        return true;
    }

    private void renderEmojiSearchPanel() {
        if (mEmojiSearchPanel == null) return;
        final Context ctx = mThemeContext != null ? mThemeContext : mEmojiSearchPanel.getContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final SettingsValues sv = Settings.getValues();
        final Colors colors = sv != null ? sv.mColors : null;
        final OneUiKeyboardColors oneUi = (colors instanceof OneUiKeyboardColors) ? (OneUiKeyboardColors) colors : null;
        final KeyboardTransparencyStyle style = colors != null ? colors.getTransparencyStyle() : KeyboardTransparencyStyle.FROSTED;
        final int glassAlpha = oneUi != null ? oneUi.getEffectiveSurfaceGlassAlphaPercent() : 100;
        final boolean unifiedTransparent = colors != null && useUnifiedTransparentSurface(colors);
        final int surfaceBg = oneUi != null
                ? oneUi.getDualRowToolbarBackground()
                : (unifiedTransparent
                        ? Color.TRANSPARENT
                        : (colors != null ? colors.get(ColorType.STRIP_BACKGROUND) : 0xFF17191E));
        final int dividerColor = oneUi != null
                ? oneUi.getHairlineDividerColor()
                : ColorUtils.setAlphaComponent(colors != null ? colors.get(ColorType.TOOL_BAR_KEY) : Color.WHITE, 32);
        final int rawPillBg = colors != null ? colors.get(ColorType.EMOJI_SEARCH_BACKGROUND) : 0xFF232730;
        final int textColor = colors != null ? colors.get(ColorType.EMOJI_SEARCH_TEXT) : Color.WHITE;
        final int iconColor = colors != null ? colors.get(ColorType.TOOL_BAR_KEY) : Color.WHITE;
        final int hintColor = ColorUtils.setAlphaComponent(textColor, 155);

        mEmojiSearchPanel.removeAllViews();
        mEmojiSearchPanel.setBackgroundColor(surfaceBg);
        mEmojiSearchPanel.setPadding(0, 0, 0, 0);

        final LinearLayout contentColumn = new LinearLayout(ctx);
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        final int padH = Math.round(8f * density);
        final int padV = Math.round(6f * density);
        contentColumn.setPadding(padH, padV, padH, padV);

        // Row 1: Search bar (< | query text / hint | X clear when non-empty)
        final LinearLayout searchRow = new LinearLayout(ctx);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        final GradientDrawable barBg = new GradientDrawable();
        barBg.setShape(GradientDrawable.RECTANGLE);
        barBg.setCornerRadius(16f * density);
        if (style == KeyboardTransparencyStyle.OUTLINED) {
            barBg.setColor(Color.TRANSPARENT);
            final int wireColor = oneUi != null
                    ? oneUi.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.FUNCTIONAL)
                    : iconColor;
            barBg.setStroke(Math.max(1, Math.round(1.25f * density)), wireColor);
        } else if (style == KeyboardTransparencyStyle.MINIMAL) {
            barBg.setColor(Color.TRANSPARENT);
            barBg.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(iconColor, 90));
        } else if (unifiedTransparent) {
            if (glassAlpha <= 0) {
                barBg.setColor(Color.TRANSPARENT);
                barBg.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(iconColor, 96));
            } else {
                final int scaledAlpha = Math.max(0, Math.min(255, Math.round((Color.alpha(rawPillBg) * glassAlpha) / 100f)));
                barBg.setColor(ColorUtils.setAlphaComponent(rawPillBg, scaledAlpha));
                final int rimAlpha = Math.round(140f * Math.min(1f, glassAlpha / 25f));
                if (rimAlpha > 0) {
                    barBg.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(iconColor, rimAlpha));
                }
            }
        } else {
            barBg.setColor(rawPillBg);
        }
        searchRow.setBackground(barBg);
        searchRow.setPadding(Math.round(6f * density), Math.round(4f * density), Math.round(6f * density), Math.round(4f * density));

        final ImageButton backBtn = new ImageButton(ctx, null, 0);
        backBtn.setId(R.id.kb_emoji_search_back_btn);
        final int btnSize = Math.round(30f * density);
        backBtn.setLayoutParams(new LinearLayout.LayoutParams(btnSize, btnSize));
        backBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        final int btnPad = Math.round(5f * density);
        backBtn.setPadding(btnPad, btnPad, btnPad, btnPad);
        backBtn.setBackgroundColor(Color.TRANSPARENT);
        final Drawable backIcon = ContextCompat.getDrawable(ctx, R.drawable.kb_ic_chevron_left);
        if (backIcon != null) {
            final Drawable m = backIcon.mutate();
            m.setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(iconColor, BlendModeCompat.SRC_IN));
            backBtn.setImageDrawable(m);
        }
        backBtn.setContentDescription(ctx.getString(R.string.kb_emoji_back_to_keyboard_desc));
        backBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, v, HapticEvent.KEY_PRESS);
            exitEmojiSearchMode(true);
        });
        searchRow.addView(backBtn);

        mEmojiSearchQueryView = new TextView(ctx);
        mEmojiSearchQueryView.setId(R.id.kb_emoji_search_query_view);
        final LinearLayout.LayoutParams queryLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        queryLp.setMarginStart(Math.round(6f * density));
        queryLp.setMarginEnd(Math.round(6f * density));
        mEmojiSearchQueryView.setLayoutParams(queryLp);
        mEmojiSearchQueryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        mEmojiSearchQueryView.setSingleLine(true);
        mEmojiSearchQueryView.setEllipsize(TextUtils.TruncateAt.END);
        mEmojiSearchQueryView.setHint(ctx.getString(R.string.kb_emoji_search_placeholder));
        mEmojiSearchQueryView.setHintTextColor(hintColor);
        mEmojiSearchQueryView.setTextColor(textColor);
        if (colors != null && colors.needsAdaptiveContrastShadow()) {
            final boolean isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(textColor, 0xFF)) >= 0.45;
            mEmojiSearchQueryView.setShadowLayer(2.5f * density, 0f, 0.8f * density, isLight ? 0xCC000000 : 0xCCFFFFFF);
        }
        searchRow.addView(mEmojiSearchQueryView);

        final ImageButton clearBtn = new ImageButton(ctx, null, 0);
        clearBtn.setId(R.id.kb_emoji_search_clear_btn);
        clearBtn.setLayoutParams(new LinearLayout.LayoutParams(btnSize, btnSize));
        clearBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        clearBtn.setPadding(btnPad, btnPad, btnPad, btnPad);
        clearBtn.setBackgroundColor(Color.TRANSPARENT);
        final Drawable clearIcon = ContextCompat.getDrawable(ctx, R.drawable.kb_ic_close);
        if (clearIcon != null) {
            final Drawable m = clearIcon.mutate();
            m.setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(iconColor, BlendModeCompat.SRC_IN));
            clearBtn.setImageDrawable(m);
        }
        clearBtn.setContentDescription(ctx.getString(R.string.kb_emoji_search_clear_desc));
        clearBtn.setVisibility(mEmojiSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        clearBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, v, HapticEvent.KEY_PRESS);
            mEmojiSearchQuery = "";
            updateEmojiSearchResults();
        });
        mEmojiSearchClearBtn = clearBtn;
        searchRow.addView(clearBtn);
        contentColumn.addView(searchRow);

        // Row 2: Horizontal scrollable filtered emoji chips + empty state view
        final FrameLayout resultsContainer = new FrameLayout(ctx);
        final LinearLayout.LayoutParams resultsContainerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(42f * density));
        resultsContainerLp.topMargin = Math.round(6f * density);
        resultsContainer.setLayoutParams(resultsContainerLp);

        final HorizontalScrollView resultsScroll = new HorizontalScrollView(ctx);
        resultsScroll.setHorizontalScrollBarEnabled(false);
        resultsScroll.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mEmojiSearchResultsRow = new LinearLayout(ctx);
        mEmojiSearchResultsRow.setId(R.id.kb_emoji_search_results_row);
        mEmojiSearchResultsRow.setOrientation(LinearLayout.HORIZONTAL);
        mEmojiSearchResultsRow.setGravity(Gravity.CENTER_VERTICAL);
        resultsScroll.addView(mEmojiSearchResultsRow);
        resultsContainer.addView(resultsScroll);

        mEmojiSearchEmptyView = new TextView(ctx);
        mEmojiSearchEmptyView.setId(R.id.kb_emoji_search_empty_view);
        mEmojiSearchEmptyView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mEmojiSearchEmptyView.setGravity(Gravity.CENTER_VERTICAL);
        mEmojiSearchEmptyView.setPadding(Math.round(8f * density), 0, Math.round(8f * density), 0);
        mEmojiSearchEmptyView.setText(R.string.kb_emoji_search_empty);
        mEmojiSearchEmptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mEmojiSearchEmptyView.setTextColor(hintColor);
        mEmojiSearchEmptyView.setVisibility(View.GONE);
        resultsContainer.addView(mEmojiSearchEmptyView);

        contentColumn.addView(resultsContainer);
        mEmojiSearchPanel.addView(contentColumn);

        // Subtle 1px bottom hairline divider matching drawer header
        final View bottomDivider = new View(ctx);
        bottomDivider.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        bottomDivider.setBackgroundColor(dividerColor);
        mEmojiSearchPanel.addView(bottomDivider);

        updateEmojiSearchResults();
    }

    private void updateEmojiSearchResults() {
        if (mEmojiSearchQueryView != null) {
            mEmojiSearchQueryView.setText(mEmojiSearchQuery);
        }
        if (mEmojiSearchClearBtn != null) {
            mEmojiSearchClearBtn.setVisibility(mEmojiSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (mEmojiSearchResultsRow == null || mEmojiSearchPanel == null) return;
        final Context ctx = mEmojiSearchResultsRow.getContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final List<String> matches = EmojiSearchEngine.INSTANCE.search(ctx, mEmojiSearchQuery, 36);
        mEmojiSearchResultsRow.removeAllViews();
        if (matches.isEmpty()) {
            if (mEmojiSearchEmptyView != null) {
                mEmojiSearchEmptyView.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (mEmojiSearchEmptyView != null) {
            mEmojiSearchEmptyView.setVisibility(View.GONE);
        }
        final int chipWidth = Math.round(40f * density);
        final int chipHeight = Math.round(38f * density);
        final int gap = Math.round(4f * density);
        for (String emoji : matches) {
            final String neutral = EmojiParserKt.getEmojiNeutralVersion(emoji);
            final String preferred = EmojiVariantPreferences.getPreferredVariant(ctx, neutral);
            final String displayEmoji = (preferred != null && !preferred.isEmpty()) ? preferred : emoji;

            final TextView chip = new TextView(ctx);
            chip.setText(displayEmoji);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
            chip.setGravity(Gravity.CENTER);
            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(chipWidth, chipHeight);
            lp.setMarginEnd(gap);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, v, HapticEvent.KEY_PRESS);
                if (mLatinIME != null) {
                    mLatinIME.onTextInput(displayEmoji);
                }
                if (mEmojiPalettesView != null) {
                    mEmojiPalettesView.recordRecentEmojiText(displayEmoji);
                }
            });
            mEmojiSearchResultsRow.addView(chip);
        }
    }

    public void toggleLayout(@NonNull LayoutDirective.Utility layout, int autoCapsFlags, @Nullable RecapitalizeMode recapitalizeMode) {
        mState.toggleLayout(layout, autoCapsFlags, recapitalizeMode);
    }

    public void onLongPressAlphaSymbolForNumpad() {
        if (SwitchActions.DEBUG_ACTION) {
            Log.d(TAG, "onLongPressAlphaSymbol");
        }
        mState.onLongPressAlphaSymbolForNumpad();
    }

    public enum KeyboardSwitchState {
        HIDDEN(null),
        SYMBOLS_SHIFTED(KeyboardElement.SYMBOLS_SHIFTED),
        EMOJI(KeyboardElement.EMOJI_RECENTS),
        CLIPBOARD(KeyboardElement.CLIPBOARD),
        OTHER(null);

        @Nullable final KeyboardElement mKeyboardElement;

        KeyboardSwitchState(@Nullable KeyboardElement keyboardElement) {
            mKeyboardElement = keyboardElement;
        }
    }

    public KeyboardSwitchState getKeyboardSwitchState() {
        boolean hidden = !isShowingEmojiPalettes() && !isShowingClipboardHistory()
                && !isShowingOverflowToolsPanel() && !mIsOverflowToolsClosing
                && !isShowingAiPolishPanel() && !mIsAiPolishClosing
                && !isShowingLayoutsPanel() && !mIsLayoutsPanelClosing
                && !isShowingResizeOverlay()
                && (mKeyboardLayoutSet == null
                || mKeyboardView == null
                || !mKeyboardView.isShown());
        if (hidden) {
            return KeyboardSwitchState.HIDDEN;
        } else if (isShowingEmojiPalettes()) {
            return KeyboardSwitchState.EMOJI;
        } else if (isShowingClipboardHistory()) {
            return KeyboardSwitchState.CLIPBOARD;
        } else if (isShowingKeyboardId(KeyboardElement.SYMBOLS_SHIFTED)) {
            return KeyboardSwitchState.SYMBOLS_SHIFTED;
        }
        return KeyboardSwitchState.OTHER;
    }

    public void onToggleKeyboard(@NonNull final KeyboardSwitchState toggleState) {
        KeyboardSwitchState currentState = getKeyboardSwitchState();
        Log.w(TAG, "onToggleKeyboard() : Current = " + currentState + " : Toggle = " + toggleState);
        if (currentState == toggleState) {
            mLatinIME.stopShowingInputView();
            mLatinIME.hideWindow();
            resetKeyboardStateToAlphabet();
        } else {
            mLatinIME.startShowingInputView(true);
            if (toggleState == KeyboardSwitchState.EMOJI) {
                setEmojiKeyboard();
            } else if (toggleState == KeyboardSwitchState.CLIPBOARD) {
                setClipboardKeyboard();
            } else {
                mEmojiPalettesView.stopEmojiPalettes();
                mEmojiPalettesView.setVisibility(View.GONE);

                mClipboardHistoryView.stopClipboardHistory();
                mClipboardHistoryView.setVisibility(View.GONE);

                mMainKeyboardFrame.setVisibility(View.VISIBLE);
                mKeyboardView.setVisibility(View.VISIBLE);
                if (toggleState == KeyboardSwitchState.SYMBOLS_SHIFTED)
                    // possible other states OTHER and HIDDEN have keyboardElement null, which we just ignore
                    // might need to be adjusted when functionality is extended
                    mState.setLayout(LayoutDirective.Utility.SYMBOLS_SHIFTED);
            }
        }
    }

    public void updateShiftState(final int autoCapsFlags, @Nullable final RecapitalizeMode recapitalizeMode) {
        if (isShowingOverflowToolsPanel() || isShowingAiPolishPanel() || isShowingLayoutsPanel()
                || isShowingEmojiPalettes() || isShowingClipboardHistory()) {
            return;
        }
        if (SwitchActions.DEBUG_ACTION) {
            Log.d(TAG, "updateShiftState: " + " autoCapsFlags=" + CapsModeUtils.flagsToString(autoCapsFlags) + " recapitalizeMode=" + recapitalizeMode);
        }
        mState.onUpdateShiftState(autoCapsFlags, recapitalizeMode);
    }

    public void setOneHandedModeEnabled(boolean enabled, boolean force) {
        if (!force && mKeyboardViewWrapper.getOneHandedModeEnabled() == enabled) {
            return;
        }
        mSuppressNextPanelCloseAnimation = true;
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        final Settings settings = Settings.getInstance();
        final SettingsValues current = settings.getCurrent();
        // oneHandedMode is always disabled when floating, and we shouldn't mess up the setting
        if (current != null && enabled != current.mOneHandedModeEnabled) {
            settings.writeOneHandedModeEnabled(enabled);
        }
        final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
        if (ctx != null) {
            if (current != null) {
                settings.loadSettings(ctx, current.mLocale, current.mInputAttributes);
            } else {
                settings.loadSettings(ctx);
            }
        }
        final SettingsValues updated = settings.getCurrent();
        mKeyboardViewWrapper.setOneHandedModeEnabled(enabled);
        if (updated != null) {
            mKeyboardViewWrapper.setOneHandedGravity(updated.mOneHandedModeGravity);
            updateOneHandedStripAlignment(updated);
        }
        reloadKeyboard();
    }

    public void toggleSplitKeyboardMode() {
        final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
        if (ctx != null && !ResourceUtils.isSplitLayoutSupported(ctx)) {
            return;
        }
        mSuppressNextPanelCloseAnimation = true;
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        final Settings settings = Settings.getInstance();
        settings.writeSplitKeyboardEnabled(
            !settings.getCurrent().mIsSplitKeyboardEnabled,
            mCurrentOrientation == Configuration.ORIENTATION_LANDSCAPE,
            FoldableUtils.INSTANCE.isFolded()
        );
        setOneHandedModeEnabled(settings.getCurrent().mOneHandedModeEnabled, true);
        reloadKeyboard();
    }

    /**
     * Switches directly from Full Float into Compact Floating (73%) mode, landing cleanly on typing.
     */
    public void activateCompactFloatingMode() {
        final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
        if (ctx == null) return;
        mSuppressNextPanelCloseAnimation = true;
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        dismissResizeOverlay();
        exitEmojiSearchMode(false);
        final Settings settings = Settings.getInstance();
        final SettingsValues current = settings.getCurrent();
        SettingsKt.setFullFloatKeyboardEnabled(ctx, false);
        SettingsKt.setFloatingKeyboardEnabled(ctx, true);
        if (current != null) {
            settings.loadSettings(ctx, current.mLocale, current.mInputAttributes);
        } else {
            settings.loadSettings(ctx);
        }
        final SettingsValues updated = settings.getCurrent();
        if (mCurrentInputView != null) {
            FloatingKeyboardUtils.setFloating(mCurrentInputView);
        }
        setBackgroundGatheringIndicatorPosition();
        reloadKeyboard();
        if (updated != null && mKeyboardView != null) {
            mSuppressNextPanelCloseAnimation = true;
            setMainKeyboardFrame(updated, KeyboardSwitchState.OTHER);
        }
    }

    /**
     * Toggles on-demand Full Float (Glass) mode (~97% width, hovering ~64dp above bottom),
     * mutually exclusive with Compact Floating and One-Handed mode, landing cleanly on typing.
     */
    public void toggleFullFloatMode() {
        final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
        if (ctx == null) return;
        mSuppressNextPanelCloseAnimation = true;
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        dismissResizeOverlay();
        exitEmojiSearchMode(false);
        final Settings settings = Settings.getInstance();
        final SettingsValues current = settings.getCurrent();
        final boolean enable = !(current != null && current.mIsFullFloatKeyboard);
        if (enable) {
            if (current != null && current.mOneHandedModeEnabled) {
                settings.writeOneHandedModeEnabled(false);
            }
            if (mKeyboardViewWrapper != null) {
                mKeyboardViewWrapper.setOneHandedModeEnabled(false);
            }
            SettingsKt.setFullFloatKeyboardEnabled(ctx, true);
        } else {
            SettingsKt.setFullFloatKeyboardEnabled(ctx, false);
            SettingsKt.setFloatingKeyboardEnabled(ctx, false);
        }
        if (current != null) {
            settings.loadSettings(ctx, current.mLocale, current.mInputAttributes);
        } else {
            settings.loadSettings(ctx);
        }
        final SettingsValues updated = settings.getCurrent();
        if (mCurrentInputView != null) {
            if (enable) {
                FloatingKeyboardUtils.setFloating(mCurrentInputView);
            } else {
                FloatingKeyboardUtils.disableFloating(mCurrentInputView);
            }
        }
        setBackgroundGatheringIndicatorPosition();
        reloadKeyboard();
        if (updated != null && mKeyboardView != null) {
            mSuppressNextPanelCloseAnimation = true;
            setMainKeyboardFrame(updated, KeyboardSwitchState.OTHER);
        }
    }

    /**
     * Reloads keyboard geometry and frosted-glass colors strictly in-place without tearing down
     * or re-inflating InputView. Used during live interactive resize dragging, transparency slider
     * drags, and Reset.
     */
    public void reloadKeyboardInPlace() {
        if (mCurrentInputView == null || mKeyboardView == null || mLatinIME == null) return;
        final Settings settings = Settings.getInstance();
        final SettingsValues current = settings.getCurrent();
        final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
        if (current != null) {
            settings.loadSettings(ctx, current.mLocale, current.mInputAttributes);
        } else {
            settings.loadSettings(ctx);
        }
        final SettingsValues updated = Settings.getValues();
        applyColorsInPlace(updated);
        applyDockedBottomOffset(updated);
        mSuppressNextPanelCloseAnimation = true;
        reloadMainKeyboard();
        if (updated != null && updated.mIsFloatingKeyboard) {
            FloatingKeyboardUtils.setFloating(mCurrentInputView);
        } else {
            applySizePreviewLiftState();
        }
        if (mResizeOverlayView != null && mResizeOverlayView.getVisibility() == View.VISIBLE) {
            mResizeOverlayView.bringToFront();
            mResizeOverlayView.invalidate();
        }
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.requestLayout();
        }
    }

    /**
     * Applies updated frosted-glass opacity across canvas, strip, side rail, and key drawables
     * strictly in-place without tearing down InputView or closing the resize overlay.
     */
    public void applyGlassAlphaInPlace() {
        if (mCurrentInputView == null || mKeyboardView == null || mLatinIME == null) return;
        final Settings settings = Settings.getInstance();
        final SettingsValues current = settings.getCurrent();
        final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
        if (current != null) {
            settings.loadSettings(ctx, current.mLocale, current.mInputAttributes);
        } else {
            settings.loadSettings(ctx);
        }
        final SettingsValues updated = Settings.getValues();
        applyColorsInPlace(updated);
        if (updated != null && updated.mIsFloatingKeyboard) {
            if (isShowingResizeOverlay()) {
                FloatingKeyboardUtils.applyFloatingResizeAppearance(mMainKeyboardFrame);
            } else {
                FloatingKeyboardUtils.applyFloatingCardAppearance(mMainKeyboardFrame, false, false);
            }
        } else {
            FloatingKeyboardUtils.enforceFullViewAlpha(mMainKeyboardFrame);
        }
        if (mResizeOverlayView != null && mResizeOverlayView.getVisibility() == View.VISIBLE) {
            mResizeOverlayView.invalidate();
        }
    }

    private void applyGlassAlphaInPlaceIfNeeded(final int expectedAlphaPercent) {
        final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
        final SettingsValues sv = Settings.getValues();
        if (ctx != null && sv != null && sv.mColors instanceof OneUiKeyboardColors oneUi) {
            final KeyboardTransparencyStyle expectedStyle = SettingsKt.readTransparencyStyle(ctx);
            final boolean styleMatches = oneUi.getTransparencyStyle() == expectedStyle;
            final boolean alphaMatches = oneUi.getSpec().isHighContrast()
                    || oneUi.getSurfaceGlassAlphaPercent() == expectedAlphaPercent;
            if (styleMatches && alphaMatches) {
                return;
            }
        }
        applyGlassAlphaInPlace();
    }

    private static boolean useUnifiedTransparentSurface(@NonNull final Colors colors) {
        return colors.isGlassTransparencyActive()
                || colors.getTransparencyStyle() != KeyboardTransparencyStyle.FROSTED;
    }

    private void applyStripSurface(@Nullable final View view, @NonNull final Colors colors) {
        if (view == null) return;
        if (useUnifiedTransparentSurface(colors)) {
            view.setBackgroundColor(Color.TRANSPARENT);
        } else {
            colors.setBackground(view, ColorType.STRIP_BACKGROUND);
        }
    }

    private void applyColorsInPlace(@Nullable final SettingsValues updated) {
        if (updated == null || updated.mColors == null) return;
        final Colors colors = updated.mColors;
        if (mMainKeyboardFrame != null) {
            colors.setBackground(mMainKeyboardFrame, ColorType.MAIN_BACKGROUND);
        }
        applyStripSurface(mStripContainer, colors);
        applyStripSurface(mEmojiTabStripView, colors);
        applyStripSurface(mClipboardStripScrollView, colors);
        if (mSuggestionStripView != null) {
            mSuggestionStripView.refreshThemeColors();
        }
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.applyOneHandedRailTheme();
        }
        if (mDockedBottomSpacer != null && mDockedBottomSpacer.getVisibility() == View.VISIBLE) {
            if (useUnifiedTransparentSurface(colors)) {
                mDockedBottomSpacer.setBackgroundColor(Color.TRANSPARENT);
            } else {
                colors.setBackground(mDockedBottomSpacer, ColorType.MAIN_BACKGROUND);
            }
        }
        updateOneHandedStripAlignment(updated);
        if (mKeyboardView != null) {
            mKeyboardView.refreshColorsInPlace(colors);
        }
        if (mOverflowToolsView != null && mOverflowToolsView.getVisibility() == View.VISIBLE) {
            mOverflowToolsView.refreshTools();
        }
        if (mAiPolishPanelView != null && mAiPolishPanelView.getVisibility() == View.VISIBLE) {
            mAiPolishPanelView.refreshThemeColors();
        }
        if (mLayoutsPanelView != null && mLayoutsPanelView.getVisibility() == View.VISIBLE) {
            mLayoutsPanelView.refreshLayouts();
        }
        if (mModesBarView != null && mIsModesBarShowing) {
            mModesBarView.refreshState(getActiveKeyboardDisplayMode());
        }
        if (mEmojiPalettesView != null && mEmojiPalettesView.getVisibility() == View.VISIBLE) {
            mEmojiPalettesView.refreshThemeColors();
        }
        if (mClipboardHistoryView != null && mClipboardHistoryView.getVisibility() == View.VISIBLE) {
            mClipboardHistoryView.refreshThemeColors();
        }
        if (mEmojiSearchActive) {
            renderEmojiSearchPanel();
        }
    }

    /**
     * Ensures docked frame remains bottom-anchored; floating & Full Float modes drag freely without
     * any forced preview-lift Y-lock.
     */
    public void applySizePreviewLiftState() {
        if (mCurrentInputView == null || mMainKeyboardFrame == null) return;
        final SettingsValues sv = Settings.getValues();
        if (sv != null && sv.mIsFloatingKeyboard) {
            return;
        }
        final ViewGroup.LayoutParams rawLp = mMainKeyboardFrame.getLayoutParams();
        if (rawLp instanceof FrameLayout.LayoutParams lp) {
            if (lp.gravity != Gravity.BOTTOM || lp.topMargin != 0 || lp.bottomMargin != 0) {
                lp.gravity = Gravity.BOTTOM;
                lp.topMargin = 0;
                lp.bottomMargin = 0;
                mMainKeyboardFrame.setLayoutParams(lp);
            }
        }
    }

    public boolean hasActiveSuggestionStrip() {
        return mSuggestionStripView != null;
    }

    public void refreshToolbarKeysInPlace() {
        if (mSuggestionStripView != null) {
            mSuggestionStripView.refreshToolbarKeys();
        }
        if (mOverflowToolsView != null && mOverflowToolsView.getVisibility() == View.VISIBLE) {
            mOverflowToolsView.refreshTools();
        }
        if (mAiPolishPanelView != null && mAiPolishPanelView.getVisibility() == View.VISIBLE) {
            mAiPolishPanelView.refreshThemeColors();
        }
    }

    public void reloadKeyboard() {
        if (mCurrentInputView == null)
            return;
        mEmojiPalettesView.clearKeyboardCache();
        reloadMainKeyboard();
    }

    public void reloadMainKeyboard() {
        // Reload the entire keyboard, and switch to the previous layout
        final boolean wasEmoji = isShowingEmojiPalettes();
        final boolean wasClipboard = isShowingClipboardHistory();
        loadKeyboard(mLatinIME.getCurrentInputEditorInfo(), Settings.getValues(),
                mLatinIME.getCurrentAutoCapsState(), mLatinIME.getCurrentRecapitalizeState(), null);
        if (wasEmoji) {
            setEmojiKeyboard();
        } else if (wasClipboard) {
            setClipboardKeyboard();
        }
    }

    /**
     * Displays a toast message.
     *
     * @param text The text to display in the toast message.
     * @param briefToast If true, the toast duration will be short; otherwise, it will last longer.
     */
    public void showToast(final String text, final boolean briefToast){
        // In API 32 and below, toasts can be shown without a notification permission.
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            final int toastLength = briefToast ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG;
            final Toast toast = Toast.makeText(mLatinIME, text, toastLength);
            toast.setGravity(Gravity.CENTER, 0, 0);
            toast.show();
        } else {
            final int toastLength = briefToast ? 2000 : 3500;
            showFakeToast(text, toastLength);
        }
    }

    private static int getSecondaryStripVisibility() {
        return Settings.getValues().isSecondaryStripVisible()? View.VISIBLE : View.GONE;
    }

    // Displays a toast-like message with the provided text for a specified duration.
    private void showFakeToast(final String text, final int timeMillis) {
        if (mFakeToastView == null || mFakeToastView.getVisibility() == View.VISIBLE) return;

        final Drawable appIcon = mFakeToastView.getCompoundDrawables()[0];
        if (appIcon != null) {
            final int bound = mFakeToastView.getLineHeight();
            appIcon.setBounds(0, 0, bound, bound);
            mFakeToastView.setCompoundDrawables(appIcon, null, null, null);
        }
        mFakeToastView.setText(text);
        mFakeToastView.setVisibility(View.VISIBLE);
        mFakeToastView.bringToFront();
        mFakeToastView.startAnimation(AnimationUtils.loadAnimation(mLatinIME, R.anim.fade_in));

        mFakeToastView.postDelayed(() -> {
            mFakeToastView.startAnimation(AnimationUtils.loadAnimation(mLatinIME, R.anim.fade_out));
            mFakeToastView.setVisibility(View.GONE);
        }, timeMillis);
    }

    public void setBackgroundGatheringIndicator(boolean enabled, boolean hasData, boolean saving) {
        if (mBackgroundGatheringIndicator != null) {
            mBackgroundGatheringIndicator.setVisibility(View.GONE);
        }
    }

    private void setBackgroundGatheringIndicatorPosition() {
        if (mBackgroundGatheringIndicator != null) {
            mBackgroundGatheringIndicator.setVisibility(View.GONE);
        }
    }

    /**
     * Updates state machine to figure out when to automatically switch back to the previous mode.
     */
    public void onEvent(final Event event, final int currentAutoCapsState,
            @Nullable final RecapitalizeMode currentRecapitalizeState) {
        mState.onEvent(event, currentAutoCapsState, currentRecapitalizeState);
    }

    public boolean isShowingKeyboardId(@NonNull KeyboardElement... keyboardElements) {
        if (mKeyboardView == null) {
            return false;
        }
        final boolean effectivelyActive = mKeyboardView.isShown()
                || ((isShowingOverflowToolsPanel() || mIsOverflowToolsClosing
                    || isShowingAiPolishPanel() || mIsAiPolishClosing
                    || isShowingLayoutsPanel() || mIsLayoutsPanelClosing
                    || isShowingResizeOverlay())
                    && (mMainKeyboardFrame == null || mMainKeyboardFrame.getVisibility() == View.VISIBLE)
                    && !isShowingEmojiPalettes()
                    && !isShowingClipboardHistory());
        if (!effectivelyActive) {
            return false;
        }
        final Keyboard keyboard = mKeyboardView.getKeyboard();
        if (keyboard == null) // may happen when using hardware keyboard
            return false;
        KeyboardElement activeKeyboardId = keyboard.mId.getElement();
        for (KeyboardElement keyboardElement : keyboardElements) {
            if (activeKeyboardId == keyboardElement) {
                return true;
            }
        }
        return false;
    }

    public boolean isShowingEmojiPalettes() {
        return mEmojiPalettesView != null && mEmojiPalettesView.isShown();
    }

    public boolean isShowingClipboardHistory() {
        return mClipboardHistoryView != null && mClipboardHistoryView.isShown();
    }

    public boolean isShowingOverflowToolsPanel() {
        return mOverflowToolsView != null
                && mOverflowToolsView.getVisibility() == View.VISIBLE
                && !mIsOverflowToolsClosing;
    }

    @Nullable
    public KeyboardAiPanelView getAiPolishPanelView() {
        return mAiPolishPanelView;
    }

    public boolean isShowingAiPolishPanel() {
        return mAiPolishPanelView != null
                && mAiPolishPanelView.getVisibility() == View.VISIBLE
                && !mIsAiPolishClosing;
    }

    public void setOnDismissExternalInlineBar(@Nullable final Runnable callback) {
        mOnDismissExternalInlineBar = callback;
    }

    private void dismissExternalInlineBarIfAny() {
        if (mOnDismissExternalInlineBar != null) {
            mOnDismissExternalInlineBar.run();
        }
    }

    @NonNull
    public KeyboardDisplayMode getActiveKeyboardDisplayMode() {
        final SettingsValues sv = Settings.getValues();
        if (sv == null) return KeyboardDisplayMode.FULL;
        if (sv.mIsFloatingKeyboard) return KeyboardDisplayMode.FLOAT;
        if (sv.mOneHandedModeEnabled) return KeyboardDisplayMode.ONE_HAND;
        if (sv.mIsThumbModeEnabled || sv.mIsSplitKeyboardEnabled) return KeyboardDisplayMode.THUMB;
        return KeyboardDisplayMode.FULL;
    }

    public boolean isShowingModesBar() {
        return mIsModesBarShowing;
    }

    public void showModesBar() {
        if (mSuggestionStripView == null) return;
        if (mIsModesBarShowing) {
            dismissModesBar();
            return;
        }
        dismissExternalInlineBarIfAny();
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        dismissLayoutsPanelImmediate();
        dismissResizeOverlay();
        exitEmojiSearchMode(false);
        final Context ctx = mThemeContext != null ? mThemeContext : mSuggestionStripView.getContext();
        if (mModesBarView == null) {
            mModesBarView = new KeyboardModesBarView(ctx);
            mModesBarView.setOnCloseRequested(() -> {
                dismissModesBar();
                return Unit.INSTANCE;
            });
            mModesBarView.setOnModeSelected(mode -> {
                activateKeyboardMode(mode);
                return Unit.INSTANCE;
            });
            mModesBarView.setOnResizeRequested(() -> {
                dismissModesBar();
                showResizeOverlay();
                return Unit.INSTANCE;
            });
        }
        mModesBarView.refreshState(getActiveKeyboardDisplayMode());
        mIsModesBarShowing = true;
        mSuggestionStripView.setInlineRow1BarView(mModesBarView, false);
        updateStripRowHeight();
    }

    public void dismissModesBar() {
        if (!mIsModesBarShowing) return;
        mIsModesBarShowing = false;
        if (mSuggestionStripView != null && mModesBarView != null) {
            if (mSuggestionStripView.isInlineRow1BarActive()) {
                mSuggestionStripView.setInlineRow1BarView(null, false);
            }
        }
        updateStripRowHeight();
    }

    public void activateKeyboardMode(@NonNull final KeyboardDisplayMode mode) {
        final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
        if (ctx == null) return;
        mSuppressNextPanelCloseAnimation = true;
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        dismissLayoutsPanelImmediate();
        dismissResizeOverlay();
        exitEmojiSearchMode(false);

        final Settings settings = Settings.getInstance();
        final SettingsValues current = settings.getCurrent();
        final SharedPreferences prefs = KtxKt.prefs(ctx);
        final boolean landscape = mCurrentOrientation == Configuration.ORIENTATION_LANDSCAPE;
        final boolean folded = FoldableUtils.INSTANCE.isFolded();

        switch (mode) {
            case FULL -> {
                SettingsKt.setFullFloatKeyboardEnabled(ctx, false);
                SettingsKt.setFloatingKeyboardEnabled(ctx, false);
                settings.writeOneHandedModeEnabled(false);
                prefs.edit().putBoolean(Settings.PREF_THUMB_SPLIT_ENABLED, false).apply();
                if (ResourceUtils.isSplitLayoutSupported(ctx)) {
                    settings.writeSplitKeyboardEnabled(false, landscape, folded);
                }
            }
            case ONE_HAND -> {
                SettingsKt.setFullFloatKeyboardEnabled(ctx, false);
                SettingsKt.setFloatingKeyboardEnabled(ctx, false);
                prefs.edit().putBoolean(Settings.PREF_THUMB_SPLIT_ENABLED, false).apply();
                if (ResourceUtils.isSplitLayoutSupported(ctx)) {
                    settings.writeSplitKeyboardEnabled(false, landscape, folded);
                }
                settings.writeOneHandedModeEnabled(true);
            }
            case FLOAT -> {
                settings.writeOneHandedModeEnabled(false);
                prefs.edit().putBoolean(Settings.PREF_THUMB_SPLIT_ENABLED, false).apply();
                SettingsKt.setFullFloatKeyboardEnabled(ctx, false);
                SettingsKt.setFloatingKeyboardEnabled(ctx, true);
            }
            case THUMB -> {
                SettingsKt.setFullFloatKeyboardEnabled(ctx, false);
                SettingsKt.setFloatingKeyboardEnabled(ctx, false);
                settings.writeOneHandedModeEnabled(false);
                prefs.edit().putBoolean(Settings.PREF_THUMB_SPLIT_ENABLED, true).apply();
            }
        }

        if (current != null) {
            settings.loadSettings(ctx, current.mLocale, current.mInputAttributes);
        } else {
            settings.loadSettings(ctx);
        }
        final SettingsValues updated = settings.getCurrent();
        if (mKeyboardViewWrapper != null && updated != null) {
            mKeyboardViewWrapper.setOneHandedModeEnabled(updated.mOneHandedModeEnabled && !updated.mIsFloatingKeyboard);
            mKeyboardViewWrapper.setOneHandedGravity(updated.mOneHandedModeGravity);
        }
        if (mCurrentInputView != null) {
            if (mode == KeyboardDisplayMode.FLOAT) {
                FloatingKeyboardUtils.setFloating(mCurrentInputView);
            } else {
                FloatingKeyboardUtils.disableFloating(mCurrentInputView);
            }
        }
        setBackgroundGatheringIndicatorPosition();
        reloadKeyboard();
        if (updated != null && mKeyboardView != null) {
            mSuppressNextPanelCloseAnimation = true;
            setMainKeyboardFrame(updated, KeyboardSwitchState.OTHER);
        }
        if (mModesBarView != null && mIsModesBarShowing) {
            mModesBarView.refreshState(getActiveKeyboardDisplayMode());
        }
    }

    public boolean isShowingLayoutsPanel() {
        return mLayoutsPanelView != null
                && mLayoutsPanelView.getVisibility() == View.VISIBLE
                && !mIsLayoutsPanelClosing;
    }

    public void showLayoutsPanel() {
        if (mLayoutsPanelView == null) return;
        if (isShowingLayoutsPanel()) {
            dismissLayoutsPanel();
            return;
        }
        mIsLayoutsPanelClosing = false;
        dismissExternalInlineBarIfAny();
        dismissModesBar();
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        dismissResizeOverlay();
        exitEmojiSearchMode(false);
        if (mEmojiPalettesView != null) {
            cancelPanelAnimator(mEmojiPalettesView);
            if (mEmojiPalettesView.getVisibility() != View.GONE) {
                mEmojiPalettesView.setVisibility(View.GONE);
                mEmojiPalettesView.stopEmojiPalettes();
            }
        }
        if (mEmojiTabStripView != null) {
            mEmojiTabStripView.setVisibility(View.GONE);
        }
        if (mClipboardHistoryView != null) {
            cancelPanelAnimator(mClipboardHistoryView);
            if (mClipboardHistoryView.getVisibility() != View.GONE) {
                mClipboardHistoryView.setVisibility(View.GONE);
                mClipboardHistoryView.stopClipboardHistory();
            }
        }
        if (mClipboardStripScrollView != null) {
            mClipboardStripScrollView.setVisibility(View.GONE);
        }
        if (mMainKeyboardFrame != null) {
            mMainKeyboardFrame.setVisibility(View.VISIBLE);
        }
        if (mSuggestionStripView != null) {
            final int stripVisibility = (mLatinIME == null || mLatinIME.hasSuggestionStripView())
                    ? View.VISIBLE : View.GONE;
            mSuggestionStripView.setVisibility(stripVisibility);
            if (mStripContainer != null) {
                mStripContainer.setVisibility(stripVisibility);
            }
            mSuggestionStripView.setToolsPanelOpen(false);
        }
        if (mKeyboardView != null) {
            mKeyboardView.closing();
            mKeyboardView.setVisibility(View.INVISIBLE);
        }
        mLayoutsPanelView.refreshLayouts();
        mLayoutsPanelView.bringToFront();
        animatePanelIn(mLayoutsPanelView);
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.requestLayout();
        }
    }

    public void dismissLayoutsPanel() {
        if (mLayoutsPanelView == null || mLayoutsPanelView.getVisibility() == View.GONE) {
            mIsLayoutsPanelClosing = false;
            restoreMainKeyboardVisibilityIfAppropriate();
            return;
        }
        if (mSuppressNextPanelCloseAnimation || !arePanelAnimationsEnabled(mLayoutsPanelView.getContext())) {
            mSuppressNextPanelCloseAnimation = false;
            dismissLayoutsPanelImmediate();
            return;
        }
        mIsLayoutsPanelClosing = true;
        animatePanelOut(mLayoutsPanelView, () -> {
            mIsLayoutsPanelClosing = false;
            restoreMainKeyboardVisibilityIfAppropriate();
        });
    }

    public void dismissLayoutsPanelImmediate() {
        mIsLayoutsPanelClosing = false;
        if (mLayoutsPanelView != null) {
            cancelPanelAnimator(mLayoutsPanelView);
            if (mLayoutsPanelView.getVisibility() != View.GONE) {
                mLayoutsPanelView.setVisibility(View.GONE);
            }
        }
        restoreMainKeyboardVisibilityIfAppropriate();
    }

    public void showAiPolishPanel() {
        if (mAiPolishPanelView == null) return;
        mIsAiPolishClosing = false;
        dismissExternalInlineBarIfAny();
        dismissModesBar();
        dismissOverflowToolsPanelImmediate();
        dismissLayoutsPanelImmediate();
        if (mEmojiPalettesView != null) {
            cancelPanelAnimator(mEmojiPalettesView);
            if (mEmojiPalettesView.getVisibility() != View.GONE) {
                mEmojiPalettesView.setVisibility(View.GONE);
                mEmojiPalettesView.stopEmojiPalettes();
            }
        }
        if (mEmojiTabStripView != null) {
            mEmojiTabStripView.setVisibility(View.GONE);
        }
        if (mClipboardHistoryView != null) {
            cancelPanelAnimator(mClipboardHistoryView);
            if (mClipboardHistoryView.getVisibility() != View.GONE) {
                mClipboardHistoryView.setVisibility(View.GONE);
                mClipboardHistoryView.stopClipboardHistory();
            }
        }
        if (mClipboardStripScrollView != null) {
            mClipboardStripScrollView.setVisibility(View.GONE);
        }
        if (mMainKeyboardFrame != null) {
            mMainKeyboardFrame.setVisibility(View.VISIBLE);
        }
        if (mSuggestionStripView != null) {
            final int stripVisibility = (mLatinIME == null || mLatinIME.hasSuggestionStripView())
                    ? View.VISIBLE : View.GONE;
            mSuggestionStripView.setVisibility(stripVisibility);
            if (mStripContainer != null) {
                mStripContainer.setVisibility(stripVisibility);
            }
        }
        dismissResizeOverlay();
        exitEmojiSearchMode(false);
        if (mKeyboardView != null) {
            mKeyboardView.closing();
            mKeyboardView.setVisibility(View.INVISIBLE);
        }
        mAiPolishPanelView.refreshThemeColors();
        mAiPolishPanelView.bringToFront();
        animatePanelIn(mAiPolishPanelView);
        if (mSuggestionStripView != null) {
            mSuggestionStripView.setAiPanelOpen(true);
        }
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.requestLayout();
        }
    }

    public void dismissAiPolishPanel() {
        if (mAiPolishPanelView == null || mAiPolishPanelView.getVisibility() == View.GONE) {
            mIsAiPolishClosing = false;
            restoreMainKeyboardVisibilityIfAppropriate();
            if (mSuggestionStripView != null) {
                mSuggestionStripView.setAiPanelOpen(false);
            }
            return;
        }
        if (mSuppressNextPanelCloseAnimation || !arePanelAnimationsEnabled(mAiPolishPanelView.getContext())) {
            mSuppressNextPanelCloseAnimation = false;
            dismissAiPolishPanelImmediate();
            return;
        }
        mIsAiPolishClosing = true;
        if (mSuggestionStripView != null) {
            mSuggestionStripView.setAiPanelOpen(false);
        }
        animatePanelOut(mAiPolishPanelView, () -> {
            mIsAiPolishClosing = false;
            restoreMainKeyboardVisibilityIfAppropriate();
        });
    }

    public void dismissAiPolishPanelImmediate() {
        mIsAiPolishClosing = false;
        if (mAiPolishPanelView != null) {
            cancelPanelAnimator(mAiPolishPanelView);
            if (mAiPolishPanelView.getVisibility() != View.GONE) {
                mAiPolishPanelView.setVisibility(View.GONE);
            }
        }
        restoreMainKeyboardVisibilityIfAppropriate();
        if (mSuggestionStripView != null) {
            mSuggestionStripView.setAiPanelOpen(false);
        }
    }

    public boolean isShowingResizeOverlay() {
        return mResizeOverlayView != null && mResizeOverlayView.getVisibility() == View.VISIBLE;
    }

    public void showResizeOverlay() {
        if (mResizeOverlayView == null) return;
        mSuppressNextPanelCloseAnimation = true;
        dismissExternalInlineBarIfAny();
        dismissModesBar();
        dismissOverflowToolsPanelImmediate();
        dismissAiPolishPanelImmediate();
        dismissLayoutsPanelImmediate();
        exitEmojiSearchMode(false);
        if (mKeyboardView != null) {
            mKeyboardView.closing();
        }
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.setResizeOverlayActive(true);
        }
        mResizeOverlayView.refreshVisualState();
        mResizeOverlayView.setVisibility(View.VISIBLE);
        mResizeOverlayView.bringToFront();
        final SettingsValues sv = Settings.getValues();
        if (sv != null && sv.mIsFloatingKeyboard) {
            if (mStripRow != null) {
                mStripRow.setVisibility(View.GONE);
            }
            FloatingKeyboardUtils.applyFloatingResizeAppearance(mMainKeyboardFrame);
            FloatingKeyboardUtils.setFloating(mCurrentInputView);
        } else {
            FloatingKeyboardUtils.enforceFullViewAlpha(mMainKeyboardFrame);
            applySizePreviewLiftState();
        }
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.requestLayout();
        }
    }

    public void dismissResizeOverlay() {
        final boolean wasVisible = mResizeOverlayView != null && mResizeOverlayView.getVisibility() != View.GONE;
        if (wasVisible) {
            mResizeOverlayView.clearFocus();
            mResizeOverlayView.setVisibility(View.GONE);
        }
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.setResizeOverlayActive(false);
        }
        if (mStripRow != null && mStripRow.getVisibility() != View.VISIBLE) {
            mStripRow.setVisibility(View.VISIBLE);
        }
        if (!wasVisible) {
            return;
        }
        restoreMainKeyboardVisibilityIfAppropriate();
        FloatingKeyboardUtils.clearFloatingResizeAlphaIsolation(mMainKeyboardFrame);
        if (Settings.getValues() != null && Settings.getValues().mIsFloatingKeyboard && mCurrentInputView != null) {
            FloatingKeyboardUtils.setFloating(mCurrentInputView);
        } else {
            applySizePreviewLiftState();
        }
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.requestLayout();
            mKeyboardViewWrapper.invalidate();
        }
        if (mMainKeyboardFrame != null) {
            mMainKeyboardFrame.requestLayout();
            mMainKeyboardFrame.invalidate();
        }
        if (mCurrentInputView != null) {
            mCurrentInputView.requestLayout();
            mCurrentInputView.invalidate();
        }
        if (mLatinIME != null) {
            mLatinIME.requestInsetsRecompute();
        }
    }

    private void restoreMainKeyboardVisibilityIfAppropriate() {
        if (mKeyboardView == null) return;
        final SettingsValues sv = Settings.getValues();
        final boolean hardwareSuppressed = sv != null
                && sv.mHasHardwareKeyboard
                && mMainKeyboardFrame != null
                && mMainKeyboardFrame.getVisibility() != View.VISIBLE;
        if (!hardwareSuppressed && !isShowingEmojiPalettes() && !isShowingClipboardHistory()
                && !isShowingAiPolishPanel() && !mIsAiPolishClosing
                && !isShowingLayoutsPanel() && !mIsLayoutsPanelClosing) {
            mKeyboardView.setVisibility(View.VISIBLE);
        }
    }

    private void animateOverflowToolsIn(final float startTranslationYOverride) {
        if (mOverflowToolsView == null) return;
        mOverflowToolsView.setVisibility(View.VISIBLE);
        if (!arePanelAnimationsEnabled(mOverflowToolsView.getContext())) {
            mOverflowToolsView.setTranslationY(0f);
            mOverflowToolsView.setScaleX(1f);
            mOverflowToolsView.setScaleY(1f);
            mOverflowToolsView.setAlpha(1f);
            return;
        }
        final float density = mOverflowToolsView.getResources().getDisplayMetrics().density;
        final float startY = Float.isNaN(startTranslationYOverride) ? (-24f * density) : startTranslationYOverride;
        final float startScale = Float.isNaN(startTranslationYOverride)
                ? 0.98f
                : Math.max(0.98f, Math.min(1f, mOverflowToolsView.getScaleX()));
        final float startAlpha = Float.isNaN(startTranslationYOverride)
                ? 0f
                : Math.max(0f, Math.min(1f, mOverflowToolsView.getAlpha()));
        mOverflowToolsView.setTranslationY(startY);
        mOverflowToolsView.setScaleX(startScale);
        mOverflowToolsView.setScaleY(startScale);
        mOverflowToolsView.setAlpha(startAlpha);
        mOverflowToolsView.animate()
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(PANEL_OPEN_DURATION_MS)
                .setInterpolator(ONE_UI_DECELERATE_INTERPOLATOR)
                .withEndAction(() -> {
                    if (mOverflowToolsView != null) {
                        mOverflowToolsView.setTranslationY(0f);
                        mOverflowToolsView.setScaleX(1f);
                        mOverflowToolsView.setScaleY(1f);
                        mOverflowToolsView.setAlpha(1f);
                    }
                })
                .start();
    }

    private void animateOverflowToolsOut() {
        if (mOverflowToolsView == null || mOverflowToolsView.getVisibility() == View.GONE) {
            mIsOverflowToolsClosing = false;
            restoreMainKeyboardVisibilityIfAppropriate();
            return;
        }
        mOverflowToolsView.animate().setListener(null).withEndAction(null).cancel();
        if (!arePanelAnimationsEnabled(mOverflowToolsView.getContext())) {
            mIsOverflowToolsClosing = false;
            mOverflowToolsView.setTranslationY(0f);
            mOverflowToolsView.setScaleX(1f);
            mOverflowToolsView.setScaleY(1f);
            mOverflowToolsView.setAlpha(1f);
            mOverflowToolsView.setVisibility(View.GONE);
            restoreMainKeyboardVisibilityIfAppropriate();
            return;
        }
        final float density = mOverflowToolsView.getResources().getDisplayMetrics().density;
        final float endY = -18f * density;
        mIsOverflowToolsClosing = true;
        mOverflowToolsView.animate()
                .translationY(endY)
                .scaleX(0.98f)
                .scaleY(0.98f)
                .alpha(0f)
                .setDuration(PANEL_CLOSE_DURATION_MS)
                .setInterpolator(ONE_UI_DECELERATE_INTERPOLATOR)
                .withEndAction(() -> {
                    mIsOverflowToolsClosing = false;
                    if (mOverflowToolsView != null) {
                        mOverflowToolsView.setVisibility(View.GONE);
                        mOverflowToolsView.setTranslationY(0f);
                        mOverflowToolsView.setScaleX(1f);
                        mOverflowToolsView.setScaleY(1f);
                        mOverflowToolsView.setAlpha(1f);
                    }
                    restoreMainKeyboardVisibilityIfAppropriate();
                })
                .start();
    }

    public void toggleOverflowToolsPanel() {
        if (mOverflowToolsView == null) return;
        if (mOverflowToolsView.getVisibility() == View.VISIBLE && !mIsOverflowToolsClosing) {
            dismissOverflowToolsPanel();
            return;
        }
        final boolean interruptingClose = mIsOverflowToolsClosing && mOverflowToolsView.getVisibility() == View.VISIBLE;
        final float currentTransY = interruptingClose ? mOverflowToolsView.getTranslationY() : Float.NaN;
        mOverflowToolsView.animate().setListener(null).withEndAction(null).cancel();
        mIsOverflowToolsClosing = false;

        if (mEmojiPalettesView != null) {
            cancelPanelAnimator(mEmojiPalettesView);
            if (mEmojiPalettesView.getVisibility() != View.GONE) {
                mEmojiPalettesView.setVisibility(View.GONE);
                mEmojiPalettesView.stopEmojiPalettes();
            }
        }
        if (mEmojiTabStripView != null) {
            mEmojiTabStripView.setVisibility(View.GONE);
        }
        if (mClipboardHistoryView != null) {
            cancelPanelAnimator(mClipboardHistoryView);
            if (mClipboardHistoryView.getVisibility() != View.GONE) {
                mClipboardHistoryView.setVisibility(View.GONE);
                mClipboardHistoryView.stopClipboardHistory();
            }
        }
        if (mClipboardStripScrollView != null) {
            mClipboardStripScrollView.setVisibility(View.GONE);
        }
        if (mSuggestionStripView != null) {
            final int stripVisibility = (mLatinIME == null || mLatinIME.hasSuggestionStripView())
                    ? View.VISIBLE : View.GONE;
            mSuggestionStripView.setVisibility(stripVisibility);
            if (mStripContainer != null) {
                mStripContainer.setVisibility(stripVisibility);
            }
        }
        dismissExternalInlineBarIfAny();
        dismissModesBar();
        dismissAiPolishPanelImmediate();
        dismissLayoutsPanelImmediate();
        dismissResizeOverlay();
        exitEmojiSearchMode(false);
        if (mKeyboardView != null) {
            mKeyboardView.closing();
            mKeyboardView.setVisibility(View.INVISIBLE);
        }
        mOverflowToolsView.refreshTools();
        mOverflowToolsView.bringToFront();
        animateOverflowToolsIn(interruptingClose ? currentTransY : Float.NaN);
        if (mSuggestionStripView != null) {
            mSuggestionStripView.setToolsPanelOpen(true);
        }
        if (mKeyboardViewWrapper != null) {
            mKeyboardViewWrapper.requestLayout();
        }
    }

    public void dismissOverflowToolsPanel() {
        if (mOverflowToolsView != null) {
            mOverflowToolsView.exitEditMode(false);
        }
        animateOverflowToolsOut();
        if (mSuggestionStripView != null) {
            mSuggestionStripView.setToolsPanelOpen(false);
        }
    }

    public void refreshOverflowToolsPanelIfOpen() {
        if (mOverflowToolsView != null && mOverflowToolsView.getVisibility() == View.VISIBLE) {
            mOverflowToolsView.refreshTools();
        }
    }

    public void dismissOverflowToolsPanelImmediate() {
        mIsOverflowToolsClosing = false;
        if (mOverflowToolsView != null) {
            mOverflowToolsView.exitEditMode(false);
            cancelPanelAnimator(mOverflowToolsView);
            if (mOverflowToolsView.getVisibility() != View.GONE) {
                mOverflowToolsView.setVisibility(View.GONE);
            }
        }
        restoreMainKeyboardVisibilityIfAppropriate();
        if (mSuggestionStripView != null) {
            mSuggestionStripView.setToolsPanelOpen(false);
        }
    }

    private void cancelPanelAnimator(@Nullable View view) {
        if (view == null) return;
        view.animate().setListener(null).withEndAction(null).cancel();
        view.setAlpha(1f);
        view.setTranslationY(0f);
        view.setScaleX(1f);
        view.setScaleY(1f);
    }

    private boolean arePanelAnimationsEnabled(@NonNull Context context) {
        return KeyboardMotionUtil.INSTANCE.areAnimationsEnabled(context);
    }

    private void animatePanelIn(@Nullable View view) {
        if (view == null) return;
        // Race guard: cancel any in-flight slide-out animator & clear its end-action before opening.
        cancelPanelAnimator(view);
        view.setVisibility(View.VISIBLE);
        if (!arePanelAnimationsEnabled(view.getContext())) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            return;
        }
        final float slidePx = KeyboardMotionUtil.PANEL_GLIDE_DP * view.getResources().getDisplayMetrics().density;
        view.setAlpha(0f);
        view.setTranslationY(slidePx);
        view.setScaleX(0.98f);
        view.setScaleY(0.98f);
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(PANEL_OPEN_DURATION_MS)
                .setInterpolator(KeyboardMotionUtil.INSTANCE.getENTER_INTERPOLATOR())
                .withEndAction(() -> {
                    view.setAlpha(1f);
                    view.setTranslationY(0f);
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                })
                .start();
    }

    private void animatePanelOut(@Nullable View view, @Nullable Runnable onHidden) {
        if (view == null || view.getVisibility() == View.GONE) return;
        cancelPanelAnimator(view);
        if (!arePanelAnimationsEnabled(view.getContext())) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            view.setScaleX(1f);
            view.setScaleY(1f);
            view.setVisibility(View.GONE);
            if (onHidden != null) onHidden.run();
            return;
        }
        final float slidePx = KeyboardMotionUtil.PANEL_GLIDE_DP * view.getResources().getDisplayMetrics().density;
        view.animate()
                .alpha(0f)
                .translationY(slidePx)
                .scaleX(0.98f)
                .scaleY(0.98f)
                .setDuration(PANEL_CLOSE_DURATION_MS)
                .setInterpolator(KeyboardMotionUtil.INSTANCE.getEXIT_INTERPOLATOR())
                .withEndAction(() -> {
                    view.setAlpha(1f);
                    view.setTranslationY(0f);
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                    view.setVisibility(View.GONE);
                    if (onHidden != null) onHidden.run();
                })
                .start();
    }

    public boolean isShowingPopupKeysPanel() {
        if (isShowingEmojiPalettes() || isShowingClipboardHistory()) {
            return false;
        }
        return mKeyboardView.isShowingPopupKeysPanel();
    }

    public boolean isShowingStripContainer() {
        return mStripContainer.isShown();
    }

    public View getVisibleKeyboardView() {
        if (isShowingEmojiPalettes()) {
            return mEmojiPalettesView;
        } else if (isShowingClipboardHistory()) {
            return mClipboardHistoryView;
        }
        return mKeyboardView;
    }

    public View getWrapperView() {
        return mKeyboardViewWrapper;
    }

    public View getEmojiTabStrip() {
        return mEmojiTabStripView;
    }

    public LinearLayout getClipboardStrip() {
        return mClipboardStripView;
    }

    public MainKeyboardView getMainKeyboardView() {
        return mKeyboardView;
    }

    public FrameLayout getStripContainer() { return mStripContainer; }

    public void deallocateMemory() {
        if (mKeyboardView != null) {
            mKeyboardView.cancelAllOngoingEvents();
            mKeyboardView.deallocateMemory();
        }
        if (mEmojiPalettesView != null) {
            mEmojiPalettesView.stopEmojiPalettes();
        }
        if (mClipboardHistoryView != null) {
            mClipboardHistoryView.stopClipboardHistory();
        }
    }

    public void trimMemory() {
        if (mEmojiPalettesView != null) {
            mEmojiPalettesView.clearKeyboardCache();
        }
    }

    @SuppressLint("InflateParams")
    public View onCreateInputView(@NonNull Context displayContext, boolean isHardwareAcceleratedDrawingEnabled) {
        Log.d(TAG, "create new input view");
        if (mKeyboardView != null) {
            mKeyboardView.closing();
        }
        PointerTracker.clearOldViewData();
        SharedPreferences prefs = KtxKt.prefs(displayContext);
        if (mSuggestionStripView != null)
            prefs.unregisterOnSharedPreferenceChangeListener(mSuggestionStripView);
        if (mClipboardHistoryView != null)
            prefs.unregisterOnSharedPreferenceChangeListener(mClipboardHistoryView);
        if (mThemeNeedsReload) { // necessary in some cases (e.g. theme switch) when mThemeNeedsReload is set before first keyboard load
            final SettingsValues values = Settings.getValues();
            if (values != null) {
                Settings.getInstance().loadSettings(displayContext, values.mLocale, values.mInputAttributes);
            } else {
                Settings.getInstance().loadSettings(displayContext);
            }
        }

        updateKeyboardThemeAndContextThemeWrapper(displayContext, KeyboardTheme.getKeyboardTheme(displayContext));
        mCurrentInputView = (InputView)LayoutInflater.from(mThemeContext).inflate(R.layout.input_view, null);
        mMainKeyboardFrame = mCurrentInputView.findViewById(R.id.main_keyboard_frame);
        mEmojiPalettesView = mCurrentInputView.findViewById(R.id.emoji_palettes_view);
        mClipboardHistoryView = mCurrentInputView.findViewById(R.id.clipboard_history_view);
        mOverflowToolsView = mCurrentInputView.findViewById(R.id.kb_overflow_tools_view);
        if (mOverflowToolsView != null) {
            mOverflowToolsView.setVisibility(View.GONE);
            mOverflowToolsView.setOnDismissRequested(() -> {
                dismissOverflowToolsPanel();
                return Unit.INSTANCE;
            });
            mOverflowToolsView.setOnToolSelected(item -> {
                if (mLatinIME != null) {
                    mLatinIME.onOverflowToolSelected(item);
                } else {
                    dismissOverflowToolsPanel();
                }
                return Unit.INSTANCE;
            });
        }
        mAiPolishPanelView = mCurrentInputView.findViewById(R.id.kb_ai_polish_panel_view);
        if (mAiPolishPanelView != null) {
            mAiPolishPanelView.setVisibility(View.GONE);
        }
        mLayoutsPanelView = mCurrentInputView.findViewById(R.id.kb_layouts_panel_view);
        if (mLayoutsPanelView != null) {
            mLayoutsPanelView.setVisibility(View.GONE);
            mLayoutsPanelView.setOnDismissRequested(() -> {
                dismissLayoutsPanel();
                return Unit.INSTANCE;
            });
            mLayoutsPanelView.setOnLayoutSelected(layoutName -> Unit.INSTANCE);
            mLayoutsPanelView.setOnLanguageSelected(tag -> Unit.INSTANCE);
        }
        mModesBarView = null;
        mIsModesBarShowing = false;
        mResizeOverlayView = mCurrentInputView.findViewById(R.id.kb_resize_overlay_view);
        if (mResizeOverlayView != null) {
            mResizeOverlayView.setVisibility(View.GONE);
            mResizeOverlayView.setOnGeometryChanged(() -> {
                reloadKeyboardInPlace();
                return Unit.INSTANCE;
            });
            mResizeOverlayView.setOnFloatingAlphaChanged(pct -> {
                applyGlassAlphaInPlaceIfNeeded(pct);
                return Unit.INSTANCE;
            });
            mResizeOverlayView.setOnDoneRequested(() -> {
                dismissResizeOverlay();
                return Unit.INSTANCE;
            });
        }
        mFakeToastView = mCurrentInputView.findViewById(R.id.fakeToast);

        mKeyboardViewWrapper = mCurrentInputView.findViewById(R.id.keyboard_view_wrapper);
        mKeyboardViewWrapper.setBackgroundColor(Color.TRANSPARENT);
        mKeyboardViewWrapper.setClipChildren(true);
        mKeyboardViewWrapper.setClipToPadding(true);
        mKeyboardViewWrapper.setKeyboardActionListener(mLatinIME.mKeyboardActionListener);
        mKeyboardView = mCurrentInputView.findViewById(R.id.keyboard_view);
        mKeyboardView.setHardwareAcceleratedDrawingEnabled(isHardwareAcceleratedDrawingEnabled);
        mKeyboardView.setKeyboardActionListener(mLatinIME.mKeyboardActionListener);
        mEmojiPalettesView.setHardwareAcceleratedDrawingEnabled(isHardwareAcceleratedDrawingEnabled);
        mEmojiPalettesView.setKeyboardActionListener(mLatinIME.mKeyboardActionListener);
        mClipboardHistoryView.setHardwareAcceleratedDrawingEnabled(isHardwareAcceleratedDrawingEnabled);
        mClipboardHistoryView.setKeyboardActionListener(mLatinIME.mKeyboardActionListener);
        mEmojiTabStripView = mCurrentInputView.findViewById(R.id.emoji_tab_strip);
        mClipboardStripView = mCurrentInputView.findViewById(R.id.clipboard_strip);
        mClipboardStripScrollView = mCurrentInputView.findViewById(R.id.clipboard_strip_scroll_view);
        mSuggestionStripView = mCurrentInputView.findViewById(R.id.suggestion_strip_view);
        if (mSuggestionStripView != null) {
            mSuggestionStripView.setOnStripHeightChanged(() -> {
                updateStripRowHeight();
                return Unit.INSTANCE;
            });
        }
        mStripRow = mCurrentInputView.findViewById(R.id.kb_strip_row);
        mOneHandedRailTopCap = mCurrentInputView.findViewById(R.id.kb_one_handed_rail_top_cap);
        mDockedBottomSpacer = mCurrentInputView.findViewById(R.id.kb_docked_bottom_spacer);
        mEmojiSearchPanel = mCurrentInputView.findViewById(R.id.kb_emoji_search_panel);
        mStripContainer = mCurrentInputView.findViewById(R.id.strip_container);
        mBackgroundGatheringIndicator = mCurrentInputView.findViewById(R.id.backgroundGatheringIndicator);
        if (mBackgroundGatheringIndicator != null) {
            mBackgroundGatheringIndicator.setVisibility(View.GONE);
        }

        // Paint active palette backgrounds immediately on inflation to prevent any white/gray frame flash.
        mCurrentInputView.setBackgroundColor(Color.TRANSPARENT);
        final SettingsValues currentValues = Settings.getValues();
        if (currentValues != null && currentValues.mColors != null) {
            final Colors colors = currentValues.mColors;
            colors.setBackground(mMainKeyboardFrame, ColorType.MAIN_BACKGROUND);
            applyStripSurface(mStripContainer, colors);
            applyStripSurface(mEmojiTabStripView, colors);
            applyStripSurface(mClipboardStripScrollView, colors);
            updateOneHandedStripAlignment(currentValues);
            applyDockedBottomOffset(currentValues);
        }

        prefs.registerOnSharedPreferenceChangeListener(mSuggestionStripView);
        prefs.registerOnSharedPreferenceChangeListener(mClipboardHistoryView);
        PointerTracker.switchTo(mKeyboardView);
        return mCurrentInputView;
    }

    public CapsMode getKeyboardCapsMode() {
        Keyboard keyboard = getKeyboard();
        if (keyboard == null) {
            return CapsMode.OFF;
        }
        return keyboard.mId.getElement().getCapsMode();
    }

    public String getCurrentKeyboardScript() {
        if (null == mKeyboardLayoutSet) {
            return ScriptUtils.SCRIPT_UNKNOWN;
        }
        return mKeyboardLayoutSet.getScript();
    }

    public void switchToSubtype(InputMethodSubtype subtype) {
        mLatinIME.switchToSubtype(subtype);
    }

    // used for debug
    public String getLocaleAndConfidenceInfo() {
        return mLatinIME.getLocaleAndConfidenceInfo();
    }

    public void markThemeNeedsReloadOnly() {
        mThemeNeedsReload = true;
    }

    /** Marks the theme as outdated. The theme will be reloaded next time the keyboard is shown.
     *  If the keyboard is currently showing, theme will be reloaded immediately. */
    public void setThemeNeedsReload() {
        mThemeNeedsReload = true;
        if (mLatinIME == null || mCurrentInputView == null || mKeyboardView == null || !mLatinIME.isInputViewShown())
            return; // will be reloaded right before showing IME

        if (mLatinIME instanceof RhemaLatinIME) {
            RhemaLatinIME.requestLiveReload();
            return;
        }

        // Hide and show IME, showing will trigger the reload.
        // Reloading while IME is shown is glitchy, and hiding / showing is so fast the user shouldn't notice.
        mLatinIME.hideWindow();
        try {
            mLatinIME.showWindow(true);
        } catch (IllegalStateException e) {
            // in tests isInputViewShown returns true, but showWindow throws "IllegalStateException: Window token is not set yet."
        }
    }

    // private SwitchActions implementation so e.g. setEmojiKeyboard can only be called via KeyboardState (avoid inconsistencies!)
    private class SwitchActions implements KeyboardState.SwitchActions {
        @Override
        public void setAlphabetKeyboard(@NonNull ShiftMode shiftMode) {
            if (DEBUG_ACTION) {
                Log.d(TAG, "setAlphabetKeyboard");
            }
            setKeyboard(shiftMode.element, KeyboardSwitchState.OTHER);
        }

        @Override
        public void setSymbolsKeyboard() {
            if (DEBUG_ACTION) {
                Log.d(TAG, "setSymbolsKeyboard");
            }
            setKeyboard(KeyboardElement.SYMBOLS, KeyboardSwitchState.OTHER);
        }

        @Override
        public void setSymbolsShiftedKeyboard() {
            if (DEBUG_ACTION) {
                Log.d(TAG, "setSymbolsShiftedKeyboard");
            }
            setKeyboard(KeyboardElement.SYMBOLS_SHIFTED, KeyboardSwitchState.SYMBOLS_SHIFTED);
        }

        @Override
        public void setEmojiKeyboard() {
            if (DEBUG_ACTION) {
                Log.d(TAG, "setEmojiKeyboard");
            }
            cancelPanelAnimator(mEmojiPalettesView);
            cancelPanelAnimator(mClipboardHistoryView);
            dismissExternalInlineBarIfAny();
            dismissModesBar();
            dismissOverflowToolsPanelImmediate();
            dismissAiPolishPanelImmediate();
            dismissLayoutsPanelImmediate();
            dismissResizeOverlay();
            exitEmojiSearchMode(false);
            mMainKeyboardFrame.setVisibility(View.VISIBLE);
            if (mStripRow != null) mStripRow.setVisibility(View.VISIBLE);
            // The visibility of {@link #mKeyboardView} must be aligned with {@link #MainKeyboardFrame}.
            // @see #getVisibleKeyboardView() and
            // @see LatinIME#onComputeInset(android.inputmethodservice.InputMethodService.Insets)
            mKeyboardView.setVisibility(View.GONE);
            mSuggestionStripView.setVisibility(View.GONE);
            mStripContainer.setVisibility(getSecondaryStripVisibility());
            mClipboardStripScrollView.setVisibility(View.GONE);
            mEmojiTabStripView.setVisibility(View.VISIBLE);
            mClipboardHistoryView.setVisibility(View.GONE);
            mClipboardHistoryView.stopClipboardHistory();
            final SettingsValues sv = Settings.getValues();
            if (sv != null) {
                updateOneHandedStripAlignment(sv);
                applyDockedBottomOffset(sv);
            }
            mEmojiPalettesView.startEmojiPalettes(mKeyboardView.getKeyVisualAttribute(),
                mLatinIME.getCurrentInputEditorInfo(), mLatinIME.mKeyboardActionListener);
            mEmojiPalettesView.bringToFront();
            animatePanelIn(mEmojiPalettesView);
        }

        @Override
        public void setClipboardKeyboard() {
            if (DEBUG_ACTION) {
                Log.d(TAG, "setClipboardKeyboard");
            }
            cancelPanelAnimator(mEmojiPalettesView);
            cancelPanelAnimator(mClipboardHistoryView);
            dismissExternalInlineBarIfAny();
            dismissModesBar();
            dismissOverflowToolsPanelImmediate();
            dismissAiPolishPanelImmediate();
            dismissLayoutsPanelImmediate();
            dismissResizeOverlay();
            exitEmojiSearchMode(false);
            mMainKeyboardFrame.setVisibility(View.VISIBLE);
            if (mStripRow != null) mStripRow.setVisibility(View.VISIBLE);
            // The visibility of {@link #mKeyboardView} must be aligned with {@link #MainKeyboardFrame}.
            // @see #getVisibleKeyboardView() and
            // @see LatinIME#onComputeInset(android.inputmethodservice.InputMethodService.Insets)
            mKeyboardView.setVisibility(View.GONE);
            mEmojiTabStripView.setVisibility(View.GONE);
            mSuggestionStripView.setVisibility(View.GONE);
            mStripContainer.setVisibility(getSecondaryStripVisibility());
            mClipboardStripScrollView.setVisibility(View.VISIBLE);
            mEmojiPalettesView.setVisibility(View.GONE);
            mEmojiPalettesView.stopEmojiPalettes();
            final SettingsValues sv = Settings.getValues();
            if (sv != null) {
                updateOneHandedStripAlignment(sv);
                applyDockedBottomOffset(sv);
            }
            mClipboardHistoryView.startClipboardHistory(mLatinIME.getClipboardHistoryManager(), mKeyboardView.getKeyVisualAttribute(),
                mLatinIME.getCurrentInputEditorInfo(), mLatinIME.mKeyboardActionListener);
            mClipboardHistoryView.bringToFront();
            animatePanelIn(mClipboardHistoryView);
        }

        @Override
        public void setNumpadKeyboard() {
            if (DEBUG_ACTION) {
                Log.d(TAG, "setNumpadKeyboard");
            }
            setKeyboard(KeyboardElement.NUMPAD, KeyboardSwitchState.OTHER);
        }

        @Override
        public void setDpadKeyboard() {
            if (DEBUG_ACTION) {
                Log.d(TAG, "setDpadKeyboard");
            }
            setKeyboard(KeyboardElement.DPAD, KeyboardSwitchState.OTHER);
        }

        @Override
        public void startDoubleTapShiftKeyTimer() {
            if (DEBUG_TIMER_ACTION) {
                Log.d(TAG, "startDoubleTapShiftKeyTimer");
            }
            MainKeyboardView keyboardView = getMainKeyboardView();
            if (keyboardView != null) {
                keyboardView.startDoubleTapShiftKeyTimer();
            }
        }

        @Override
        public void cancelDoubleTapShiftKeyTimer() {
            if (DEBUG_TIMER_ACTION) {
                Log.d(TAG, "cancelDoubleTapShiftKeyTimer");
            }
            MainKeyboardView keyboardView = getMainKeyboardView();
            if (keyboardView != null) {
                keyboardView.cancelDoubleTapShiftKeyTimer();
            }
        }

        @Override
        public void setOneHandedModeEnabled(boolean enabled) {
            KeyboardSwitcher.this.setOneHandedModeEnabled(enabled, false);
        }

        @Override
        public void switchOneHandedMode() {
            mKeyboardViewWrapper.switchOneHandedModeSide();
            final Settings settings = Settings.getInstance();
            final SettingsValues current = settings.getCurrent();
            settings.writeOneHandedModeGravity(mKeyboardViewWrapper.getOneHandedGravity());
            final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
            if (ctx != null) {
                if (current != null) {
                    settings.loadSettings(ctx, current.mLocale, current.mInputAttributes);
                } else {
                    settings.loadSettings(ctx);
                }
            }
            final SettingsValues updated = Settings.getValues();
            if (updated != null) {
                updateOneHandedStripAlignment(updated);
            }
        }

        @Override
        public void setFloatingKeyboardEnabled(boolean enabled) {
            final Context ctx = mThemeContext != null ? mThemeContext : mLatinIME;
            final Settings settings = Settings.getInstance();
            final SettingsValues current = settings.getCurrent();
            final boolean changed = (current != null && enabled != current.mIsFloatingKeyboard);
            if (changed) {
                mSuppressNextPanelCloseAnimation = true;
                dismissOverflowToolsPanelImmediate();
                dismissAiPolishPanelImmediate();
                dismissResizeOverlay();
                if (ctx != null) {
                    SettingsKt.setFullFloatKeyboardEnabled(ctx, false);
                    SettingsKt.setFloatingKeyboardEnabled(ctx, enabled);
                    settings.loadSettings(ctx, current.mLocale, current.mInputAttributes);
                }
            }
            if (enabled) FloatingKeyboardUtils.setFloating(mCurrentInputView);
            else FloatingKeyboardUtils.disableFloating(mCurrentInputView);
            setBackgroundGatheringIndicatorPosition();
            if (changed) {
                final SettingsValues updated = Settings.getValues();
                if (updated != null && mKeyboardView != null) {
                    mSuppressNextPanelCloseAnimation = true;
                    setMainKeyboardFrame(updated, KeyboardSwitchState.OTHER);
                }
            }
        }

        @Override
        public boolean popDoubleTapShiftKeyTimer() {
            if (DEBUG_TIMER_ACTION) {
                Log.d(TAG, "isInDoubleTapShiftKeyTimeout");
            }
            MainKeyboardView keyboardView = getMainKeyboardView();
            return keyboardView != null && keyboardView.popDoubleTapShiftKeyTimer();
        }

        // not a SwitchAction, but should only be called from a SwitchAction to avoid inconsistent state / actual layout
        private void setKeyboard(KeyboardElement keyboardElement, @NonNull KeyboardSwitchState toggleState) {
            // with a hardware keyboard we might get here without ever calling onCreateInputView, so don't crash
            if (mKeyboardView == null) return;

            // Make {@link MainKeyboardView} visible and hide {@link EmojiPalettesView}.
            SettingsValues currentSettingsValues = Settings.getValues();
            setMainKeyboardFrame(currentSettingsValues, toggleState);
            // TODO: pass this object to setKeyboard instead of getting the current values.
            MainKeyboardView keyboardView = mKeyboardView;
            Keyboard oldKeyboard = keyboardView.getKeyboard();
            Keyboard newKeyboard = mKeyboardLayoutSet.getKeyboard(keyboardElement);
            keyboardView.setKeyboard(newKeyboard);
            mCurrentInputView.setKeyboardTopPadding(newKeyboard.mTopPadding);
            keyboardView.setKeyPreviewPopupEnabled(currentSettingsValues.mKeyPreviewPopupOn);
            keyboardView.updateShortcutKey(mRichImm.isShortcutImeReady());
            boolean subtypeChanged = (oldKeyboard == null) || !newKeyboard.mId.getSubtype().equals(oldKeyboard.mId.getSubtype());
            int languageOnSpacebarFormatType = LanguageOnSpacebarUtils.getLanguageOnSpacebarFormatType(newKeyboard.mId.getSubtype());
            boolean hasMultipleEnabledIMEsOrSubtypes = mRichImm.hasMultipleEnabledIMEsOrSubtypes(true);
            keyboardView.startDisplayLanguageOnSpacebar(subtypeChanged, languageOnSpacebarFormatType, hasMultipleEnabledIMEsOrSubtypes);

            if (currentSettingsValues.needsToLookupSuggestions()
                && (currentSettingsValues.mInlineEmojiSearch || currentSettingsValues.mSuggestEmojis)) {
                EmojiParserKt.loadEmojiDefaultVersionsAndPopupSpecs(mThemeContext);
            }
        }
    }
}
