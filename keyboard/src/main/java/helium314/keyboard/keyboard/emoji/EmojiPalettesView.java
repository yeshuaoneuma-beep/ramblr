/*
 * Copyright (C) 2013 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.keyboard.emoji;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.BlendModeColorFilterCompat;
import androidx.core.graphics.BlendModeCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.yeshua.rhemacadence.keyboard.KeyboardMotionUtil;
import com.yeshua.rhemacadence.keyboard.KeyboardTransparencyStyle;
import com.yeshua.rhemacadence.keyboard.OneUiKeyboardColors;

import helium314.keyboard.event.HapticEvent;
import helium314.keyboard.keyboard.Key;
import helium314.keyboard.keyboard.KeyboardActionListener;
import helium314.keyboard.keyboard.KeyboardLayoutSet;
import helium314.keyboard.keyboard.KeyboardSwitcher;
import helium314.keyboard.keyboard.KeyboardView;
import helium314.keyboard.keyboard.internal.KeyVisualAttributes;
import helium314.keyboard.keyboard.internal.keyboard_parser.EmojiParserKt;
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode;
import helium314.keyboard.latin.AudioAndHapticFeedbackManager;
import helium314.keyboard.latin.dictionary.Dictionary;
import helium314.keyboard.latin.dictionary.DictionaryFactory;
import helium314.keyboard.latin.R;
import helium314.keyboard.latin.RichInputMethodManager;
import helium314.keyboard.latin.RichInputMethodSubtype;
import helium314.keyboard.latin.SingleDictionaryFacilitator;
import helium314.keyboard.latin.common.ColorType;
import helium314.keyboard.latin.common.Colors;
import helium314.keyboard.latin.settings.Settings;
import helium314.keyboard.latin.settings.SettingsValues;
import helium314.keyboard.latin.utils.DictionaryInfoUtils;
import helium314.keyboard.latin.utils.ResourceUtils;

import static helium314.keyboard.latin.common.Constants.NOT_A_COORDINATE;

/**
 * Shaded minimalist Emoji & Kaomoji drawer:
 * - Shaded top header bar: `<` back, rounded `"Search emojis"` pill, white-outlined `Emoji | Kaomoji` mode pill
 * - Pure-OLED grid canvas hosting emoji `ViewPager2` and adaptive `KaomojiGridAdapter` `RecyclerView`
 * - Shaded bottom category rail: `abc`, 8 emoji categories with active tonal highlight pill, and repeat Backspace
 */
