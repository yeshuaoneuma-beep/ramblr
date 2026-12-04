package com.trevornk.ramblr

import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Shared base for every per-category Settings screen (#93): holds the small UI-building helpers
 * every screen needs (settingsRow/sectionHeader/subsectionHeader/nestedGroup/vertical/dp/
 * attrColor) that used to live only on MainActivity back when Settings was one continuous
 * ScrollView. Extracted here instead of duplicated five times, per Trevor's restructure request.
 *
 * Also owns the #35 "floating overlay must not cover Settings" foreground flag for every
 * subclass, not just the launcher screen -- SetupActivity/TranscriptionActivity/etc. are just as
 * much "Settings is open" from the overlay's point of view as MainActivity was.
 */
abstract class BaseSettingsActivity : AppCompatActivity() {

    private var createdNightModeMask: Int = 0
    protected var activeOneUiScrollView: ScrollView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // targetSdk 36 lays every window out behind the system bars with no opt-out. Declaring it
        // explicitly means the behaviour is identical on API 30-34, so there is one layout to
        // reason about and to test on old devices, rather than a path that only appears on 35+.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        createdNightModeMask = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        super.onCreate(savedInstanceState)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val newMask = newConfig.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        if (newMask != createdNightModeMask) {
            createdNightModeMask = newMask
            recreate()
        }
    }

    /**
     * Applies edge-to-edge insets to whatever every subclass passes in, so none of the eleven
     * Settings screens has to remember to do it and a twelfth added later gets it for free. Every
     * one of them calls this with a root ScrollView.
     */
    override fun setContentView(view: View) {
        // Phase 3B.4: legacy screens (Home, Behavior, Data & logs, Invocation, Setup) pass a bare
        // ScrollView. Scrolled rows used to slide under the status-bar clock/icons, so the view is
        // wrapped under an opaque status-bar spacer while the bottom stays edge-to-edge.
        val spacer = View(this).apply {
            tag = STATUS_BAR_SPACER_TAG
            setBackgroundColor(ContextCompat.getColor(this@BaseSettingsActivity, R.color.oneui_canvas))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, 0)
        }
        view.layoutParams = LinearLayout.LayoutParams(LP_MATCH, 0, 1f)
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@BaseSettingsActivity, R.color.oneui_canvas))
            layoutParams = ViewGroup.LayoutParams(LP_MATCH, LP_MATCH)
            addView(spacer)
            addView(view)
        }
        super.setContentView(wrapper)
        applyContentInsets(wrapper, spacer, view)
        // Rows appear, disappear and move between sections at runtime (refresh() toggles
        // visibility), so "is this the last row of its list" is re-evaluated on every layout.
        view.viewTreeObserver.addOnGlobalLayoutListener { updateRowDividers(view) }
    }

    /** Mounts a root view directly without the legacy status-bar spacer wrapper. */
    protected fun setRawContentView(view: View) {
        super.setContentView(view)
    }

    /** Shows a row's divider only when the next visible sibling is another row: the last row of a
     *  list (followed by a section header, an explainer, or nothing) gets no trailing line. */
    private fun updateRowDividers(view: View) {
        if (view !is ViewGroup) return
        var nextIsRow = false
        for (i in view.childCount - 1 downTo 0) {
            val child = view.getChildAt(i)
            if (child.visibility == View.GONE) continue
            val divider = child.getTag(R.id.settings_row_divider) as? android.graphics.drawable.Drawable
            if (divider != null) {
                divider.alpha = if (nextIsRow) 255 else 0
                nextIsRow = true
            } else {
                updateRowDividers(child)
                nextIsRow = false
            }
        }
    }

    private fun applyContentInsets(wrapper: View, spacer: View, content: View) {
        // Padding, not margin: the navigation bar should show the scrolling content behind it
        // (edge-to-edge), while the content's own resting position stays clear of it.
        // clipToPadding=false keeps that true for a ScrollView, whose default would otherwise clip
        // the scrolled content at the padding box and undo the effect. The top inset is taken by
        // the opaque spacer instead, so scrolled content clips cleanly below the status bar.
        (content as? ViewGroup)?.clipToPadding = false

        ViewCompat.setOnApplyWindowInsetsListener(wrapper) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            val p = WindowInsetsMath.resolve(
                barsLeft = bars.left, barsTop = bars.top, barsRight = bars.right, barsBottom = bars.bottom,
                cutoutLeft = cutout.left, cutoutRight = cutout.right,
                imeBottom = ime.bottom,
            )
            val lp = spacer.layoutParams
            if (lp.height != p.top) {
                lp.height = p.top
                spacer.layoutParams = lp
            }
            // Extra room under the last item so it never sits flush against the navigation bar.
            content.setPadding(p.left, 0, p.right, p.bottom + dp(BOTTOM_SPACE_DP))

            // Consume nothing: return the insets unchanged so any child that wants to react to the
            // keyboard still can. Returning CONSUMED here would silently break those.
            insets
        }
        // The listener above only fires on the next inset dispatch. A view added after the window
        // already has its insets (which is every one of these, since setContentView runs well
        // after attach on a warm activity) would otherwise sit unpadded until something moved.
        ViewCompat.requestApplyInsets(wrapper)
    }

    /**
     * Builds the Pure-OLED Monochrome minimalist screen frame: subtle dark charcoal top AppBar
     * (`@color/oneui_topbar_surface`) with monochrome back/icon, optional trailing action, and a
     * single 1px functional bottom hairline over a pure `@color/oneui_canvas` scrolling body.
     */
    protected fun buildOneUiScreenView(
        title: String,
        showBack: Boolean = true,
        subtitle: String? = null,
        @androidx.annotation.DrawableRes icon: Int? = null,
        trailingAction: View? = null,
        content: View,
        onBack: (() -> Unit)? = null,
        bottomBar: View? = null,
        scrollBottomPaddingDp: Int = BOTTOM_SPACE_DP,
    ): LinearLayout {
        val canvasColor = ContextCompat.getColor(this, R.color.oneui_canvas)
        val topBarColor = ContextCompat.getColor(this, R.color.oneui_topbar_surface)
        val iconTint = OneUiComponents.monochromeIconColor(this)
        val hairlineColor = withAlpha(attrColor(android.R.attr.textColorPrimary), 0x40)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasColor)
            layoutParams = ViewGroup.LayoutParams(LP_MATCH, LP_MATCH)
        }

        val appBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(topBarColor)
        }
        val barRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(8), dp(8), dp(16), dp(8))
        }
        if (showBack) {
            val backBtn = TextView(this).apply {
                text = "\u2190"
                textSize = 22f
                gravity = Gravity.CENTER
                contentDescription = "Navigate up"
                setTextColor(iconTint)
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                    marginEnd = dp(4)
                }
                val outValue = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)
                setBackgroundResource(outValue.resourceId)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    UiTapHaptics.tick(it)
                    if (onBack != null) onBack() else finish()
                }
            }
            barRow.addView(backBtn)
        }

        if (icon != null) {
            barRow.addView(android.widget.ImageView(this).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(iconTint)
                layoutParams = LinearLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP)).apply {
                    marginStart = if (showBack) dp(4) else dp(12)
                    marginEnd = dp(10)
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }

        val titleCol = vertical(0).apply {
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f).apply {
                marginStart = when {
                    icon != null -> 0
                    showBack -> dp(4)
                    else -> dp(12)
                }
            }
        }
        titleCol.addView(TextView(this).apply {
            text = title
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(attrColor(android.R.attr.textColorPrimary))
        })
        if (!subtitle.isNullOrBlank()) {
            titleCol.addView(TextView(this).apply {
                text = subtitle
                textSize = 13f
                setTextColor(attrColor(android.R.attr.textColorSecondary))
                setPadding(0, dp(2), 0, 0)
            })
        }
        barRow.addView(titleCol)
        if (trailingAction != null) {
            barRow.addView(trailingAction)
        }
        appBar.addView(barRow)
        appBar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, 1)
            setBackgroundColor(hairlineColor)
        })

        val scrollView = ScrollView(this).apply {
            setBackgroundColor(canvasColor)
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, 0, 1f)
            addView(content)
        }
        activeOneUiScrollView = scrollView

        root.addView(appBar)
        root.addView(scrollView)
        if (bottomBar != null) {
            if (bottomBar.layoutParams == null) {
                bottomBar.layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
            }
            root.addView(bottomBar)
        }

        val baseBottomBarLeft = bottomBar?.paddingLeft ?: 0
        val baseBottomBarTop = bottomBar?.paddingTop ?: 0
        val baseBottomBarRight = bottomBar?.paddingRight ?: 0
        val baseBottomBarBottom = bottomBar?.paddingBottom ?: 0

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val p = WindowInsetsMath.resolve(
                barsLeft = bars.left,
                barsTop = bars.top,
                barsRight = bars.right,
                barsBottom = bars.bottom,
                cutoutLeft = cutout.left,
                cutoutRight = cutout.right,
                imeBottom = ime.bottom,
            )
            appBar.setPadding(p.left, p.top, p.right, 0)
            if (bottomBar != null) {
                scrollView.setPadding(p.left, dp(4), p.right, dp(scrollBottomPaddingDp.coerceAtLeast(16)))
                bottomBar.setPadding(
                    baseBottomBarLeft + p.left,
                    baseBottomBarTop,
                    baseBottomBarRight + p.right,
                    baseBottomBarBottom + maxOf(ime.bottom, bars.bottom),
                )
            } else {
                scrollView.setPadding(p.left, dp(4), p.right, p.bottom + dp(scrollBottomPaddingDp))
            }
            insets
        }
        root.viewTreeObserver.addOnGlobalLayoutListener { updateRowDividers(root) }
        return root
    }

    /**
     * Samsung One UI AMOLED hairline screen frame (Phase 3A.3): sticky top AppBar with back
     * navigation, optional 24dp monochrome icon, optional trailing action, and 1px hairline divider,
     * over a scrolling body on `@color/oneui_canvas`.
     */
    protected fun setOneUiScreenContent(
        title: String,
        showBack: Boolean = true,
        subtitle: String? = null,
        @androidx.annotation.DrawableRes icon: Int? = null,
        trailingAction: View? = null,
        content: View,
        onBack: (() -> Unit)? = null,
        bottomBar: View? = null,
    ) {
        val root = buildOneUiScreenView(
            title = title,
            showBack = showBack,
            subtitle = subtitle,
            icon = icon,
            trailingAction = trailingAction,
            content = content,
            onBack = onBack,
            bottomBar = bottomBar,
        )
        super.setContentView(root)
        ViewCompat.requestApplyInsets(root)
    }

    /** Crisp 1px hairline divider matching the Home screen inset-divider formula. */
    protected fun hairlineDivider(insetStartDp: Int = 24, insetEndDp: Int = 24): View =
        OneUiComponents.hairlineDivider(this, insetStartDp, insetEndDp)

    /** Rounded 24dp Samsung One UI surface card with 1dp border and consistent screen margins. */
    protected fun oneUiCard(padH: Int = 0, padV: Int = 0): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(24).toFloat()
            setColor(ContextCompat.getColor(this@BaseSettingsActivity, R.color.oneui_card_surface))
            setStroke(dp(1), ContextCompat.getColor(this@BaseSettingsActivity, R.color.oneui_card_border))
        }
        clipToOutline = true
        setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
        layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
            bottomMargin = dp(12)
        }
    }

    override fun onResume() {
        super.onResume()
        // Phase 3B.4: cancel a sibling Settings screen's pending "not foreground" so in-app
        // Activity-to-Activity navigation never flashes the Edge-Dock Pill for one frame.
        cancelPendingForegroundClear()
        WhisperAccessibilityService.setMainActivityForeground(true)
    }

    override fun onPause() {
        super.onPause()
        val h = mainForegroundHandler()
        h.removeCallbacks(clearForegroundRunnable)
        h.postDelayed(clearForegroundRunnable, PAUSE_DEBOUNCE_MS)
    }

    // --- UI Helpers (moved verbatim from the old single-Activity MainActivity, #93) ---

    protected fun settingsRow(
        title: String,
        subtitle: String,
        widget: View? = null,
        indent: Int = 0,
        icon: Int? = null,
        details: String? = null,
        hapticOnTap: Boolean = true,
        onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24) + dp(INDENT_STEP_DP) * indent, dp(16), dp(24), dp(16))
            isClickable = onClick != null
            isFocusable = onClick != null
            if (onClick != null) {
                val outValue = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                setBackgroundResource(outValue.resourceId)
                setOnClickListener {
                    if (hapticOnTap) UiTapHaptics.tick(this)
                    onClick()
                }
            }
        }

        val textContainer = vertical(0).apply {
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        }

        // Medium-weight title over a regular subtitle, so a long list reads as "name, then what
        // it does" at a glance instead of two lines of equal weight.
        textContainer.addView(TextView(this).apply {
            tag = "title"
            text = title
            textSize = 17f
            typeface = Typeface.DEFAULT
            setTextColor(attrColor(android.R.attr.textColorPrimary))
        })

        textContainer.addView(TextView(this).apply {
            tag = "subtitle"
            text = subtitle
            textSize = 14f
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextColor(attrColor(android.R.attr.textColorSecondary))
            setPadding(0, dp(3), 0, 0)
        })

        // Optional fine print under the subtitle: the caveats a short subtitle leaves out, set
        // smaller and lighter so the subtitle stays the line people actually read.
        if (details != null) textContainer.addView(TextView(this).apply {
            tag = "details"
            text = details
            textSize = 13f
            alpha = DETAILS_ALPHA
            setLineSpacing(dp(2).toFloat(), 1f)
            setTextColor(attrColor(android.R.attr.textColorSecondary))
            setPadding(0, dp(4), 0, 0)
        })

        if (icon != null) {
            row.addView(android.widget.ImageView(this).apply {
                setImageResource(icon)
                imageTintList = android.content.res.ColorStateList.valueOf(
                    OneUiComponents.monochromeIconColor(this@BaseSettingsActivity),
                )
                layoutParams = LinearLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP)).apply { marginEnd = dp(ICON_GAP_DP) }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
        row.addView(textContainer)
        if (widget != null) {
            // Keep a gap so wrapped text never runs into the control. With fine print under the
            // subtitle the row gets tall, so the control sits beside the title it belongs to
            // instead of floating in the middle of the paragraph.
            (textContainer.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(16)
            if (details != null) {
                val lp = widget.layoutParams?.let { LinearLayout.LayoutParams(it) } ?: LinearLayout.LayoutParams(LP_WRAP, LP_WRAP)
                widget.layoutParams = lp.apply { gravity = Gravity.TOP; topMargin = dp(6) }
            }
            row.addView(widget)
        }

        // Borderless Pure-OLED minimalist row rhythm: decorative inter-row dividers are omitted
        // so rows breathe cleanly on `#000000` with structural hairlines placed only at true boundaries.
        return row
    }

    /** Greys out a row whose setting only matters while another switch is on (e.g. "Auto-hide
     *  delay" under "Auto-hide icon"): dimmed and not tappable, but still visible, so the user can
     *  see what turning the parent on would unlock. */
    protected fun setRowEnabled(row: View, enabled: Boolean) {
        row.isEnabled = enabled
        row.alpha = if (enabled) 1f else DISABLED_ALPHA
        if (row is ViewGroup) for (i in 0 until row.childCount) row.getChildAt(i).isEnabled = enabled
    }

    protected fun sectionHeader(title: String) = TextView(this).apply {
        text = title
        textSize = 14f
        letterSpacing = 0.02f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(OneUiComponents.sectionHeaderColor(this@BaseSettingsActivity))
        setPadding(dp(24), dp(28), dp(24), dp(8))
    }

    /** A short paragraph under a header or row that explains a whole group, set in the same
     *  secondary style everywhere so explanations never compete with row titles. */
    protected fun explainer(text: String) = TextView(this).apply {
        this.text = text
        textSize = 14f
        setLineSpacing(dp(2).toFloat(), 1f)
        setTextColor(attrColor(android.R.attr.textColorSecondary))
        setPadding(dp(24), 0, dp(24), dp(12))
    }

    /** A smaller, indented label for a subsection nested inside a top-level feature (#49) -- e.g.
     *  "Local models" under Speech recognition -- visually distinct from [sectionHeader] so it never
     *  reads as another same-level top-level area. */
    protected fun subsectionHeader(title: String, indent: Int = 1) = TextView(this).apply {
        text = title
        textSize = 13f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(attrColor(android.R.attr.textColorSecondary))
        setPadding(dp(24) + dp(INDENT_STEP_DP) * indent, dp(16), dp(24), dp(4))
    }

    /** The single consistent "this is a sub-item of the section above it" mechanism used
     *  everywhere in Settings (#49): a thin tinted accent bar to the left of an indented content
     *  column. Returns the outer view to add/remove from the parent for show/hide, and the inner
     *  content column that callers add their nested rows to. */
    protected data class NestedGroup(val outer: View, val content: LinearLayout)

    protected fun nestedGroup(): NestedGroup {
        val content = vertical(0)
        // The accent bar sits inside the same left gutter every settingsRow/subsectionHeader
        // already leaves before its dp(24)-inset text, so nested rows land a modest, consistent
        // step further right than their parent's own text -- not stacked on top of it.
        val accent = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(3), LP_MATCH).apply { marginStart = dp(12) }
            setBackgroundColor(withAlpha(OneUiComponents.sectionHeaderColor(this@BaseSettingsActivity), 0x44))
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(accent)
            addView(content.apply {
                layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
            })
        }
        return NestedGroup(outer, content)
    }

    protected fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    protected fun vertical(padH: Int, padV: Int = padH) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(padH, padV, padH, padV)
    }

    protected fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    protected fun attrColor(attr: Int): Int {
        val ta = obtainStyledAttributes(intArrayOf(attr))
        val color = ta.getColor(0, 0)
        ta.recycle()
        return color
    }

    protected fun prefs() = getSharedPreferences("ramblr", MODE_PRIVATE)

    protected fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    /** Confirms clearing a stored secret when the user saves a blank value over it (#89). Shared
     *  by every screen with a credential field: TranscriptionActivity/CleanupActivity's OpenAI
     *  key row (#93) and AdvancedActivity's three waterfall credential rows. */
    protected fun confirmRemoveSecret(label: String, onConfirm: () -> Unit) {
        android.app.AlertDialog.Builder(this)
            .setTitle("Remove $label?")
            .setMessage("The saved $label will be deleted from this device.")
            .setPositiveButton("Remove") { _, _ -> onConfirm() }
            .setNegativeButton("Keep", null)
            .show()
    }

    companion object {
        const val LP_MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val LP_WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        // Consistent nesting indent step (#49) -- see nestedGroup()/subsectionHeader()/settingsRow's indent param.
        const val INDENT_STEP_DP = 16
        // Breathing room below the last item of every screen, on top of the navigation bar inset.
        const val BOTTOM_SPACE_DP = 32
        const val ICON_DP = 24
        const val ICON_GAP_DP = 20
        const val DISABLED_ALPHA = 0.38f
        const val DETAILS_ALPHA = 0.8f

        /** Phase 3B.4: how long a paused Settings screen waits before telling the overlay that
         *  Settings has left the foreground. Long enough to cover the pause→resume gap of an
         *  in-app Activity switch; short enough that leaving the app still restores the ring
         *  promptly. */
        const val PAUSE_DEBOUNCE_MS = 150L

        // Lazy so pure-JVM tests referencing subclass companions (e.g. CloudProviderActivity)
        // never hit Looper.getMainLooper() during BaseSettingsActivity static initialization.
        private var foregroundHandler: android.os.Handler? = null

        private fun mainForegroundHandler(): android.os.Handler =
            foregroundHandler ?: android.os.Handler(android.os.Looper.getMainLooper()).also {
                foregroundHandler = it
            }

        internal val clearForegroundRunnable = Runnable {
            WhisperAccessibilityService.setMainActivityForeground(false)
        }

        internal fun cancelPendingForegroundClear() {
            foregroundHandler?.removeCallbacks(clearForegroundRunnable)
        }

        /** Status-bar spacer tag used by [setContentView]'s legacy-screen wrapper. */
        const val STATUS_BAR_SPACER_TAG = "status_bar_spacer"
    }
}
