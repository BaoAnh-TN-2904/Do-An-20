package com.example.doan20.model

import org.json.JSONObject

data class UserModel(
    val uid: String = "",
    val fullName: String = "",
    val email: String = "",
    val phone: String = "",
    val role: String = "user", // Chỉ có 2 role: "admin" (Chủ nhà) | "user" (Người thuê)
    val roomId: String = "",
    val roomName: String = "",
    var userCode: String = "",
    var esp32Id: String = "",
    val moveInDate: Long = 0L,
    var deviceCount: Int = 0,
    val createdAt: Long = 0L
) {
    fun isAdmin(): Boolean = role.trim().equals("admin", ignoreCase = true)

    fun isUser(): Boolean = !isAdmin()

    fun hasRoom(): Boolean = roomId.isNotBlank()

    fun getInitials(): String {
        val parts = fullName.trim().split("\\s+".toRegex()).filter { it.isNotBlank() }
        return when {
            parts.isEmpty() -> "ND"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> {
                val firstChar = parts.first().firstOrNull()?.uppercase() ?: "N"
                val lastChar = parts.last().firstOrNull()?.uppercase() ?: "D"
                "$firstChar$lastChar"
            }
        }
    }

    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("uid", uid)
            put("fullName", fullName)
            put("email", email)
            put("phone", phone)
            put("role", if (isAdmin()) "admin" else "user")
            put("roomId", roomId)
            put("roomName", roomName)
            put("userCode", userCode)
            put("esp32Id", esp32Id)
            put("moveInDate", moveInDate)
            put("createdAt", createdAt)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject?): UserModel {
            if (obj == null) return UserModel()
            val rawRole = obj.optString("role", "user").trim().lowercase()
            val normalizedRole = if (rawRole == "admin") "admin" else "user"
            return UserModel(
                uid = obj.optString("uid", ""),
                fullName = obj.optString("fullName", ""),
                email = obj.optString("email", ""),
                phone = obj.optString("phone", ""),
                role = normalizedRole,
                roomId = obj.optString("roomId", ""),
                roomName = obj.optString("roomName", ""),
                userCode = obj.optString("userCode", ""),
                esp32Id = obj.optString("esp32Id", ""),
                moveInDate = obj.optLong("moveInDate", 0L),
                createdAt = obj.optLong("createdAt", 0L)
            )
        }
    }
}
