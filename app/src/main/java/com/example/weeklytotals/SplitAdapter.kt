package com.example.weeklytotals

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.weeklytotals.data.SplitBalance
import com.example.weeklytotals.data.SplitEntry
import com.example.weeklytotals.util.EntryTime

class SplitAdapter(
    private val onItemClick: (SplitEntry) -> Unit,
    private val onItemLongClick: (SplitEntry) -> Unit
) : ListAdapter<SplitEntry, SplitAdapter.ViewHolder>(SplitEntryDiffCallback()) {

    private var categoryColors: Map<String, String> = emptyMap()
    private var categoryDisplayNames: Map<String, String> = emptyMap()
    private var userEmail: String = ""

    fun setMeta(colors: Map<String, String>, displayNames: Map<String, String>, email: String) {
        categoryColors = colors
        categoryDisplayNames = displayNames
        userEmail = email
        notifyDataSetChanged()
    }

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val colorDot: View = itemView.findViewById(R.id.viewColorDot)
        val textCategory: TextView = itemView.findViewById(R.id.textViewCategory)
        val textComment: TextView = itemView.findViewById(R.id.textViewComment)
        val textTime: TextView = itemView.findViewById(R.id.textViewTime)
        val textAmount: TextView = itemView.findViewById(R.id.textViewAmount)
        val textBadge: TextView = itemView.findViewById(R.id.textViewBadge)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_split_entry, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = getItem(position)
        val context = holder.itemView.context

        // Category name
        holder.textCategory.text = categoryDisplayNames[entry.category] ?: entry.category

        // Comment
        holder.textComment.text = entry.comment
        holder.textTime.text = EntryTime.withCreator(EntryTime.format(context, entry.createdAt), entry.createdByEmail)

        // Color dot
        val colorHex = categoryColors[entry.category]
        val dotColor = if (colorHex != null) Color.parseColor(colorHex) else Color.GRAY
        val dotDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
        holder.colorDot.background = dotDrawable

        // Amount with sign based on perspective
        val effect = SplitBalance.effect(entry, userEmail)
        val displayAmount = String.format(if (effect < 0) "-$%.2f" else "+$%.2f", Math.abs(effect))
        val amountColor = context.getColor(
            when {
                entry.splitType == SplitEntry.TYPE_SETTLEMENT -> R.color.refund
                effect < 0 -> R.color.negative
                else -> R.color.positive
            }
        )
        holder.textAmount.text = displayAmount
        holder.textAmount.setTextColor(amountColor)

        // Badge
        val (badgeText, badgeColor) = when (entry.splitType) {
            SplitEntry.TYPE_EQUAL -> "EQUAL" to R.color.primary
            SplitEntry.TYPE_I_OWE -> "I OWE" to R.color.negative
            SplitEntry.TYPE_THEY_OWE -> "THEY OWE" to R.color.positive
            SplitEntry.TYPE_SETTLEMENT -> "SETTLE" to R.color.refund
            else -> entry.splitType to R.color.badgeOther
        }
        holder.textBadge.text = badgeText
        val badgeDrawable = GradientDrawable().apply {
            cornerRadius = 100f * holder.itemView.resources.displayMetrics.density
            setColor(context.getColor(badgeColor))
        }
        holder.textBadge.background = badgeDrawable

        holder.itemView.setOnClickListener { onItemClick(entry) }
        holder.itemView.setOnLongClickListener {
            onItemLongClick(entry)
            true
        }
    }

    private class SplitEntryDiffCallback : DiffUtil.ItemCallback<SplitEntry>() {
        override fun areItemsTheSame(oldItem: SplitEntry, newItem: SplitEntry): Boolean {
            return oldItem.id == newItem.id
        }

        override fun areContentsTheSame(oldItem: SplitEntry, newItem: SplitEntry): Boolean {
            return oldItem == newItem
        }
    }
}