public final class EmojiPalettesView extends LinearLayout
        implements View.OnClickListener, EmojiViewCallback {

    public enum DrawerMode {
        EMOJI,
        KAOMOJI
    }

    private static final class PagerViewHolder extends RecyclerView.ViewHolder {
        private long mCategoryId;

        private PagerViewHolder(View itemView) {
            super(itemView);
        }
    }

    private final class PagerAdapter extends RecyclerView.Adapter<PagerViewHolder> {
        private boolean mInitialized;
        private final Map<Integer, RecyclerView> mViews = new HashMap<>(mEmojiCategory.getShownCategories().size());

        private PagerAdapter(ViewPager2 pager) {
            setHasStableIds(true);
            pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
                @Override
                public void onPageSelected(int position) {
                    var categoryId = (int) getItemId(position);
                    setCurrentCategory(EmojiCategory.Category.getEntries().get(categoryId), false, true);
                    var recyclerView = mViews.get(position);
                    if (recyclerView != null) {
                        updateState(recyclerView, categoryId);
                    }
                }
            });
        }

        @Override
        public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
            recyclerView.setItemViewCacheSize(mEmojiCategory.getShownCategories().size());
        }

        @NonNull
        @Override
        public PagerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            var view = LayoutInflater.from(parent.getContext()).inflate(R.layout.emoji_category_view, parent, false);
            var viewHolder = new PagerViewHolder(view);
            var emojiRecyclerView = getRecyclerView(view);

            emojiRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                    super.onScrollStateChanged(recyclerView, newState);
                }

                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    updateState(recyclerView, viewHolder.mCategoryId);
                }
            });

            emojiRecyclerView.setPersistentDrawingCache(PERSISTENT_NO_CACHE);
            return viewHolder;
        }

        @Override
        public void onBindViewHolder(PagerViewHolder holder, int position) {
            holder.mCategoryId = getItemId(position);
            var recyclerView = getRecyclerView(holder.itemView);
            mViews.put(position, recyclerView);
            recyclerView.setAdapter(new EmojiPalettesAdapter(
                mEmojiCategory,
                EmojiCategory.Category.getEntries().get((int) holder.mCategoryId),
                EmojiPalettesView.this
            ));

            if (!mInitialized) {
                recyclerView.scrollToPosition(mEmojiCategory.getCurrentCategoryPageId());
                mInitialized = true;
            }
        }

        @Override
        public int getItemCount() {
            return mEmojiCategory.getShownCategories().size();
        }

        @Override
        public void onViewDetachedFromWindow(PagerViewHolder holder) {
            if (holder.mCategoryId == EmojiCategory.Category.RECENTS.ordinal()) {
                getRecentsKeyboard().flushPendingRecentKeys();
                RecyclerView.Adapter<?> adapter = getRecyclerView(holder.itemView).getAdapter();
                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
            }
        }

        @Override
        public long getItemId(int position) {
            return mEmojiCategory.getShownCategories().get(position).getCategory().ordinal();
        }

        private static RecyclerView getRecyclerView(View view) {
            return view.findViewById(R.id.emoji_keyboard_list);
        }

        private void invalidateAllPageViews() {
            for (RecyclerView rv : mViews.values()) {
                if (rv == null) continue;
                for (int i = 0; i < rv.getChildCount(); i++) {
                    View child = rv.getChildAt(i);
                    if (child instanceof EmojiPageKeyboardView pageView) {
                        pageView.invalidateAllKeys();
                    }
                }
            }
        }

        private void refreshPageViewColors(@NonNull Colors colors) {
            for (RecyclerView rv : mViews.values()) {
                if (rv == null) continue;
                for (int i = 0; i < rv.getChildCount(); i++) {
                    View child = rv.getChildAt(i);
                    if (child instanceof EmojiPageKeyboardView pageView) {
                        pageView.refreshColorsInPlace(colors);
                    }
                }
            }
        }

        private void updateState(@NonNull RecyclerView recyclerView, long categoryId) {
            if (categoryId != mEmojiCategory.getCurrentCategory().ordinal()) {
                return;
            }

            final int offset = recyclerView.computeVerticalScrollOffset();
            final int extent = recyclerView.computeVerticalScrollExtent();
            final int range = recyclerView.computeVerticalScrollRange();
            if (range > extent && mEmojiCategoryPageIndicatorView != null) {
                final float percentage = offset / (float) (range - extent);
                final int currentCategorySize = mEmojiCategory.getCurrentCategoryPageCount();
                final int a = (int) (percentage * currentCategorySize);
                final float b = percentage * currentCategorySize - a;
                mEmojiCategoryPageIndicatorView.setCategoryPageId(currentCategorySize, a, b);
            }

            LinearLayoutManager layoutManager = (LinearLayoutManager) recyclerView.getLayoutManager();
            if (layoutManager != null) {
                final int firstCompleteVisibleBoard = layoutManager.findFirstCompletelyVisibleItemPosition();
                final int firstVisibleBoard = layoutManager.findFirstVisibleItemPosition();
                mEmojiCategory.setCurrentCategoryPageId(
                        firstCompleteVisibleBoard > 0 ? firstCompleteVisibleBoard : firstVisibleBoard);
            }
        }
    }

    private static SingleDictionaryFacilitator sDictionaryFacilitator;

    private boolean initialized = false;
    private Colors mColors;
    private final EmojiLayoutParams mEmojiLayoutParams;
    private DrawerMode mDrawerMode = DrawerMode.EMOJI;

    private LinearLayout mTabStrip;
    private LinearLayout mInlineHeaderBar;
    private View mHeaderDivider;
    private View mBottomRailDivider;
    private FrameLayout mContentContainer;
    private LinearLayout mCategoryBar;

    private View mEmojiSearchBtn;
    private LinearLayout mModeSwitcher;
    private ImageButton mModeEmojiBtn;
    private TextView mModeKaomojiBtn;
    private TextView mEmojiAbcBtn;
    private ImageButton mEmojiDeleteBtn;

    private RecyclerView mKaomojiGrid;
    private KaomojiGridAdapter mKaomojiAdapter;
    private boolean mKaomojiBound = false;

    private EmojiCategoryPageIndicatorView mEmojiCategoryPageIndicatorView;
    private KeyboardActionListener mKeyboardActionListener = KeyboardActionListener.EMPTY_LISTENER;
    private final EmojiCategory mEmojiCategory;
    private ViewPager2 mPager;
    private PagerAdapter mPagerAdapter;

    private int mLastBuiltWidth = -1;
    private int mLastBuiltHeight = -1;
    private boolean mLastBuiltCompact = false;
    private float mLastBuiltEmojiScale = -1f;

    private final Handler mDeleteRepeatHandler = new Handler(Looper.getMainLooper());
    private boolean mDeleteRepeating = false;
    private final Runnable mDeleteRepeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mDeleteRepeating || mEmojiDeleteBtn == null) return;
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.DELETE, mEmojiDeleteBtn, HapticEvent.KEY_REPEAT);
            mKeyboardActionListener.onCodeInput(KeyCode.DELETE, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
            mDeleteRepeatHandler.postDelayed(this, 55L);
        }
    };

    public EmojiPalettesView(final Context context, final AttributeSet attrs) {
        this(context, attrs, R.attr.emojiPalettesViewStyle);
    }

    public EmojiPalettesView(final Context context, final AttributeSet attrs, final int defStyle) {
        super(context, attrs, defStyle);
        mColors = Settings.getValues().mColors;
        final KeyboardLayoutSet.Builder builder = new KeyboardLayoutSet.Builder(context, null, null);
        final Resources res = context.getResources();
        mEmojiLayoutParams = new EmojiLayoutParams(res);
        builder.setSubtype(RichInputMethodSubtype.Companion.getEmojiSubtype());
        builder.setKeyboardGeometry(ResourceUtils.getKeyboardWidth(context, Settings.getValues()),
                mEmojiLayoutParams.getEmojiKeyboardHeight());
        final KeyboardLayoutSet layoutSet = builder.build();
        final TypedArray emojiPalettesViewAttr = context.obtainStyledAttributes(attrs,
                R.styleable.EmojiPalettesView, defStyle, R.style.EmojiPalettesView);
        mEmojiCategory = new EmojiCategory(context, layoutSet, emojiPalettesViewAttr);
        final SettingsValues initialSv = Settings.getValues();
        if (initialSv != null) {
            mLastBuiltWidth = ResourceUtils.getKeyboardWidth(context, initialSv);
            mLastBuiltHeight = ResourceUtils.getSecondaryKeyboardHeight(res, initialSv);
            mLastBuiltCompact = initialSv.isCompactWidthMode();
            mLastBuiltEmojiScale = initialSv.mFontSizeMultiplierEmoji;
        }
        emojiPalettesViewAttr.recycle();
        setFitsSystemWindows(true);
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        final Resources res = getContext().getResources();
        final int width = ResourceUtils.getKeyboardWidth(getContext(), Settings.getValues())
                + getPaddingLeft() + getPaddingRight();
        final int height = ResourceUtils.getSecondaryKeyboardHeight(res, Settings.getValues())
                + getPaddingTop() + getPaddingBottom();
        if (mEmojiCategoryPageIndicatorView != null) {
            mEmojiCategoryPageIndicatorView.mWidth = width;
        }
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cancelDeleteRepeat();
        cancelAllAnimations();
    }

    @NonNull
    public DrawerMode getDrawerMode() {
        return mDrawerMode;
    }

    public void setDrawerMode(@NonNull final DrawerMode mode, final boolean animate) {
        final boolean changed = (mDrawerMode != mode);
        mDrawerMode = mode;
        if (!initialized) {
            return;
        }
        final Context ctx = getContext();
        final boolean runAnim = animate && changed && KeyboardMotionUtil.INSTANCE.areAnimationsEnabled(ctx);

        if (mode == DrawerMode.KAOMOJI) {
            ensureKaomojiGridBound();
            if (mPager != null) {
                mPager.animate().cancel();
                mPager.setAlpha(1f);
                mPager.setVisibility(View.GONE);
            }
            if (mKaomojiGrid != null) {
                mKaomojiGrid.animate().cancel();
                mKaomojiGrid.setVisibility(View.VISIBLE);
                if (runAnim) {
                    mKaomojiGrid.setAlpha(0.75f);
                    mKaomojiGrid.animate()
                            .alpha(1f)
                            .setDuration(KeyboardMotionUtil.DURATION_ICON_MORPH_MS)
                            .setInterpolator(KeyboardMotionUtil.INSTANCE.getENTER_INTERPOLATOR())
                            .start();
                } else {
                    mKaomojiGrid.setAlpha(1f);
                }
            }
            updateBottomRailCategoryHighlights(null, false);
        } else {
            if (mKaomojiGrid != null) {
                mKaomojiGrid.animate().cancel();
                mKaomojiGrid.setAlpha(1f);
                mKaomojiGrid.setVisibility(View.GONE);
            }
            if (mPager != null) {
                mPager.animate().cancel();
                mPager.setVisibility(View.VISIBLE);
                if (runAnim) {
                    mPager.setAlpha(0.75f);
                    mPager.animate()
                            .alpha(1f)
                            .setDuration(KeyboardMotionUtil.DURATION_ICON_MORPH_MS)
                            .setInterpolator(KeyboardMotionUtil.INSTANCE.getENTER_INTERPOLATOR())
                            .start();
                } else {
                    mPager.setAlpha(1f);
                }
            }
            updateBottomRailCategoryHighlights(mEmojiCategory.getCurrentCategory(), runAnim);
        }
        updateModeSwitcherStyles(runAnim);
    }

    private void ensureKaomojiGridBound() {
        if (mKaomojiGrid == null) return;
        final Context ctx = getContext();
        final Colors colors = getActiveColors();
        if (!mKaomojiBound || mKaomojiAdapter == null) {
            final List<String> items = KaomojiRepository.loadAll(ctx);
            mKaomojiAdapter = new KaomojiGridAdapter(items, colors, this::onKaomojiSelected);
            mKaomojiGrid.setLayoutManager(mKaomojiAdapter.createLayoutManager(ctx, isCompactWidthMode()));
            mKaomojiGrid.setAdapter(mKaomojiAdapter);
            mKaomojiBound = true;
        }
    }

    private void onKaomojiSelected(@NonNull final String kaomoji) {
        if (kaomoji.isEmpty()) return;
        AudioAndHapticFeedbackManager.getInstance()
                .performHapticAndAudioFeedback(KeyCode.MULTIPLE_CODE_POINTS, this, HapticEvent.KEY_PRESS);
        mKeyboardActionListener.onTextInput(kaomoji);
        if (Settings.getValues() != null && Settings.getValues().mAlphaAfterEmojiInEmojiView) {
            mKeyboardActionListener.onCodeInput(KeyCode.ALPHA, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
        }
    }

    private Colors getActiveColors() {
        final SettingsValues sv = Settings.getValues();
        return (sv != null && sv.mColors != null) ? sv.mColors : mColors;
    }

    private boolean isCompactWidthMode() {
        final SettingsValues sv = Settings.getValues();
        return sv != null && sv.isCompactWidthMode();
    }

    private static boolean isHighContrast(@NonNull final Colors colors) {
        return (colors instanceof OneUiKeyboardColors)
                && ((OneUiKeyboardColors) colors).getSpec().isHighContrast();
    }

    private static boolean isDarkSurface(@NonNull final Colors colors) {
        if (colors instanceof OneUiKeyboardColors oneUi) {
            return ColorUtils.calculateLuminance(oneUi.getSpec().getCanvasBackground()) < 0.45;
        }
        final int bg = ColorUtils.setAlphaComponent(colors.get(ColorType.MAIN_BACKGROUND), 0xFF);
        return ColorUtils.calculateLuminance(bg) < 0.45;
    }

    private static int resolveShadedSurfaceColor(@NonNull final Colors colors) {
        if (colors instanceof OneUiKeyboardColors oneUi) {
            return oneUi.getDualRowToolbarBackground();
        }
        if (colors.isGlassTransparencyActive() || colors.getTransparencyStyle() != KeyboardTransparencyStyle.FROSTED) {
            return Color.TRANSPARENT;
        }
        return colors.get(ColorType.STRIP_BACKGROUND);
    }

    private static int resolveHairlineDividerColor(@NonNull final Colors colors) {
        if (colors instanceof OneUiKeyboardColors oneUi) {
            return oneUi.getHairlineDividerColor();
        }
        return ColorUtils.setAlphaComponent(colors.get(ColorType.TOOL_BAR_KEY), 32);
    }

    private void cancelDeleteRepeat() {
        mDeleteRepeating = false;
        mDeleteRepeatHandler.removeCallbacks(mDeleteRepeatRunnable);
    }

    private void cancelAllAnimations() {
        if (mModeEmojiBtn != null) mModeEmojiBtn.animate().cancel();
        if (mModeKaomojiBtn != null) mModeKaomojiBtn.animate().cancel();
        if (mPager != null) mPager.animate().cancel();
        if (mKaomojiGrid != null) mKaomojiGrid.animate().cancel();
        if (mCategoryBar != null) {
            for (int i = 0; i < mCategoryBar.getChildCount(); i++) {
                mCategoryBar.getChildAt(i).animate().cancel();
            }
        }
    }

    private static Drawable wrapAdaptiveIconDrawable(
            @NonNull Context ctx, int resId, int tint, boolean needsShadow) {
        final Drawable raw = ContextCompat.getDrawable(ctx, resId);
        if (raw == null) return null;
        final Drawable fg = raw.mutate();
        fg.setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(tint, BlendModeCompat.SRC_IN));
        if (!needsShadow) return fg;
        final Drawable shadowRaw = ContextCompat.getDrawable(ctx, resId);
        if (shadowRaw == null) return fg;
        final Drawable shadow = shadowRaw.mutate();
        final boolean isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(tint, 0xFF)) >= 0.45;
        final int shadowColor = isLight ? 0x88000000 : 0x88FFFFFF;
        shadow.setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(shadowColor, BlendModeCompat.SRC_IN));
        final int offsetPx = Math.max(1, Math.round(ctx.getResources().getDisplayMetrics().density));
        final LayerDrawable layer = new LayerDrawable(new Drawable[]{shadow, fg});
        layer.setLayerInset(0, 0, offsetPx, 0, -offsetPx);
        return layer;
    }

    private void populateTopHeaderBar() {
        final View switcherTabStrip = KeyboardSwitcher.getInstance().getEmojiTabStrip();
        if (switcherTabStrip instanceof LinearLayout linearStrip
                && linearStrip.getRootView() == getRootView()) {
            mTabStrip = linearStrip;
        } else {
            mTabStrip = null;
        }
        final LinearLayout host;
        if (mTabStrip != null) {
            host = mTabStrip;
            if (mInlineHeaderBar != null) {
                mInlineHeaderBar.setVisibility(View.GONE);
                mInlineHeaderBar.removeAllViews();
            }
        } else {
            host = mInlineHeaderBar;
            if (mInlineHeaderBar != null) {
                mInlineHeaderBar.setVisibility(View.VISIBLE);
            }
        }
        if (host == null) return;

        final Context ctx = getContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final boolean compact = isCompactWidthMode();
        final Colors colors = getActiveColors();
        final OneUiKeyboardColors oneUi = (colors instanceof OneUiKeyboardColors) ? (OneUiKeyboardColors) colors : null;
        final boolean hc = isHighContrast(colors);
        final boolean dark = isDarkSurface(colors);
        final KeyboardTransparencyStyle style = colors.getTransparencyStyle();
        final int glassAlpha = oneUi != null ? oneUi.getEffectiveSurfaceGlassAlphaPercent() : 100;
        final int iconColor = colors.get(ColorType.TOOL_BAR_KEY);
        final boolean needsShadow = colors.needsAdaptiveContrastShadow();

        if (host == mInlineHeaderBar) {
            final ViewGroup.LayoutParams lp = host.getLayoutParams();
            if (lp != null) {
                final int targetH = Math.round((compact ? 36f : 40f) * density);
                if (lp.height != targetH) {
                    lp.height = targetH;
                    host.setLayoutParams(lp);
                }
            }
        }

        host.removeAllViews();
        host.setOrientation(LinearLayout.HORIZONTAL);
        host.setGravity(Gravity.CENTER_VERTICAL);
        host.setBackgroundColor(resolveShadedSurfaceColor(colors));
        final int hPad = Math.round((compact ? 4f : 6f) * density);
        host.setPadding(hPad, 0, hPad, 0);

        if (mHeaderDivider != null) {
            mHeaderDivider.setBackgroundColor(resolveHairlineDividerColor(colors));
        }

        // 1. Left: `<` back button -> alphabet keyboard
        final int backSize = Math.round((compact ? 32f : 36f) * density);
        final int backPad = Math.round((compact ? 6f : 7f) * density);
        final ImageButton backBtn = new ImageButton(ctx, null, 0);
        backBtn.setId(R.id.kb_emoji_back_to_alpha_btn);
        backBtn.setLayoutParams(new LinearLayout.LayoutParams(backSize, backSize));
        backBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        backBtn.setPadding(backPad, backPad, backPad, backPad);
        backBtn.setBackgroundColor(Color.TRANSPARENT);
        backBtn.setContentDescription(ctx.getString(R.string.kb_emoji_back_to_keyboard_desc));
        backBtn.setImageDrawable(wrapAdaptiveIconDrawable(ctx, R.drawable.kb_ic_chevron_left, iconColor, needsShadow));
        backBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.ALPHA, v, HapticEvent.KEY_PRESS);
            mKeyboardActionListener.onCodeInput(KeyCode.ALPHA, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
        });
        host.addView(backBtn);

        // 2. Center: Rounded "Search emojis" pill bar (weight = 1f)
        final int pillHeight = Math.round((compact ? 28f : 30f) * density);
        final LinearLayout searchPill = new LinearLayout(ctx);
        searchPill.setId(R.id.kb_emoji_search_btn);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        final LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(0, pillHeight, 1f);
        final int searchMargin = Math.round((compact ? 4f : 6f) * density);
        searchLp.setMarginStart(searchMargin);
        searchLp.setMarginEnd(searchMargin);
        searchPill.setLayoutParams(searchLp);
        final int pillPadH = Math.round((compact ? 8f : 10f) * density);
        searchPill.setPadding(pillPadH, 0, pillPadH, 0);
        searchPill.setContentDescription(ctx.getString(R.string.kb_emoji_search_desc));
        searchPill.setClickable(true);
        searchPill.setFocusable(true);
        searchPill.setBackground(buildSearchPillDrawable(colors, density, hc, dark, style, glassAlpha, iconColor, oneUi));

        final int searchTextColor = colors.get(ColorType.EMOJI_SEARCH_TEXT);
        final int hintTint = hc ? searchTextColor : ColorUtils.setAlphaComponent(searchTextColor, 165);
        final int searchIconSize = Math.round((compact ? 14f : 15f) * density);
        final ImageView searchIcon = new ImageView(ctx);
        searchIcon.setLayoutParams(new LinearLayout.LayoutParams(searchIconSize, searchIconSize));
        searchIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        searchIcon.setImageDrawable(wrapAdaptiveIconDrawable(ctx, R.drawable.kb_ic_search, hintTint, needsShadow));
        searchPill.addView(searchIcon);

        final TextView searchHint = new TextView(ctx);
        final LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hintLp.setMarginStart(Math.round(6f * density));
        searchHint.setLayoutParams(hintLp);
        searchHint.setText(R.string.kb_emoji_search_placeholder);
        searchHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 12f : 13f);
        searchHint.setSingleLine(true);
        searchHint.setEllipsize(TextUtils.TruncateAt.END);
        searchHint.setTextColor(hintTint);
        if (needsShadow) {
            final boolean isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(searchTextColor, 0xFF)) >= 0.45;
            searchHint.setShadowLayer(2f * density, 0f, 0.6f * density, isLight ? 0xCC000000 : 0xCCFFFFFF);
        }
        searchPill.addView(searchHint);

        searchPill.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.EMOJI_SEARCH, v, HapticEvent.KEY_PRESS);
            KeyboardSwitcher.getInstance().enterEmojiSearchMode();
        });
        mEmojiSearchBtn = searchPill;
        host.addView(searchPill);

        // 3. Right: White-outlined Emoji | Kaomoji mode switcher
        final LinearLayout modeSwitcher = new LinearLayout(ctx);
        modeSwitcher.setId(R.id.kb_emoji_mode_switcher);
        modeSwitcher.setOrientation(LinearLayout.HORIZONTAL);
        modeSwitcher.setGravity(Gravity.CENTER_VERTICAL);
        modeSwitcher.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final int modeH = Math.round((compact ? 28f : 30f) * density);
        final int emojiBtnW = Math.round((compact ? 34f : 40f) * density);
        final int kaomojiBtnW = Math.round((compact ? 36f : 42f) * density);

        final ImageButton emojiModeBtn = new ImageButton(ctx, null, 0);
        emojiModeBtn.setId(R.id.kb_emoji_mode_emoji_btn);
        emojiModeBtn.setLayoutParams(new LinearLayout.LayoutParams(emojiBtnW, modeH));
        emojiModeBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        final int modeIconPad = Math.round((compact ? 5f : 6f) * density);
        emojiModeBtn.setPadding(modeIconPad, modeIconPad, modeIconPad, modeIconPad);
        emojiModeBtn.setContentDescription(ctx.getString(R.string.kb_emoji_mode_emoji_desc));
        emojiModeBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.EMOJI, v, HapticEvent.KEY_PRESS);
            setDrawerMode(DrawerMode.EMOJI, true);
        });
        mModeEmojiBtn = emojiModeBtn;
        modeSwitcher.addView(emojiModeBtn);

        final TextView kaomojiModeBtn = new TextView(ctx);
        kaomojiModeBtn.setId(R.id.kb_emoji_mode_kaomoji_btn);
        final LinearLayout.LayoutParams kaoLp = new LinearLayout.LayoutParams(kaomojiBtnW, modeH);
        kaoLp.setMarginStart(Math.round(2f * density));
        kaomojiModeBtn.setLayoutParams(kaoLp);
        kaomojiModeBtn.setGravity(Gravity.CENTER);
        kaomojiModeBtn.setSingleLine(true);
        kaomojiModeBtn.setIncludeFontPadding(false);
        kaomojiModeBtn.setText(":-)");
        kaomojiModeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 11.5f : 12.5f);
        kaomojiModeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        kaomojiModeBtn.setContentDescription(ctx.getString(R.string.kb_emoji_mode_kaomoji_desc));
        kaomojiModeBtn.setClickable(true);
        kaomojiModeBtn.setFocusable(true);
        kaomojiModeBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.EMOJI, v, HapticEvent.KEY_PRESS);
            setDrawerMode(DrawerMode.KAOMOJI, true);
        });
        mModeKaomojiBtn = kaomojiModeBtn;
        modeSwitcher.addView(kaomojiModeBtn);

        mModeSwitcher = modeSwitcher;
        host.addView(modeSwitcher);
        updateModeSwitcherStyles(false);
    }

    private static Drawable buildSearchPillDrawable(
            @NonNull Colors colors, float density, boolean hc, boolean dark,
            KeyboardTransparencyStyle style, int glassAlpha, int iconColor,
            @Nullable OneUiKeyboardColors oneUi) {
        final GradientDrawable pill = new GradientDrawable();
        pill.setShape(GradientDrawable.RECTANGLE);
        pill.setCornerRadius(16f * density);
        final int rawBg = colors.get(ColorType.EMOJI_SEARCH_BACKGROUND);

        if (style == KeyboardTransparencyStyle.OUTLINED) {
            final int wireColor = oneUi != null
                    ? oneUi.resolveWireframeOutlineColor(OneUiKeyboardColors.KeySlot.FUNCTIONAL)
                    : iconColor;
            pill.setColor(Color.TRANSPARENT);
            pill.setStroke(Math.max(1, Math.round(1.25f * density)), wireColor);
        } else if (style == KeyboardTransparencyStyle.MINIMAL) {
            pill.setColor(Color.TRANSPARENT);
            pill.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(iconColor, 90));
        } else if (hc) {
            pill.setColor(rawBg);
            final int border = (oneUi != null && oneUi.getSpec().getKeyBorder() != null)
                    ? oneUi.getSpec().getKeyBorder()
                    : iconColor;
            pill.setStroke(Math.max(1, Math.round(1.25f * density)), border);
        } else if (glassAlpha <= 0) {
            pill.setColor(Color.TRANSPARENT);
            pill.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(iconColor, 96));
        } else if (glassAlpha < 98) {
            final int scaled = Math.max(0, Math.min(255, Math.round((Color.alpha(rawBg) * glassAlpha) / 100f)));
            pill.setColor(ColorUtils.setAlphaComponent(rawBg, scaled));
            final int rimAlpha = Math.round(115f * Math.min(1f, glassAlpha / 25f));
            if (rimAlpha > 0) {
                pill.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(iconColor, rimAlpha));
            }
        } else {
            final int shadedFill = dark
                    ? ColorUtils.blendARGB(rawBg, Color.WHITE, 0.05f)
                    : ColorUtils.blendARGB(rawBg, Color.BLACK, 0.04f);
            pill.setColor(shadedFill);
        }
        return pill;
    }

    private void updateModeSwitcherStyles(final boolean animate) {
        if (mModeEmojiBtn == null || mModeKaomojiBtn == null) return;
        final Context ctx = getContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final Colors colors = getActiveColors();
        final OneUiKeyboardColors oneUi = (colors instanceof OneUiKeyboardColors) ? (OneUiKeyboardColors) colors : null;
        final boolean hc = isHighContrast(colors);
        final boolean dark = isDarkSurface(colors);
        final KeyboardTransparencyStyle style = colors.getTransparencyStyle();
        final int glassAlpha = oneUi != null ? oneUi.getEffectiveSurfaceGlassAlphaPercent() : 100;
        final boolean needsShadow = colors.needsAdaptiveContrastShadow();

        final int activeFg;
        final int strokeColor;
        if (hc) {
            activeFg = colors.get(ColorType.EMOJI_CATEGORY_SELECTED);
            strokeColor = activeFg;
        } else if (dark) {
            activeFg = Color.WHITE;
            strokeColor = Color.WHITE;
        } else {
            activeFg = 0xFF111318;
            strokeColor = 0xFF111318;
        }
        final int inactiveBase = colors.get(ColorType.TOOL_BAR_KEY);
        final int inactiveFg = hc ? inactiveBase : ColorUtils.setAlphaComponent(inactiveBase, 0x99);

        final boolean emojiActive = (mDrawerMode == DrawerMode.EMOJI);
        final boolean kaomojiActive = (mDrawerMode == DrawerMode.KAOMOJI);

        mModeEmojiBtn.setSelected(emojiActive);
        mModeKaomojiBtn.setSelected(kaomojiActive);

        mModeEmojiBtn.clearColorFilter();
        mModeEmojiBtn.setImageDrawable(wrapAdaptiveIconDrawable(
                ctx, R.drawable.kb_ic_emoji, emojiActive ? activeFg : inactiveFg, needsShadow));

        mModeKaomojiBtn.setTextColor(kaomojiActive ? activeFg : inactiveFg);
        if (needsShadow) {
            final boolean isLight = ColorUtils.calculateLuminance(
                    ColorUtils.setAlphaComponent(kaomojiActive ? activeFg : inactiveFg, 0xFF)) >= 0.45;
            mModeKaomojiBtn.setShadowLayer(2f * density, 0f, 0.6f * density, isLight ? 0xCC000000 : 0xCCFFFFFF);
        } else {
            mModeKaomojiBtn.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT);
        }

        final GradientDrawable activePill = new GradientDrawable();
        activePill.setShape(GradientDrawable.RECTANGLE);
        activePill.setCornerRadius(15f * density);
        activePill.setStroke(Math.max(2, Math.round(1.5f * density)), strokeColor);
        if (style != KeyboardTransparencyStyle.FROSTED || glassAlpha <= 0 || hc) {
            activePill.setColor(Color.TRANSPARENT);
        } else {
            final int subtleFill = dark
                    ? ColorUtils.setAlphaComponent(Color.WHITE, 22)
                    : ColorUtils.setAlphaComponent(Color.BLACK, 14);
            activePill.setColor(subtleFill);
        }

        mModeEmojiBtn.setBackground(emojiActive ? activePill : null);
        mModeKaomojiBtn.setBackground(kaomojiActive ? activePill : null);
        if (!emojiActive) mModeEmojiBtn.setBackgroundColor(Color.TRANSPARENT);
        if (!kaomojiActive) mModeKaomojiBtn.setBackgroundColor(Color.TRANSPARENT);

        mModeEmojiBtn.animate().cancel();
        mModeKaomojiBtn.animate().cancel();
        final boolean runAnim = animate && KeyboardMotionUtil.INSTANCE.areAnimationsEnabled(ctx);
        final View activeView = emojiActive ? mModeEmojiBtn : mModeKaomojiBtn;
        final View inactiveView = emojiActive ? mModeKaomojiBtn : mModeEmojiBtn;
        inactiveView.setScaleX(1f);
        inactiveView.setScaleY(1f);
        inactiveView.setAlpha(1f);
        if (runAnim) {
            activeView.setScaleX(0.92f);
            activeView.setScaleY(0.92f);
            activeView.setAlpha(0.78f);
            activeView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(KeyboardMotionUtil.DURATION_ICON_MORPH_MS)
                    .setInterpolator(KeyboardMotionUtil.INSTANCE.getENTER_INTERPOLATOR())
                    .start();
        } else {
            activeView.setScaleX(1f);
            activeView.setScaleY(1f);
            activeView.setAlpha(1f);
        }
    }

    private void addCategoryTab(@NonNull LinearLayout host, @NonNull EmojiCategory.Category category) {
        final boolean compact = isCompactWidthMode();
        final float density = getResources().getDisplayMetrics().density;
        final ImageView iconView = new ImageView(getContext());
        final int padH = Math.round((compact ? 4f : 6f) * density);
        final int padV = Math.round((compact ? 5f : 6f) * density);
        iconView.setPadding(padH, padV, padH, padV);
        iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iconView.setImageResource(mEmojiCategory.getCategoryTabIcon(category));
        iconView.setContentDescription(mEmojiCategory.getAccessibilityDescription(category));
        iconView.setTag(category);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        final int vMargin = Math.round((compact ? 3f : 4f) * density);
        final int hMargin = Math.round(1f * density);
        lp.setMargins(hMargin, vMargin, hMargin, vMargin);
        iconView.setLayoutParams(lp);
        iconView.setOnClickListener(this);
        if (category == EmojiCategory.Category.RECENTS) {
            iconView.setOnLongClickListener(v -> {
                AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_LONG_PRESS);
                clearRecentKeys();
                return true;
            });
        }
        applyCategoryTabStyle(iconView, false, false);
        host.addView(iconView);
    }

    private void applyCategoryTabStyle(@NonNull ImageView tabView, boolean selected, boolean animate) {
        final Context ctx = getContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final Colors colors = getActiveColors();
        final OneUiKeyboardColors oneUi = (colors instanceof OneUiKeyboardColors) ? (OneUiKeyboardColors) colors : null;
        final boolean hc = isHighContrast(colors);
        final boolean dark = isDarkSurface(colors);
        final KeyboardTransparencyStyle style = colors.getTransparencyStyle();
        final int glassAlpha = oneUi != null ? oneUi.getEffectiveSurfaceGlassAlphaPercent() : 100;

        final int activeTint;
        if (hc) {
            activeTint = colors.get(ColorType.EMOJI_CATEGORY_SELECTED);
        } else if (dark) {
            activeTint = Color.WHITE;
        } else {
            activeTint = 0xFF111318;
        }
        final int inactiveBase = colors.get(ColorType.EMOJI_CATEGORY);
        final int inactiveTint = hc
                ? inactiveBase
                : ColorUtils.setAlphaComponent(inactiveBase, 0x94);

        final int tint = selected ? activeTint : inactiveTint;
        tabView.setSelected(selected);
        tabView.setImageTintList(null);
        final Object tagObj = tabView.getTag();
        if (tagObj instanceof EmojiCategory.Category category) {
            tabView.clearColorFilter();
            tabView.setImageDrawable(wrapAdaptiveIconDrawable(
                    ctx,
                    mEmojiCategory.getCategoryTabIcon(category),
                    tint,
                    colors.needsAdaptiveContrastShadow()));
        } else {
            tabView.setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                    tint, BlendModeCompat.SRC_IN));
        }

        if (selected) {
            final GradientDrawable pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(12f * density);
            if (hc) {
                pill.setColor(Color.TRANSPARENT);
                pill.setStroke(Math.max(2, Math.round(1.5f * density)), activeTint);
            } else if (style == KeyboardTransparencyStyle.OUTLINED || style == KeyboardTransparencyStyle.MINIMAL) {
                pill.setColor(Color.TRANSPARENT);
                pill.setStroke(Math.max(1, Math.round(1.25f * density)), activeTint);
            } else if (glassAlpha <= 0) {
                pill.setColor(ColorUtils.setAlphaComponent(activeTint, 34));
                pill.setStroke(Math.max(1, Math.round(1f * density)), ColorUtils.setAlphaComponent(activeTint, 160));
            } else if (glassAlpha < 98) {
                final int basePill = dark ? 0xFF2C2C32 : 0xFFD6DAE2;
                final int scaledAlpha = Math.max(40, Math.min(255, Math.round(220f * glassAlpha / 100f)));
                pill.setColor(ColorUtils.setAlphaComponent(basePill, scaledAlpha));
            } else {
                pill.setColor(dark ? 0xFF2C2C32 : 0xFFD6DAE2);
            }
            tabView.setBackground(pill);
        } else {
            tabView.setBackgroundColor(Color.TRANSPARENT);
        }

        tabView.animate().cancel();
        tabView.setRotation(0f);
        if (selected && animate && KeyboardMotionUtil.INSTANCE.areAnimationsEnabled(ctx)) {
            tabView.setScaleX(0.90f);
            tabView.setScaleY(0.90f);
            tabView.setAlpha(0.72f);
            tabView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(KeyboardMotionUtil.DURATION_ICON_MORPH_MS)
                    .setInterpolator(KeyboardMotionUtil.INSTANCE.getENTER_INTERPOLATOR())
                    .start();
        } else {
            tabView.setScaleX(1f);
            tabView.setScaleY(1f);
            tabView.setAlpha(1f);
        }
    }

    private void updateBottomRailCategoryHighlights(@Nullable EmojiCategory.Category activeCategory, boolean animate) {
        if (mCategoryBar == null) return;
        for (int i = 0; i < mCategoryBar.getChildCount(); i++) {
            final View child = mCategoryBar.getChildAt(i);
            if (child instanceof ImageView && child.getTag() instanceof EmojiCategory.Category cat) {
                final boolean selected = (activeCategory != null && activeCategory == cat);
                applyCategoryTabStyle((ImageView) child, selected, selected && animate);
            }
        }
    }

    private void populateBottomCategoryRail() {
        if (mCategoryBar == null) return;
        final Context ctx = getContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final boolean compact = isCompactWidthMode();
        final Colors colors = getActiveColors();

        if (mEmojiDeleteBtn == null) {
            mEmojiDeleteBtn = findViewById(R.id.kb_emoji_delete_btn);
        }

        final ViewGroup.LayoutParams barLp = mCategoryBar.getLayoutParams();
        if (barLp != null) {
            final int targetBarH = Math.round((compact ? 36f : 40f) * density);
            if (barLp.height != targetBarH) {
                barLp.height = targetBarH;
                mCategoryBar.setLayoutParams(barLp);
            }
        }

        mCategoryBar.removeAllViews();
        mCategoryBar.setBackgroundColor(resolveShadedSurfaceColor(colors));
        if (mBottomRailDivider != null) {
            mBottomRailDivider.setBackgroundColor(resolveHairlineDividerColor(colors));
        }

        // 1. Left: `abc` button -> KeyCode.ALPHA
        final TextView abcBtn = new TextView(ctx);
        abcBtn.setId(R.id.kb_emoji_abc_btn);
        final int abcWidth = Math.round((compact ? 36f : 42f) * density);
        abcBtn.setLayoutParams(new LinearLayout.LayoutParams(abcWidth, ViewGroup.LayoutParams.MATCH_PARENT));
        abcBtn.setGravity(Gravity.CENTER);
        abcBtn.setSingleLine(true);
        abcBtn.setIncludeFontPadding(false);
        abcBtn.setText(R.string.kb_emoji_abc_label);
        abcBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 12.5f : 13.5f);
        abcBtn.setTypeface(Typeface.DEFAULT_BOLD);
        abcBtn.setContentDescription(ctx.getString(R.string.kb_emoji_back_to_keyboard_desc));
        abcBtn.setClickable(true);
        abcBtn.setFocusable(true);
        abcBtn.setBackgroundColor(Color.TRANSPARENT);
        abcBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.ALPHA, v, HapticEvent.KEY_PRESS);
            mKeyboardActionListener.onCodeInput(KeyCode.ALPHA, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
        });
        mEmojiAbcBtn = abcBtn;
        mCategoryBar.addView(abcBtn);
        styleAbcButton();

        // 2. Middle: 8 category tabs (weight = 1f each)
        for (EmojiCategory.CategoryProperties properties : mEmojiCategory.getShownCategories()) {
            addCategoryTab(mCategoryBar, properties.getCategory());
        }

        // 3. Right: Backspace ImageButton (preserving R.id.kb_emoji_delete_btn inside bottom rail)
        if (mEmojiDeleteBtn == null) {
            mEmojiDeleteBtn = new ImageButton(ctx, null, 0);
            mEmojiDeleteBtn.setId(R.id.kb_emoji_delete_btn);
            mEmojiDeleteBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            mEmojiDeleteBtn.setImageResource(R.drawable.kb_ic_delete_outline);
            mEmojiDeleteBtn.setContentDescription(ctx.getString(R.string.kb_emoji_delete_desc));
        } else if (mEmojiDeleteBtn.getParent() instanceof ViewGroup parent) {
            parent.removeView(mEmojiDeleteBtn);
        }
        final int delWidth = Math.round((compact ? 38f : 44f) * density);
        mEmojiDeleteBtn.setLayoutParams(new LinearLayout.LayoutParams(delWidth, ViewGroup.LayoutParams.MATCH_PARENT));
        mCategoryBar.addView(mEmojiDeleteBtn);
        setupDeleteButton();
    }

    private void styleAbcButton() {
        if (mEmojiAbcBtn == null) return;
        final Colors colors = getActiveColors();
        final float density = getResources().getDisplayMetrics().density;
        final int tint = colors.get(ColorType.TOOL_BAR_KEY);
        mEmojiAbcBtn.setTextColor(tint);
        if (colors.needsAdaptiveContrastShadow()) {
            final boolean isLight = ColorUtils.calculateLuminance(ColorUtils.setAlphaComponent(tint, 0xFF)) >= 0.45;
            mEmojiAbcBtn.setShadowLayer(2f * density, 0f, 0.6f * density, isLight ? 0xCC000000 : 0xCCFFFFFF);
        } else {
            mEmojiAbcBtn.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupDeleteButton() {
        if (mEmojiDeleteBtn == null) {
            mEmojiDeleteBtn = findViewById(R.id.kb_emoji_delete_btn);
        }
        if (mEmojiDeleteBtn == null) return;
        styleDeleteButton();
        mEmojiDeleteBtn.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    v.setPressed(true);
                    mDeleteRepeating = true;
                    AudioAndHapticFeedbackManager.getInstance()
                            .performHapticAndAudioFeedback(KeyCode.DELETE, v, HapticEvent.KEY_PRESS);
                    mKeyboardActionListener.onCodeInput(KeyCode.DELETE, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
                    mDeleteRepeatHandler.removeCallbacks(mDeleteRepeatRunnable);
                    mDeleteRepeatHandler.postDelayed(mDeleteRepeatRunnable, ViewConfiguration.getLongPressTimeout());
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    cancelDeleteRepeat();
                    v.setPressed(false);
                    return true;
                }
                default -> {
                    return false;
                }
            }
        });
    }

    private void styleDeleteButton() {
        if (mEmojiDeleteBtn == null) return;
        final Context ctx = getContext();
        final Colors colors = getActiveColors();
        final float density = getResources().getDisplayMetrics().density;
        final boolean compact = isCompactWidthMode();
        final int delPad = Math.round((compact ? 7f : 8f) * density);
        mEmojiDeleteBtn.setPadding(delPad, delPad, delPad, delPad);

        final int iconTint = colors.get(ColorType.TOOL_BAR_KEY);
        final int accent = colors.get(ColorType.EMOJI_CATEGORY_SELECTED);
        final boolean dark = isDarkSurface(colors);
        final float radiusPx = 10f * density;

        final GradientDrawable normalBg = new GradientDrawable();
        normalBg.setShape(GradientDrawable.RECTANGLE);
        normalBg.setCornerRadius(radiusPx);
        normalBg.setColor(Color.TRANSPARENT);

        final GradientDrawable pressedBg = new GradientDrawable();
        pressedBg.setShape(GradientDrawable.RECTANGLE);
        pressedBg.setCornerRadius(radiusPx);
        if (colors.getTransparencyStyle() != KeyboardTransparencyStyle.FROSTED || isHighContrast(colors)) {
            pressedBg.setColor(ColorUtils.setAlphaComponent(accent, 52));
            pressedBg.setStroke(Math.max(1, Math.round(1.25f * density)), accent);
        } else {
            pressedBg.setColor(dark ? ColorUtils.setAlphaComponent(Color.WHITE, 34) : ColorUtils.setAlphaComponent(Color.BLACK, 24));
        }

        final StateListDrawable stateBg = new StateListDrawable();
        stateBg.addState(new int[]{android.R.attr.state_pressed}, pressedBg);
        stateBg.addState(new int[]{}, normalBg);
        mEmojiDeleteBtn.setBackground(stateBg);

        mEmojiDeleteBtn.clearColorFilter();
        mEmojiDeleteBtn.setImageDrawable(wrapAdaptiveIconDrawable(
                ctx, R.drawable.kb_ic_delete_outline, iconTint, colors.needsAdaptiveContrastShadow()));
    }

    public void refreshThemeColors() {
        if (!initialized) return;
        final SettingsValues sv = Settings.getValues();
        if (sv == null || sv.mColors == null) return;
        mColors = sv.mColors;
        populateTopHeaderBar();
        if (mBottomRailDivider != null) {
            mBottomRailDivider.setBackgroundColor(resolveHairlineDividerColor(mColors));
        }
        if (mCategoryBar != null) {
            mCategoryBar.setBackgroundColor(resolveShadedSurfaceColor(mColors));
            styleAbcButton();
            styleDeleteButton();
            updateBottomRailCategoryHighlights(
                    mDrawerMode == DrawerMode.EMOJI ? mEmojiCategory.getCurrentCategory() : null,
                    false);
        }
        if (mKaomojiAdapter != null) {
            mKaomojiAdapter.refreshThemeColors(mColors);
        }
        if (mPagerAdapter != null) {
            mPagerAdapter.refreshPageViewColors(mColors);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    public void initialize() {
        if (initialized) return;
        mColors = getActiveColors();
        mEmojiCategory.initialize();
        mHeaderDivider = findViewById(R.id.kb_emoji_header_divider);
        mInlineHeaderBar = findViewById(R.id.kb_emoji_inline_header_bar);
        mContentContainer = findViewById(R.id.kb_emoji_content_container);
        mKaomojiGrid = findViewById(R.id.kb_kaomoji_grid);
        mBottomRailDivider = findViewById(R.id.kb_emoji_bottom_rail_divider);
        mCategoryBar = findViewById(R.id.kb_emoji_category_bar);

        populateTopHeaderBar();
        populateBottomCategoryRail();

        mPager = findViewById(R.id.emoji_pager);
        mPagerAdapter = new PagerAdapter(mPager);
        mPager.setAdapter(mPagerAdapter);
        mEmojiLayoutParams.setEmojiListProperties(mPager);
        mEmojiCategoryPageIndicatorView = findViewById(R.id.emoji_category_page_id_view);
        if (mEmojiCategoryPageIndicatorView != null) {
            mEmojiLayoutParams.setCategoryPageIdViewProperties(mEmojiCategoryPageIndicatorView);
            mEmojiCategoryPageIndicatorView.setVisibility(View.GONE);
            mEmojiCategoryPageIndicatorView.setColors(
                    mColors.get(ColorType.EMOJI_CATEGORY_SELECTED),
                    mColors.get(ColorType.STRIP_BACKGROUND));
        }
        initialized = true;
        setCurrentCategory(mEmojiCategory.getCurrentCategory(), true, false);
        setDrawerMode(mDrawerMode, false);
    }

    @Override
    public void onClick(View v) {
        final Object tag = v.getTag();
        if (tag instanceof EmojiCategory.Category category) {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS);
            if (mDrawerMode == DrawerMode.KAOMOJI) {
                setDrawerMode(DrawerMode.EMOJI, true);
                setCurrentCategory(category, false, false);
                updateEmojiCategoryPageIdView();
            } else if (category != mEmojiCategory.getCurrentCategory()) {
                setCurrentCategory(category, false, false);
                updateEmojiCategoryPageIdView();
            }
        }
    }

    @Override
    public void onPressKey(final Key key) {
        final int code = key.getCode();
        mKeyboardActionListener.onPressKey(code, 0, 1, HapticEvent.KEY_PRESS);
    }

    @Override
    public void onReleaseKey(final Key key) {
        addRecentKey(key);
        final int code = key.getCode();
        if (code == KeyCode.MULTIPLE_CODE_POINTS) {
            mKeyboardActionListener.onTextInput(key.getOutputText());
        } else if (code != KeyCode.UNSPECIFIED) {
            mKeyboardActionListener.onCodeInput(code, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
        }
        mKeyboardActionListener.onReleaseKey(code, false);
        if (Settings.getValues().mAlphaAfterEmojiInEmojiView) {
            mKeyboardActionListener.onCodeInput(KeyCode.ALPHA, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
        }
    }

    @Override
    public void onSelectEmojiVariant(final Key baseKey, final Key selectedVariantKey) {
        if (baseKey != null && selectedVariantKey != null) {
            final SettingsValues sv = Settings.getValues();
            final boolean isIncognito = sv != null && sv.mIncognitoModeEnabled;
            final String baseRaw = baseKey.getOutputText() != null ? baseKey.getOutputText() : baseKey.getLabel();
            final String chosen = selectedVariantKey.getOutputText() != null
                    ? selectedVariantKey.getOutputText()
                    : selectedVariantKey.getLabel();
            if (!isIncognito && baseRaw != null && !baseRaw.isEmpty() && chosen != null && !chosen.isEmpty()) {
                final String baseEmoji = EmojiParserKt.getEmojiNeutralVersion(baseRaw);
                EmojiVariantPreferences.setPreferredVariant(getContext(), baseEmoji, chosen, false);
                if (mEmojiCategory.updatePreferredVariantInCache(baseKey, selectedVariantKey)
                        && mPagerAdapter != null) {
                    mPagerAdapter.invalidateAllPageViews();
                }
            }
        }
        if (selectedVariantKey != null) {
            onReleaseKey(selectedVariantKey);
        }
    }

    @Override
    public void onRemoveRecentsKey(Key key) {
        getRecentsKeyboard().removeRecentsKey(key);
    }

    private void clearRecentKeys() {
        if (RecentEmojis.get().isEmpty()) return;
        RecentEmojis.clear();
        getRecentsKeyboard().removeAllKeys();
        if (mPager != null && mPager.getAdapter() != null) {
            mPager.getAdapter().notifyItemChanged(mEmojiCategory.getRecentTabId());
        }
        KeyboardSwitcher.getInstance().showToast(getResources().getString(R.string.recent_emojis_cleared), true);
    }

    @Override
    public String getDescription(String emoji) {
        if (sDictionaryFacilitator == null) {
            return null;
        }
        var wordProperty = sDictionaryFacilitator.getWordProperty(EmojiParserKt.getEmojiNeutralVersion(emoji));
        if (wordProperty == null || !wordProperty.mHasShortcuts) {
            return null;
        }
        return wordProperty.mShortcutTargets.get(0).mWord;
    }

    public void setHardwareAcceleratedDrawingEnabled(final boolean enabled) {
        if (!enabled) return;
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    public void startEmojiPalettes(final KeyVisualAttributes keyVisualAttr,
               final EditorInfo editorInfo, final KeyboardActionListener keyboardActionListener) {
        mKeyboardActionListener = keyboardActionListener;
        initialize();
        final SettingsValues sv = Settings.getValues();
        mColors = sv.mColors;
        final int activeWidth = ResourceUtils.getKeyboardWidth(getContext(), sv);
        final int activeHeight = ResourceUtils.getSecondaryKeyboardHeight(getResources(), sv);
        final boolean compact = sv.isCompactWidthMode();
        final float activeEmojiScale = sv.mFontSizeMultiplierEmoji;
        final EmojiLayoutParams layoutParams = new EmojiLayoutParams(getResources());

        if (activeWidth != mLastBuiltWidth
                || activeHeight != mLastBuiltHeight
                || compact != mLastBuiltCompact
                || Math.abs(activeEmojiScale - mLastBuiltEmojiScale) > 0.001f) {
            mLastBuiltWidth = activeWidth;
            mLastBuiltHeight = activeHeight;
            mLastBuiltCompact = compact;
            mLastBuiltEmojiScale = activeEmojiScale;
            final KeyboardLayoutSet.Builder builder = new KeyboardLayoutSet.Builder(getContext(), editorInfo, sv);
            builder.setSubtype(RichInputMethodSubtype.Companion.getEmojiSubtype());
            builder.setKeyboardGeometry(activeWidth, layoutParams.getEmojiKeyboardHeight());
            mEmojiCategory.updateLayoutSet(builder.build());
            populateBottomCategoryRail();
            if (mKaomojiBound && mKaomojiGrid != null && mKaomojiAdapter != null) {
                mKaomojiGrid.setLayoutManager(mKaomojiAdapter.createLayoutManager(getContext(), compact));
            }
            if (mPager != null && mPager.getAdapter() != null) {
                mPager.getAdapter().notifyDataSetChanged();
            }
        }

        populateTopHeaderBar();
        if (mBottomRailDivider != null) {
            mBottomRailDivider.setBackgroundColor(resolveHairlineDividerColor(mColors));
        }
        if (mCategoryBar != null) {
            mCategoryBar.setBackgroundColor(resolveShadedSurfaceColor(mColors));
            styleAbcButton();
            styleDeleteButton();
            updateBottomRailCategoryHighlights(
                    mDrawerMode == DrawerMode.EMOJI ? mEmojiCategory.getCurrentCategory() : null,
                    false);
        }
        if (mKaomojiAdapter != null) {
            mKaomojiAdapter.refreshThemeColors(mColors);
        }
        if (mEmojiCategoryPageIndicatorView != null) {
            mEmojiCategoryPageIndicatorView.setVisibility(View.GONE);
            mEmojiCategoryPageIndicatorView.setColors(
                    mColors.get(ColorType.EMOJI_CATEGORY_SELECTED),
                    mColors.get(ColorType.STRIP_BACKGROUND));
        }

        layoutParams.setEmojiListProperties(mPager);
        mEmojiCategory.reloadRecents();
        setupSidePadding();
        initDictionaryFacilitator();
        setDrawerMode(mDrawerMode, false);
    }

    public void recordRecentEmojiText(@NonNull final String emoji) {
        if (Settings.getValues().mIncognitoModeEnabled || emoji.isEmpty()) {
            return;
        }
        RecentEmojis.add(emoji);
        mEmojiCategory.reloadRecents();
        if (mPager != null && mPager.getAdapter() != null) {
            mPager.getAdapter().notifyItemChanged(mEmojiCategory.getRecentTabId());
        }
    }

    private void addRecentKey(Key key) {
        if (Settings.getValues().mIncognitoModeEnabled) {
            return;
        }
        if (mEmojiCategory.isInRecentTab()) {
            getRecentsKeyboard().addPendingKey(key);
            return;
        }
        getRecentsKeyboard().addKeyFirst(key);
        if (mPager != null && mPager.getAdapter() != null) {
            mPager.getAdapter().notifyItemChanged(mEmojiCategory.getRecentTabId());
        }
    }

    private void setupSidePadding() {
        final SettingsValues sv = Settings.getValues();
        final int keyboardWidth = ResourceUtils.getKeyboardWidth(getContext(), sv);
        final TypedArray keyboardAttr = getContext().obtainStyledAttributes(
                null, R.styleable.Keyboard, R.attr.keyboardStyle, R.style.Keyboard);
        final float leftPadding = keyboardAttr.getFraction(R.styleable.Keyboard_keyboardLeftPadding,
                keyboardWidth, keyboardWidth, 0f) * sv.mSidePaddingScale;
        final float rightPadding = keyboardAttr.getFraction(R.styleable.Keyboard_keyboardRightPadding,
                keyboardWidth, keyboardWidth, 0f) * sv.mSidePaddingScale;
        keyboardAttr.recycle();
        mPager.setPadding(
                (int) leftPadding,
                mPager.getPaddingTop(),
                (int) rightPadding,
                mPager.getPaddingBottom()
        );
        if (mEmojiCategoryPageIndicatorView != null) {
            mEmojiCategoryPageIndicatorView.setPadding(
                    (int) leftPadding,
                    mEmojiCategoryPageIndicatorView.getPaddingTop(),
                    (int) rightPadding,
                    mEmojiCategoryPageIndicatorView.getPaddingBottom()
            );
        }
    }

    public void stopEmojiPalettes() {
        cancelDeleteRepeat();
        cancelAllAnimations();
        if (!initialized) return;
        getRecentsKeyboard().flushPendingRecentKeys();
    }

    private DynamicGridKeyboard getRecentsKeyboard() {
        return mEmojiCategory.getKeyboard(EmojiCategory.Category.RECENTS, 0);
    }

    public void setKeyboardActionListener(final KeyboardActionListener listener) {
        mKeyboardActionListener = listener;
    }

    private void updateEmojiCategoryPageIdView() {
        if (mEmojiCategoryPageIndicatorView == null) {
            return;
        }
        mEmojiCategoryPageIndicatorView.setCategoryPageId(
                mEmojiCategory.getCurrentCategoryPageCount(),
                mEmojiCategory.getCurrentCategoryPageId(), 0.0f);
    }

    private void setCurrentCategory(EmojiCategory.Category category, boolean initial) {
        setCurrentCategory(category, initial, false);
    }

    private void setCurrentCategory(EmojiCategory.Category category, boolean initial, boolean fromPager) {
        final EmojiCategory.Category oldCategory = mEmojiCategory.getCurrentCategory();
        if (initial || oldCategory != category) {
            mEmojiCategory.setCurrentCategory(category);
            final int targetTabId = mEmojiCategory.getTabIdFromCategoryId(category);
            if (!fromPager && mPager != null && mPager.getCurrentItem() != targetTabId) {
                mPager.setCurrentItem(targetTabId,
                        !initial && KeyboardMotionUtil.INSTANCE.areAnimationsEnabled(getContext()));
            }
            if (mDrawerMode == DrawerMode.EMOJI) {
                updateBottomRailCategoryHighlights(category, !initial);
            }
        }
    }

    public void clearKeyboardCache() {
        mLastBuiltEmojiScale = -1f;
        if (!initialized) {
            return;
        }
        mEmojiCategory.clearKeyboardCache();
        if (mPager != null && mPager.getAdapter() != null) {
            mPager.getAdapter().notifyDataSetChanged();
        }
        closeDictionaryFacilitator();
    }

    private void initDictionaryFacilitator() {
        if (Settings.getValues().mShowEmojiDescriptions) {
            var locale = RichInputMethodManager.getInstance().getCurrentSubtype().getLocale();
            if (sDictionaryFacilitator == null || !sDictionaryFacilitator.isForLocale(locale)) {
                closeDictionaryFacilitator();
                var dictFile = DictionaryInfoUtils.getCachedDictForLocaleAndType(locale, Dictionary.TYPE_EMOJI, getContext());
                var dictionary = dictFile != null ? DictionaryFactory.getDictionary(dictFile, locale) : null;
                sDictionaryFacilitator = dictionary != null ? new SingleDictionaryFacilitator(dictionary) : null;
            }
        } else {
            closeDictionaryFacilitator();
        }
    }

    public static void closeDictionaryFacilitator() {
        if (sDictionaryFacilitator != null) {
            sDictionaryFacilitator.closeDictionaries();
            sDictionaryFacilitator = null;
        }
    }
}
