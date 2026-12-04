package com.example.doan20.model

import org.json.JSONObject

data class ChatContactModel(
    val uid: String = "",
    val fullName: String = "",
    val role: String = "user",
    val roomId: String = "",
    val roomName: String = ""
) {
    fun isAdmin(): Boolean = role.equals("admin", ignoreCase = true)

    fun getInitials(): String {
        val parts = fullName.trim().split(" ").filter { it.isNotBlank() }
        return when {
            parts.size >= 2 -> "${parts.first().first()}${parts.last().first()}".uppercase()
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "ND"
        }
    }

    companion object {
        fun fromJson(obj: JSONObject?): ChatContactModel {
            if (obj == null) return ChatContactModel()
            return ChatContactModel(
                uid = obj.optString("uid", ""),
                fullName = obj.optString("fullName", ""),
                role = obj.optString("role", "user"),
                roomId = obj.optString("roomId", ""),
                roomName = obj.optString("roomName", "")
            )
        }
    }
}

data class ChatConversationModel(
    val id: String = "",
    val type: String = "direct", // "direct" | "room"
    val title: String = "",
    val subtitle: String = "",
    val roomId: String = "",
    val peerUid: String = "",
    val peerRole: String = "",
    val memberCount: Int = 0,
    val lastMessageText: String = "",
    val lastMessageAt: Long = 0L,
    var unreadCount: Int = 0,
    val createdAt: Long = 0L
) {
    fun isRoomGroup(): Boolean = type == "room"

    fun getInitials(): String {
        if (isRoomGroup()) return "P"
        val parts = title.trim().split(" ").filter { it.isNotBlank() }
        return when {
            parts.size >= 2 -> "${parts.first().first()}${parts.last().first()}".uppercase()
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "CH"
        }
    }

    companion object {
        fun fromJson(obj: JSONObject?): ChatConversationModel {
            if (obj == null) return ChatConversationModel()
            return ChatConversationModel(
                id = obj.optString("id", ""),
                type = obj.optString("type", "direct"),
                title = obj.optString("title", ""),
                subtitle = obj.optString("subtitle", ""),
                roomId = obj.optString("roomId", ""),
                peerUid = obj.optString("peerUid", ""),
                peerRole = obj.optString("peerRole", ""),
                memberCount = obj.optInt("memberCount", 0),
                lastMessageText = obj.optString("lastMessageText", ""),
                lastMessageAt = obj.optLong("lastMessageAt", 0L),
                unreadCount = obj.optInt("unreadCount", 0),
                createdAt = obj.optLong("createdAt", 0L)
            )
        }
    }
}

data class ChatMessageModel(
    val id: String = "",
    val conversationId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val senderRole: String = "user",
    var text: String = "",
    var imageBase64: String = "",
    var isDeleted: Boolean = false,
    val deletedByUid: String = "",
    var canDelete: Boolean = false,
    val createdAt: Long = 0L
) {
    fun isFromAdmin(): Boolean = senderRole.equals("admin", ignoreCase = true)

    companion object {
        fun fromJson(obj: JSONObject?): ChatMessageModel {
            if (obj == null) return ChatMessageModel()
            return ChatMessageModel(
                id = obj.optString("id", ""),
                conversationId = obj.optString("conversationId", ""),
                senderUid = obj.optString("senderUid", ""),
                senderName = obj.optString("senderName", ""),
                senderRole = obj.optString("senderRole", "user"),
                text = obj.optString("text", ""),
                imageBase64 = obj.optString("imageBase64", ""),
                isDeleted = obj.optBoolean("isDeleted", false),
                deletedByUid = obj.optString("deletedByUid", ""),
                canDelete = obj.optBoolean("canDelete", false),
                createdAt = obj.optLong("createdAt", 0L)
            )
        }
    }
}
