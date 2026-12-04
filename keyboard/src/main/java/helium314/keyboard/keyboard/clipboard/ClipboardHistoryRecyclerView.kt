// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.yeshua.rhemacadence.keyboard.KeyboardMotionUtil
import helium314.keyboard.latin.ClipboardHistoryManager
import kotlin.math.abs

class ClipboardHistoryRecyclerView @JvmOverloads constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0
) : RecyclerView(context, attrs, defStyleAttr) {

    var placeholderView: View? = null
    var onEntrySwipedForDelete: ((Int) -> Unit)? = null
    val historyManager: ClipboardHistoryManager? get() = (adapter as? ClipboardAdapter?)?.clipboardHistoryManager

    @Suppress("unused")
    private val swipeCallback = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
        override fun onMove(recyclerView: RecyclerView, viewHolder: ViewHolder, target: ViewHolder) = false

        override fun getSwipeThreshold(viewHolder: ViewHolder): Float = SWIPE_DELETE_THRESHOLD

        override fun getAnimationDuration(
            recyclerView: RecyclerView,
            animationType: Int,
            animateDx: Float,
            animateDy: Float,
        ): Long {
            return if (KeyboardMotionUtil.areAnimationsEnabled(context)) {
                KeyboardMotionUtil.DURATION_SWIPE_OUT_MS
            } else {
                0L
            }
        }

        override fun getSwipeDirs(recyclerView: RecyclerView, viewHolder: ViewHolder): Int {
            val clipAdapter = adapter as? ClipboardAdapter
            if (clipAdapter?.isDeleteMode == true || clipAdapter?.isPinEditMode == true) {
                return 0 // disable swipe-to-delete during multi-select Delete or Pin mode
            }
            val pos = viewHolder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION || clipAdapter?.isUndoSlotPosition(pos) == true) {
                return 0 // never swipe the in-place Undo delete card
            }
            val managerPos = clipAdapter?.toManagerPosition(pos) ?: pos
            if (managerPos < 0 || historyManager?.canRemove(managerPos) == false)
                return 0 // block swipe for pinned items
            return super.getSwipeDirs(recyclerView, viewHolder)
        }

        override fun onChildDraw(
            c: Canvas,
            recyclerView: RecyclerView,
            viewHolder: ViewHolder,
            dX: Float,
            dY: Float,
            actionState: Int,
            isCurrentlyActive: Boolean,
        ) {
            if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
                viewHolder.itemView.translationX = dX
                val width = viewHolder.itemView.width.coerceAtLeast(1).toFloat()
                val progress = (abs(dX) / width).coerceIn(0f, 1f)
                viewHolder.itemView.alpha = (1f - progress * 0.55f).coerceIn(0.35f, 1f)
                return
            }
            super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
        }

        override fun clearView(recyclerView: RecyclerView, viewHolder: ViewHolder) {
            super.clearView(recyclerView, viewHolder)
            viewHolder.itemView.translationX = 0f
            val clipAdapter = adapter as? ClipboardAdapter
            val pos = viewHolder.bindingAdapterPosition
            val managerPos = clipAdapter?.toManagerPosition(pos) ?: pos
            val isPinnedInDelete = clipAdapter?.isDeleteMode == true &&
                pos != RecyclerView.NO_POSITION &&
                managerPos >= 0 &&
                historyManager?.canRemove(managerPos) == false
            viewHolder.itemView.alpha = if (isPinnedInDelete) 0.55f else 1.0f
        }

        override fun onSwiped(viewHolder: ViewHolder, dir: Int) {
            val pos = viewHolder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                dispatchSwipeDelete(pos)
            }
        }
    }

    private fun dispatchSwipeDelete(position: Int) {
        val handler = onEntrySwipedForDelete
        if (handler != null) {
            handler(position)
        } else {
            historyManager?.removeEntry(position)
            adapter?.notifyDataSetChanged()
        }
    }

    @Suppress("unused")
    private val touchHelper = ItemTouchHelper(swipeCallback).attachToRecyclerView(this)

    internal fun getSwipeDirsForTest(viewHolder: ViewHolder): Int = swipeCallback.getSwipeDirs(this, viewHolder)

    internal fun swipeForTest(position: Int) {
        val clipAdapter = adapter as? ClipboardAdapter
        if (clipAdapter?.isDeleteMode == true || clipAdapter?.isPinEditMode == true) return
        if (clipAdapter?.isUndoSlotPosition(position) == true) return
        val managerPos = clipAdapter?.toManagerPosition(position) ?: position
        if (managerPos < 0 || historyManager?.canRemove(managerPos) == false) return
        dispatchSwipeDelete(position)
    }

    companion object {
        const val SWIPE_DELETE_THRESHOLD = 0.35f
    }

    private val adapterDataObserver: AdapterDataObserver = object : AdapterDataObserver() {
        override fun onChanged() {
            checkAdapterContentChange()
        }

        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
            checkAdapterContentChange()
        }

        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) {
            checkAdapterContentChange()
        }

        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) {
            checkAdapterContentChange()
        }
    }

    private fun checkAdapterContentChange() {
        if (placeholderView == null) return
        val adapterIsEmpty = adapter == null || adapter?.itemCount == 0
        if (isVisible && adapterIsEmpty) {
            placeholderView!!.visibility = VISIBLE
            visibility = INVISIBLE
        } else if (isInvisible && !adapterIsEmpty) {
            placeholderView!!.visibility = INVISIBLE
            visibility = VISIBLE
        }
    }

    override fun setAdapter(adapter: Adapter<*>?) {
        this.adapter?.unregisterAdapterDataObserver(adapterDataObserver)
        super.setAdapter(adapter)
        checkAdapterContentChange()
        adapter?.registerAdapterDataObserver(adapterDataObserver)
    }

}
