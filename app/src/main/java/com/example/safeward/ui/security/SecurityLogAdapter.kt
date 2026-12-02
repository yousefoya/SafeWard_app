package com.example.safeward.ui.security

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.safeward.R
import com.example.safeward.model.SecurityLog

/**
 * Renders blocked/rejected/unblocked security anomalies in the Security Audit Log feed
 * using the SafeWard Ultra-Light & Serene color palette, with per-source Block/Unblock control.
 */
class SecurityLogAdapter(
    private val onToggleBlock: (SecurityLog) -> Unit = {}
) : RecyclerView.Adapter<SecurityLogAdapter.ViewHolder>() {

    private val items = mutableListOf<SecurityLog>()

    fun submitList(logs: List<SecurityLog>) {
        items.clear()
        items.addAll(logs)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_security_log, parent, false)
        return ViewHolder(view, onToggleBlock)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(
        itemView: View,
        private val onToggleBlock: (SecurityLog) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {
        private val attackTypeBadge: TextView = itemView.findViewById(R.id.attackTypeBadge)
        private val actionBadge: TextView = itemView.findViewById(R.id.actionBadge)
        private val roomAndSourceText: TextView = itemView.findViewById(R.id.roomAndSourceText)
        private val reasonText: TextView = itemView.findViewById(R.id.reasonText)
        private val timestampText: TextView = itemView.findViewById(R.id.timestampText)
        private val logIdText: TextView = itemView.findViewById(R.id.logIdText)
        private val blockToggleButton: TextView = itemView.findViewById(R.id.blockToggleButton)

        fun bind(log: SecurityLog) {
            val ctx = itemView.context

            attackTypeBadge.text = formatAttackLabel(log.attackType)
            val badgeColorRes = when (log.attackType) {
                "CROSS_LAYER_SPOOF" -> R.color.vitals_blush_petal
                "REPLAY_ATTACK" -> R.color.alert_warning_amber
                "UNAUTHORIZED_DEVICE" -> R.color.security_soft_lavender
                else -> R.color.surface_warm_linen
            }
            ViewCompat.setBackgroundTintList(
                attackTypeBadge,
                ColorStateList.valueOf(ContextCompat.getColor(ctx, badgeColorRes))
            )

            val isUnblocked = log.actionTaken.equals("UNBLOCKED", ignoreCase = true)
            actionBadge.text = log.actionTaken
            ViewCompat.setBackgroundTintList(
                actionBadge,
                ColorStateList.valueOf(
                    ContextCompat.getColor(
                        ctx,
                        if (isUnblocked) R.color.status_safe_mint else R.color.alert_critical_rose
                    )
                )
            )
            actionBadge.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isUnblocked) R.color.text_soft_charcoal else R.color.white
                )
            )

            blockToggleButton.text = if (isUnblocked) "Block" else "Unblock"
            ViewCompat.setBackgroundTintList(
                blockToggleButton,
                ColorStateList.valueOf(
                    ContextCompat.getColor(
                        ctx,
                        if (isUnblocked) R.color.vitals_blush_petal else R.color.surface_warm_linen
                    )
                )
            )
            blockToggleButton.setOnClickListener { onToggleBlock(log) }

            roomAndSourceText.text = "Room ${log.roomId} • ${log.sourceId}"
            reasonText.text = log.reason
            timestampText.text = formatTimestamp(log.timestamp)
            logIdText.text = log.logId
        }

        private fun formatAttackLabel(type: String): String = when (type) {
            "CROSS_LAYER_SPOOF" -> "Cross-Layer Spoof"
            "REPLAY_ATTACK" -> "Replay Attack"
            "UNAUTHORIZED_DEVICE" -> "Unauthorized Device"
            else -> type.replace('_', ' ')
        }

        private fun formatTimestamp(raw: String): String =
            raw.replace('T', ' ').substringBefore('+')
    }
}
