package com.example.safeward.ui.dashboard

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.safeward.R
import com.example.safeward.model.RoomTelemetry

class WardRoomAdapter(
    private val onRoomClick: (RoomTelemetry) -> Unit
) : RecyclerView.Adapter<WardRoomAdapter.ViewHolder>() {

    private val items = mutableListOf<RoomTelemetry>()
    private var selectedRoomId: String? = null
    private var rssiByRoom: Map<String, Int> = emptyMap()

    fun submitList(
        rooms: List<RoomTelemetry>,
        selectedId: String?,
        rssiMap: Map<String, Int>
    ) {
        items.clear()
        items.addAll(rooms)
        selectedRoomId = selectedId
        rssiByRoom = rssiMap
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_ward_room, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val room = items[position]
        holder.bind(room, room.roomId == selectedRoomId, rssiByRoom[room.roomId], onRoomClick)
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val iconCircle: View = itemView.findViewById(R.id.roomIconCircle)
        private val iconView: ImageView = itemView.findViewById(R.id.roomIcon)
        private val nameText: TextView = itemView.findViewById(R.id.roomTitleText)
        private val metaText: TextView = itemView.findViewById(R.id.roomMetaText)
        private val statusBadge: TextView = itemView.findViewById(R.id.roomStatusBadge)

        fun bind(
            room: RoomTelemetry,
            selected: Boolean,
            rssiDbm: Int?,
            onClick: (RoomTelemetry) -> Unit
        ) {
            val ctx = itemView.context
            val isFall = room.fallDetected || room.csiStatus.equals("FALL_DETECTED", ignoreCase = true)
            val isMovement = !isFall && room.csiStatus.equals("MOVEMENT", ignoreCase = true)
            val isOffline = room.csiStatus.equals("OFFLINE", ignoreCase = true)

            nameText.text = "Room ${room.roomId} — ${room.patientName}"
            val signalPart = if (rssiDbm != null) " • ${rssiDbm} dBm" else ""
            metaText.text = "HR ${room.heartRateBpm} bpm • SpO2 ${room.spo2Percent}%$signalPart"

            val cardBgColor = ContextCompat.getColor(
                ctx,
                when {
                    isFall -> R.color.vitals_blush_petal
                    isMovement -> R.color.csi_soft_sky_mist
                    isOffline -> R.color.security_soft_lavender
                    else -> R.color.surface_warm_linen
                }
            )
            val borderColor = ContextCompat.getColor(
                ctx,
                when {
                    isFall -> R.color.alert_urgent_red
                    selected -> R.color.text_soft_charcoal
                    else -> R.color.security_soft_lavender
                }
            )
            val strokePx = ((if (selected || isFall) 2 else 1) * ctx.resources.displayMetrics.density).toInt()
            val cardShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f * ctx.resources.displayMetrics.density
                setColor(cardBgColor)
                setStroke(strokePx, borderColor)
            }
            itemView.background = cardShape

            val charcoal = ContextCompat.getColor(ctx, R.color.text_soft_charcoal)
            val cream = ContextCompat.getColor(ctx, R.color.bg_cloud_cream)
            val blush = ContextCompat.getColor(ctx, R.color.vitals_blush_petal)

            if (isFall) {
                iconView.setImageResource(R.drawable.ic_alert_triangle)
                iconCircle.backgroundTintList = ColorStateList.valueOf(charcoal)
                iconView.imageTintList = ColorStateList.valueOf(blush)
                statusBadge.text = "FALL DETECTED"
                statusBadge.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(ctx, R.color.alert_urgent_red)
                )
                statusBadge.setTextColor(ContextCompat.getColor(ctx, R.color.white))
            } else if (isMovement) {
                iconView.setImageResource(R.drawable.ic_walk)
                iconCircle.backgroundTintList = ColorStateList.valueOf(cream)
                iconView.imageTintList = ColorStateList.valueOf(charcoal)
                statusBadge.text = "MOVEMENT"
                statusBadge.backgroundTintList = ColorStateList.valueOf(cream)
                statusBadge.setTextColor(charcoal)
            } else if (isOffline) {
                iconView.setImageResource(R.drawable.ic_bed)
                iconCircle.backgroundTintList = ColorStateList.valueOf(cream)
                iconView.imageTintList = ColorStateList.valueOf(charcoal)
                statusBadge.text = "OFFLINE"
                statusBadge.backgroundTintList = ColorStateList.valueOf(cream)
                statusBadge.setTextColor(charcoal)
            } else {
                iconView.setImageResource(R.drawable.ic_bed)
                iconCircle.backgroundTintList = ColorStateList.valueOf(cream)
                iconView.imageTintList = ColorStateList.valueOf(charcoal)
                statusBadge.text = "NORMAL"
                statusBadge.backgroundTintList = ColorStateList.valueOf(cream)
                statusBadge.setTextColor(charcoal)
            }

            itemView.setOnClickListener { onClick(room) }
        }
    }
}
