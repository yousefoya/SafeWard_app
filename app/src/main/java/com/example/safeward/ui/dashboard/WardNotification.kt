package com.example.safeward.ui.dashboard

/** In-app notification item shown in the Ward Dashboard emergency notifications sheet. */
data class WardNotification(
    val id: Long,
    val roomId: String,
    val message: String,
    val status: String, // NORMAL | MOVEMENT | FALL_DETECTED | OFFLINE
    val timestampMs: Long
)
