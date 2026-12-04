package com.example.doan20.model

import org.json.JSONObject

data class NotificationModel(
    val id: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val targetScope: String = "all", // "all" | "room" | "user"
    val targetRoomId: String = "",
    val targetUserId: String = "",
    val targetLabel: String = "",
    val title: String = "",
    val message: String = "",
    val imageBase64: String = "",
    val category: String = "general", // "rent" | "maintenance" | "general"
    val createdAt: Long = 0L,
    val readCount: Int = 0,
    val recipientCount: Int = 0,
    var isRead: Boolean = false
) {
    fun getCategoryDisplay(): String {
        return when (category.lowercase()) {
            "rent" -> "Tiền phòng / Hóa đơn"
            "maintenance" -> "Bảo trì / Sửa chữa"
            else -> "Thông báo chung"
        }
    }

    companion object {
        fun fromJson(obj: JSONObject?): NotificationModel {
            if (obj == null) return NotificationModel()
            return NotificationModel(
                id = obj.optString("id", ""),
                senderUid = obj.optString("senderUid", ""),
                senderName = obj.optString("senderName", "Chủ nhà"),
                targetScope = obj.optString("targetScope", "all"),
                targetRoomId = obj.optString("targetRoomId", ""),
                targetUserId = obj.optString("targetUserId", ""),
                targetLabel = obj.optString("targetLabel", ""),
                title = obj.optString("title", ""),
                message = obj.optString("message", ""),
                imageBase64 = obj.optString("imageBase64", ""),
                category = obj.optString("category", "general"),
                createdAt = obj.optLong("createdAt", 0L),
                readCount = obj.optInt("readCount", 0),
                recipientCount = obj.optInt("recipientCount", 0),
                isRead = obj.optBoolean("isRead", false)
            )
        }
    }
}
