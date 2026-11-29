package com.example.safeward.ui.dashboard

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.safeward.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotificationAdapter : RecyclerView.Adapter<NotificationAdapter.ViewHolder>() {

    private val items = mutableListOf<WardNotification>()

    fun submitList(list: List<WardNotification>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_ward_notification, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val iconView: ImageView = itemView.findViewById(R.id.notificationIcon)
        private val messageText: TextView = itemView.findViewById(R.id.notificationMessageText)
        private val timeText: TextView = itemView.findViewById(R.id.notificationTimeText)
        private val relBadge: TextView = itemView.findViewById(R.id.notificationRelBadge)

        fun bind(item: WardNotification) {
            val ctx = itemView.context
            messageText.text = item.message

            val timeFmt = SimpleDateFormat("hh:mm:ss a", Locale.US)
            timeText.text = timeFmt.format(Date(item.timestampMs))
            relBadge.text = formatRelative(item.timestampMs)

            val iconRes = when (item.status.uppercase()) {
                "FALL_DETECTED" -> R.drawable.ic_alert_triangle
                "MOVEMENT" -> R.drawable.ic_walk
                else -> R.drawable.ic_check_circle
            }
            val tintRes = when (item.status.uppercase()) {
                "FALL_DETECTED" -> R.color.alert_urgent_red
                "MOVEMENT" -> R.color.text_soft_charcoal
                else -> R.color.text_muted_slate
            }
            iconView.setImageResource(iconRes)
            iconView.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, tintRes))
        }

        private fun formatRelative(ts: Long): String {
            val sec = ((System.currentTimeMillis() - ts) / 1000L).coerceAtLeast(0L)
            return when {
                sec < 5 -> "Just now"
                sec < 60 -> "${sec}s ago"
                sec < 3600 -> "${sec / 60}m ago"
                else -> "${sec / 3600}h ago"
            }
        }
    }
}
