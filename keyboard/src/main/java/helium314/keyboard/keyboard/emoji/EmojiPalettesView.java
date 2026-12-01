/*
 * Copyright (C) 2013 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.keyboard.emoji;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.BlendModeColorFilterCompat;
import androidx.core.graphics.BlendModeCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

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
 * View class to implement Emoji palettes.
 * The Emoji keyboard consists of group of views layout/emoji_palettes_view.
 * <ol>
 * <li> Emoji category tabs.
 * <li> Delete button.
 * <li> Emoji keyboard pages that can be scrolled by swiping horizontally or by selecting a tab.
 * <li> Back to main keyboard button and enter button.
 * </ol>
 * Because of the above reasons, this class doesn't extend {@link KeyboardView}.
 */
public final class EmojiPalettesView extends LinearLayout
        implements View.OnClickListener, EmojiViewCallback {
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
                    setCurrentCategory(EmojiCategory.Category.getEntries().get(categoryId), false);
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
                    // Ignore this message. Only want the actual page selected.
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

            if (! mInitialized) {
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
                // Needs to save pending updates for recent keys when we get out of the recents
                // category because we don't want to move the recent emojis around while the user
                // is in the recents category.
                getRecentsKeyboard().flushPendingRecentKeys();
                getRecyclerView(holder.itemView).getAdapter().notifyDataSetChanged();
            }
        }

        @Override
        public long getItemId(int position) {
            return mEmojiCategory.getShownCategories().get(position).getCategory().ordinal();
        }

        private static RecyclerView getRecyclerView(View view) {
            return view.findViewById(R.id.emoji_keyboard_list);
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
            final int firstCompleteVisibleBoard = layoutManager.findFirstCompletelyVisibleItemPosition();
            final int firstVisibleBoard = layoutManager.findFirstVisibleItemPosition();
            mEmojiCategory.setCurrentCategoryPageId(
                    firstCompleteVisibleBoard > 0 ? firstCompleteVisibleBoard : firstVisibleBoard);
        }
    }

    private static SingleDictionaryFacilitator sDictionaryFacilitator;

    private boolean initialized = false;
    private Colors mColors;
    private final EmojiLayoutParams mEmojiLayoutParams;
    private LinearLayout mTabStrip;
    private LinearLayout mCategoryBar;
    private ImageButton mEmojiSearchBtn;
    private ImageButton mEmojiDeleteBtn;
    private EmojiCategoryPageIndicatorView mEmojiCategoryPageIndicatorView;
    private KeyboardActionListener mKeyboardActionListener = KeyboardActionListener.EMPTY_LISTENER;
    private final EmojiCategory mEmojiCategory;
    private ViewPager2 mPager;
    private final WeakHashMap<View, AnimatorSet> mTabAnimators = new WeakHashMap<>();
    private int mLastBuiltWidth = -1;
    private int mLastBuiltHeight = -1;
    private boolean mLastBuiltCompact = false;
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
        }
        emojiPalettesViewAttr.recycle();
        setFitsSystemWindows(true);
    }

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        final Resources res = getContext().getResources();
        // The main keyboard expands to the entire this {@link KeyboardView}.
        final int width = ResourceUtils.getKeyboardWidth(getContext(), Settings.getValues())
                + getPaddingLeft() + getPaddingRight();
        final int height = ResourceUtils.getSecondaryKeyboardHeight(res, Settings.getValues())
                + getPaddingTop() + getPaddingBottom();
        if (mEmojiCategoryPageIndicatorView != null) {
            mEmojiCategoryPageIndicatorView.mWidth = width;
        }
        setMeasuredDimension(width, height);
    }

    private void addTab(LinearLayout host, EmojiCategory.Category category) {
        if (host == null) return;
        final boolean compact = isCompactWidthMode();
        final ImageView iconView = new ImageView(getContext());
        final int pad = (int) ((compact ? 5f : 7f) * getResources().getDisplayMetrics().density + 0.5f);
        iconView.setPadding(pad, pad, pad, pad);
        iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iconView.setImageResource(mEmojiCategory.getCategoryTabIcon(category));
        iconView.setContentDescription(mEmojiCategory.getAccessibilityDescription(category));
        iconView.setTag(category);
        applyCategoryTabStyle(iconView, false, false);
        host.addView(iconView);
        iconView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        iconView.setOnClickListener(this);
        if (category == EmojiCategory.Category.RECENTS) {
            iconView.setOnLongClickListener(v -> {
                AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_LONG_PRESS);
                clearRecentKeys();

                return true;
            });
        }
    }

    private boolean isCompactWidthMode() {
        final SettingsValues sv = Settings.getValues();
        return sv != null && sv.isCompactWidthMode();
    }

    private void cancelTabWiggle(@NonNull View tabView) {
        final AnimatorSet existing = mTabAnimators.remove(tabView);
        if (existing != null) {
            existing.cancel();
        }
        tabView.animate().cancel();
    }

    private void applyCategoryTabStyle(@NonNull ImageView tabView, boolean selected, boolean animateBounce) {
        final Colors colors = Settings.getValues() != null ? Settings.getValues().mColors : mColors;
        final boolean isHighContrast = (colors instanceof OneUiKeyboardColors)
                && ((OneUiKeyboardColors) colors).getSpec().isHighContrast();
        final int accentColor = colors.get(ColorType.EMOJI_CATEGORY_SELECTED);
        final int inactiveBase = colors.get(ColorType.EMOJI_CATEGORY);
        final int inactiveColor = isHighContrast
                ? inactiveBase
                : ColorUtils.setAlphaComponent(inactiveBase, 0xA8);
        final int tint = selected ? accentColor : inactiveColor;
        tabView.setImageTintList(null);
        tabView.setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(tint, BlendModeCompat.SRC_IN));
        tabView.setBackgroundColor(Color.TRANSPARENT);
        cancelTabWiggle(tabView);
        if (selected && animateBounce && !isAnimationsDisabled()) {
            tabView.setRotation(0f);
            tabView.setScaleX(1.0f);
            tabView.setScaleY(1.0f);
            final ObjectAnimator wiggle = ObjectAnimator.ofFloat(
                    tabView, View.ROTATION, 0f, -16f, 14f, -8f, 4f, 0f);
            final ObjectAnimator scaleX = ObjectAnimator.ofFloat(
                    tabView, View.SCALE_X, 1.0f, 1.18f, 0.96f, 1.0f);
            final ObjectAnimator scaleY = ObjectAnimator.ofFloat(
                    tabView, View.SCALE_Y, 1.0f, 1.18f, 0.96f, 1.0f);
            final AnimatorSet set = new AnimatorSet();
            set.playTogether(wiggle, scaleX, scaleY);
            set.setDuration(300L);
            mTabAnimators.put(tabView, set);
            set.start();
        } else {
            tabView.setRotation(0f);
            tabView.setScaleX(1.0f);
            tabView.setScaleY(1.0f);
        }
    }

    private void populatePinnedUpperToolbar() {
        if (mTabStrip == null) return;
        final Context ctx = getContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final boolean compact = isCompactWidthMode();
        final Colors colors = Settings.getValues() != null ? Settings.getValues().mColors : mColors;
        final boolean isHighContrast = (colors instanceof OneUiKeyboardColors)
                && ((OneUiKeyboardColors) colors).getSpec().isHighContrast();
        final int iconColor = colors.get(ColorType.TOOL_BAR_KEY);
        final int accentColor = colors.get(ColorType.EMOJI_CATEGORY_SELECTED);
        final int btnSize = Math.round((compact ? 32f : 36f) * density);
        final int btnPad = Math.round((compact ? 6f : 7f) * density);
        final int gap = Math.round((compact ? 1f : 2f) * density);

        mTabStrip.removeAllViews();
        mColors.setBackground(mTabStrip, ColorType.STRIP_BACKGROUND);
        mTabStrip.setGravity(android.view.Gravity.CENTER_VERTICAL);
        mTabStrip.setPadding(Math.round(6f * density), 0, Math.round(6f * density), 0);

        final ImageButton backBtn = createUpperStripButton(
                ctx, R.drawable.kb_ic_keyboard_return, iconColor,
                ctx.getString(R.string.kb_emoji_back_to_keyboard_desc), btnSize, btnPad);
        backBtn.setId(R.id.kb_emoji_back_to_alpha_btn);
        backBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.ALPHA, v, HapticEvent.KEY_PRESS);
            mKeyboardActionListener.onCodeInput(KeyCode.ALPHA, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
        });
        mTabStrip.addView(backBtn);

        final View spacer = new View(ctx);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 0, 1f));
        mTabStrip.addView(spacer);

        final ImageButton activeEmojiBtn = createUpperStripButton(
                ctx, R.drawable.kb_ic_emoji, accentColor,
                ctx.getString(R.string.spoken_description_emoji), btnSize, btnPad);
        final GradientDrawable activeBg = new GradientDrawable();
        activeBg.setShape(GradientDrawable.RECTANGLE);
        activeBg.setCornerRadius(10f * density);
        if (isHighContrast) {
            activeBg.setColor(Color.TRANSPARENT);
            activeBg.setStroke(Math.max(1, Math.round(1.5f * density)), accentColor);
        } else {
            activeBg.setColor(ColorUtils.setAlphaComponent(accentColor, 36));
        }
        activeEmojiBtn.setBackground(activeBg);
        activeEmojiBtn.setOnClickListener(v ->
                AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.EMOJI, v, HapticEvent.KEY_PRESS));
        mTabStrip.addView(activeEmojiBtn);

        final ImageButton clipboardBtn = createUpperStripButton(
                ctx, R.drawable.kb_ic_clipboard, iconColor,
                ctx.getString(R.string.kb_clipboard_title), btnSize, btnPad);
        ((LinearLayout.LayoutParams) clipboardBtn.getLayoutParams()).setMarginStart(gap);
        clipboardBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.CLIPBOARD, v, HapticEvent.KEY_PRESS);
            mKeyboardActionListener.onCodeInput(KeyCode.CLIPBOARD, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
        });
        mTabStrip.addView(clipboardBtn);

        final SettingsValues sv = Settings.getValues();
        if (sv != null && sv.mShowsVoiceInputKey) {
            final ImageButton micBtn = createUpperStripButton(
                    ctx, R.drawable.kb_ic_mic, iconColor,
                    ctx.getString(R.string.spoken_description_mic), btnSize, btnPad);
            ((LinearLayout.LayoutParams) micBtn.getLayoutParams()).setMarginStart(gap);
            micBtn.setOnClickListener(v -> {
                AudioAndHapticFeedbackManager.getInstance()
                        .performHapticAndAudioFeedback(KeyCode.VOICE_INPUT, v, HapticEvent.KEY_PRESS);
                mKeyboardActionListener.onCodeInput(KeyCode.VOICE_INPUT, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
            });
            mTabStrip.addView(micBtn);
        }
    }

    private static ImageButton createUpperStripButton(
            @NonNull Context ctx, int drawableRes, int tint, String contentDesc, int sizePx, int padPx) {
        final ImageButton btn = new ImageButton(ctx, null, 0);
        btn.setLayoutParams(new LinearLayout.LayoutParams(sizePx, sizePx));
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setPadding(padPx, padPx, padPx, padPx);
        btn.setBackgroundColor(Color.TRANSPARENT);
        btn.setContentDescription(contentDesc);
        final Drawable d = ContextCompat.getDrawable(ctx, drawableRes);
        if (d != null) {
            final Drawable mutated = d.mutate();
            mutated.setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(tint, BlendModeCompat.SRC_IN));
            btn.setImageDrawable(mutated);
        }
        return btn;
    }

    private void populateCategoryBar() {
        if (mCategoryBar == null) return;
        final Context ctx = getContext();
        final float density = ctx.getResources().getDisplayMetrics().density;
        final boolean compact = isCompactWidthMode();
        final ViewGroup.LayoutParams barLp = mCategoryBar.getLayoutParams();
        if (barLp != null) {
            final int targetBarH = Math.round((compact ? 34f : 38f) * density);
            if (barLp.height != targetBarH) {
                barLp.height = targetBarH;
                mCategoryBar.setLayoutParams(barLp);
            }
        }
        mCategoryBar.removeAllViews();
        mColors.setBackground(mCategoryBar, ColorType.STRIP_BACKGROUND);

        final ImageButton searchBtn = new ImageButton(ctx, null, 0);
        searchBtn.setId(R.id.kb_emoji_search_btn);
        searchBtn.setLayoutParams(new LinearLayout.LayoutParams(
                Math.round((compact ? 30f : 38f) * density),
                ViewGroup.LayoutParams.MATCH_PARENT));
        searchBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        final int pad = Math.round((compact ? 5f : 7f) * density);
        searchBtn.setPadding(pad, pad, pad, pad);
        searchBtn.setBackgroundColor(Color.TRANSPARENT);
        searchBtn.setContentDescription(ctx.getString(R.string.kb_emoji_search_desc));
        final Drawable searchDrawable = ContextCompat.getDrawable(ctx, R.drawable.kb_ic_search);
        if (searchDrawable != null) {
            searchBtn.setImageDrawable(searchDrawable.mutate());
        }
        searchBtn.setOnClickListener(v -> {
            AudioAndHapticFeedbackManager.getInstance()
                    .performHapticAndAudioFeedback(KeyCode.EMOJI_SEARCH, v, HapticEvent.KEY_PRESS);
            KeyboardSwitcher.getInstance().enterEmojiSearchMode();
        });
        mEmojiSearchBtn = searchBtn;
        mCategoryBar.addView(searchBtn);
        styleSearchButton();

        for (EmojiCategory.CategoryProperties properties : mEmojiCategory.getShownCategories()) {
            addTab(mCategoryBar, properties.getCategory());
        }
    }

    private void styleSearchButton() {
        if (mEmojiSearchBtn == null) return;
        final Colors colors = Settings.getValues() != null ? Settings.getValues().mColors : mColors;
        final boolean isHighContrast = (colors instanceof OneUiKeyboardColors)
                && ((OneUiKeyboardColors) colors).getSpec().isHighContrast();
        final int base = colors.get(ColorType.EMOJI_CATEGORY);
        final int tint = isHighContrast ? base : ColorUtils.setAlphaComponent(base, 0xCC);
        final Drawable d = mEmojiSearchBtn.getDrawable();
        if (d != null) {
            d.mutate().setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(tint, BlendModeCompat.SRC_IN));
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupDeleteButton() {
        mEmojiDeleteBtn = findViewById(R.id.kb_emoji_delete_btn);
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
                    mDeleteRepeating = false;
                    mDeleteRepeatHandler.removeCallbacks(mDeleteRepeatRunnable);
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
        final Colors colors = Settings.getValues() != null ? Settings.getValues().mColors : mColors;
        final float density = getResources().getDisplayMetrics().density;
        final boolean compact = isCompactWidthMode();
        final ViewGroup.LayoutParams delLp = mEmojiDeleteBtn.getLayoutParams();
        if (delLp != null) {
            final int targetW = Math.round((compact ? 38f : 44f) * density);
            final int targetH = Math.round((compact ? 34f : 38f) * density);
            if (delLp.width != targetW || delLp.height != targetH) {
                delLp.width = targetW;
                delLp.height = targetH;
                mEmojiDeleteBtn.setLayoutParams(delLp);
            }
        }
        final int delPad = Math.round((compact ? 7f : 9f) * density);
        mEmojiDeleteBtn.setPadding(delPad, delPad, delPad, delPad);
        final GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(10f * density);
        pillBg.setColor(colors.get(ColorType.FUNCTIONAL_KEY_BACKGROUND));
        final boolean isHighContrast = (colors instanceof OneUiKeyboardColors)
                && ((OneUiKeyboardColors) colors).getSpec().isHighContrast();
        if (isHighContrast && colors instanceof OneUiKeyboardColors oneUi) {
            final Integer border = oneUi.getSpec().getKeyBorder();
            if (border != null) {
                pillBg.setStroke(Math.max(1, Math.round(1.25f * density)), border);
            }
        }
        mEmojiDeleteBtn.setBackground(pillBg);
        final Drawable d = mEmojiDeleteBtn.getDrawable();
        if (d != null) {
            d.mutate().setColorFilter(BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                    colors.get(ColorType.KEY_ICON), BlendModeCompat.SRC_IN));
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    public void initialize() { // needs to be delayed for access to EmojiTabStrip, which is not a child of this view
        if (initialized) return;
        mColors = Settings.getValues().mColors;
        mEmojiCategory.initialize();
        mTabStrip = (LinearLayout) KeyboardSwitcher.getInstance().getEmojiTabStrip();
        mCategoryBar = findViewById(R.id.kb_emoji_category_bar);
        populatePinnedUpperToolbar();
        populateCategoryBar();
        setupDeleteButton();

        mPager = findViewById(R.id.emoji_pager);
        mPager.setAdapter(new PagerAdapter(mPager));
        mEmojiLayoutParams.setEmojiListProperties(mPager);
        mEmojiCategoryPageIndicatorView = findViewById(R.id.emoji_category_page_id_view);
        if (mEmojiCategoryPageIndicatorView != null) {
            mEmojiLayoutParams.setCategoryPageIdViewProperties(mEmojiCategoryPageIndicatorView);
            mEmojiCategoryPageIndicatorView.setVisibility(View.GONE);
            mEmojiCategoryPageIndicatorView.setColors(mColors.get(ColorType.EMOJI_CATEGORY_SELECTED), mColors.get(ColorType.STRIP_BACKGROUND));
        }
        setCurrentCategory(mEmojiCategory.getCurrentCategory(), true);
        initialized = true;
    }

    /**
     * Called from {@link EmojiPageKeyboardView} through {@link android.view.View.OnClickListener}
     * interface to handle non-canceled touch-up events from View-based elements such as the space
     * bar.
     */
    @Override
    public void onClick(View v) {
        final Object tag = v.getTag();
        if (tag instanceof EmojiCategory.Category category) {
            AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS);
            if (category != mEmojiCategory.getCurrentCategory()) {
                setCurrentCategory(category, false);
                updateEmojiCategoryPageIdView();
            }
        }
    }

    /**
     * Called from {@link EmojiPageKeyboardView} through {@link EmojiViewCallback}
     * interface to handle touch events from non-View-based elements such as Emoji buttons.
     */
    @Override
    public void onPressKey(final Key key) {
        final int code = key.getCode();
        mKeyboardActionListener.onPressKey(code, 0, 1, HapticEvent.KEY_PRESS);
    }

    /**
     * Called from {@link EmojiPageKeyboardView} through {@link EmojiViewCallback}
     * interface to handle touch events from non-View-based elements such as Emoji buttons.
     * This may be called without any prior call to {@link EmojiViewCallback#onPressKey(Key)}.
     */
    @Override
    public void onReleaseKey(final Key key) {
        addRecentKey(key);
        final int code = key.getCode();
        if (code == KeyCode.MULTIPLE_CODE_POINTS) {
            // todo: when we enter some emoticons, e.g. :-D, inline emoji search is triggered and emoji view is closed
            //  (one more instance of "emoji search should recognize emoticons", but in this case could be fixed in other ways)
            mKeyboardActionListener.onTextInput(key.getOutputText());
        } else if (code != KeyCode.UNSPECIFIED) {
            mKeyboardActionListener.onCodeInput(code, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
        }
        mKeyboardActionListener.onReleaseKey(code, false);
        if (Settings.getValues().mAlphaAfterEmojiInEmojiView)
            mKeyboardActionListener.onCodeInput(KeyCode.ALPHA, NOT_A_COORDINATE, NOT_A_COORDINATE, false);
    }

    @Override
    public void onRemoveRecentsKey(Key key)
    {
        getRecentsKeyboard().removeRecentsKey(key);
    }

    private void clearRecentKeys() {
        if (RecentEmojis.get().isEmpty()) return;
        RecentEmojis.clear();
        getRecentsKeyboard().removeAllKeys();
        mPager.getAdapter().notifyItemChanged(mEmojiCategory.getRecentTabId());
        KeyboardSwitcher.getInstance().showToast(getResources().getString(R.string.recent_emojis_cleared), true);
    }

    @Override
    public String getDescription(String emoji) {
        if (sDictionaryFacilitator == null) {
            return null;
        }

        var wordProperty = sDictionaryFacilitator.getWordProperty(EmojiParserKt.getEmojiNeutralVersion(emoji));
        if (wordProperty == null || ! wordProperty.mHasShortcuts) {
            return null;
        }

        return wordProperty.mShortcutTargets.get(0).mWord;
    }

    public void setHardwareAcceleratedDrawingEnabled(final boolean enabled) {
        if (!enabled) return;
        // TODO: Should use LAYER_TYPE_SOFTWARE when hardware acceleration is off?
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
        final EmojiLayoutParams layoutParams = new EmojiLayoutParams(getResources());

        if (activeWidth != mLastBuiltWidth || activeHeight != mLastBuiltHeight || compact != mLastBuiltCompact) {
            mLastBuiltWidth = activeWidth;
            mLastBuiltHeight = activeHeight;
            mLastBuiltCompact = compact;
            final KeyboardLayoutSet.Builder builder = new KeyboardLayoutSet.Builder(getContext(), editorInfo, sv);
            builder.setSubtype(RichInputMethodSubtype.Companion.getEmojiSubtype());
            builder.setKeyboardGeometry(activeWidth, layoutParams.getEmojiKeyboardHeight());
            mEmojiCategory.updateLayoutSet(builder.build());
            populateCategoryBar();
            if (mPager != null && mPager.getAdapter() != null) {
                mPager.getAdapter().notifyDataSetChanged();
            }
        }

        populatePinnedUpperToolbar();
        styleSearchButton();
        styleDeleteButton();
        if (mCategoryBar != null) {
            mColors.setBackground(mCategoryBar, ColorType.STRIP_BACKGROUND);
            final EmojiCategory.Category active = mEmojiCategory.getCurrentCategory();
            for (int i = 0; i < mCategoryBar.getChildCount(); i++) {
                final View child = mCategoryBar.getChildAt(i);
                if (child instanceof ImageView && child.getTag() instanceof EmojiCategory.Category) {
                    applyCategoryTabStyle((ImageView) child, active.equals(child.getTag()), false);
                }
            }
        }
        if (mEmojiCategoryPageIndicatorView != null) {
            mEmojiCategoryPageIndicatorView.setVisibility(View.GONE);
            mEmojiCategoryPageIndicatorView.setColors(
                    mColors.get(ColorType.EMOJI_CATEGORY_SELECTED),
                    mColors.get(ColorType.STRIP_BACKGROUND));
        }

        layoutParams.setEmojiListProperties(mPager);
        mEmojiCategory.reloadRecents(); // in case recents changed from outside emoji keyboards
        setupSidePadding();
        initDictionaryFacilitator();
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
            // We do not want to log recent keys while being in incognito
            return;
        }
        if (mEmojiCategory.isInRecentTab()) {
            getRecentsKeyboard().addPendingKey(key);
            return;
        }
        getRecentsKeyboard().addKeyFirst(key);
        mPager.getAdapter().notifyItemChanged(mEmojiCategory.getRecentTabId());
    }

    private void setupSidePadding() {
        final SettingsValues sv = Settings.getValues();
        final int keyboardWidth = ResourceUtils.getKeyboardWidth(getContext(), sv);
        final TypedArray keyboardAttr = getContext().obtainStyledAttributes(
                null, R.styleable.Keyboard, R.attr.keyboardStyle, R.style.Keyboard);
        final float leftPadding = keyboardAttr.getFraction(R.styleable.Keyboard_keyboardLeftPadding,
                keyboardWidth, keyboardWidth, 0f) * sv.mSidePaddingScale;
        final float rightPadding =  keyboardAttr.getFraction(R.styleable.Keyboard_keyboardRightPadding,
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
        // setting width does not do anything, so we have some workaround in EmojiCategoryPageIndicatorView
    }

    public void stopEmojiPalettes() {
        mDeleteRepeating = false;
        mDeleteRepeatHandler.removeCallbacks(mDeleteRepeatRunnable);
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
        EmojiCategory.Category oldCategory = mEmojiCategory.getCurrentCategory();
        if (initial || oldCategory != category) {
            mEmojiCategory.setCurrentCategory(category);

            if (mPager.getScrollState() != ViewPager2.SCROLL_STATE_DRAGGING) {
                // Not swiping
                mPager.setCurrentItem(mEmojiCategory.getTabIdFromCategoryId(
                                mEmojiCategory.getCurrentCategory()), ! initial && ! isAnimationsDisabled());
            }

            if (mCategoryBar != null) {
                View old = mCategoryBar.findViewWithTag(oldCategory);
                View current = mCategoryBar.findViewWithTag(category);

                if (old instanceof ImageView)
                    applyCategoryTabStyle((ImageView) old, false, false);
                if (current instanceof ImageView)
                    applyCategoryTabStyle((ImageView) current, true, !initial);
            }
        }
    }

    private boolean isAnimationsDisabled() {
        return android.provider.Settings.Global.getFloat(getContext().getContentResolver(),
                                                         android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f) == 0.0f;
    }

    public void clearKeyboardCache() {
        if (!initialized) {
            return;
        }

        mEmojiCategory.clearKeyboardCache();
        mPager.getAdapter().notifyDataSetChanged();
        closeDictionaryFacilitator();
    }

    private void initDictionaryFacilitator() {
        if (Settings.getValues().mShowEmojiDescriptions) {
            var locale = RichInputMethodManager.getInstance().getCurrentSubtype().getLocale();
            if (sDictionaryFacilitator == null || ! sDictionaryFacilitator.isForLocale(locale)) {
                closeDictionaryFacilitator();
                var dictFile = DictionaryInfoUtils.getCachedDictForLocaleAndType(locale, Dictionary.TYPE_EMOJI, getContext());
                var dictionary = dictFile != null? DictionaryFactory.getDictionary(dictFile, locale) : null;
                sDictionaryFacilitator = dictionary != null? new SingleDictionaryFacilitator(dictionary) : null;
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
