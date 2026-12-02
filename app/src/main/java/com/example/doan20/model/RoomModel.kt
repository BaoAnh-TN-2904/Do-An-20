package com.example.doan20.model

import com.example.doan20.utils.UiHelper
import org.json.JSONObject

data class RoomModel(
    val id: String = "",
    val roomName: String = "",
    val roomCode: String = "",
    val floor: String = "",
    val price: Long = 0L,
    val capacity: Int = 2,
    val status: String = "empty", // "empty" | "occupied" | "maintenance"
    val esp32Id: String = "",
    val occupantCount: Int = 0,
    val totalDevices: Int = 0,
    val activeDevices: Int = 0,
    val brokenDevices: Int = 0,
    val onDevices: Int = 0,
    val occupants: List<UserModel> = emptyList(),
    val createdAt: Long = 0L
) {
    fun getStatusDisplay(): String {
        return when (status.trim().lowercase()) {
            "occupied" -> "Đang ở"
            "maintenance" -> "Bảo trì"
            else -> "Phòng trống"
        }
    }

    fun getFormattedPrice(): String {
        return if (price > 0L) "${UiHelper.formatNumber(price)}đ/tháng" else "Chưa đặt giá"
    }

    fun isEmptyRoom(): Boolean = status.equals("empty", ignoreCase = true) || occupantCount == 0

    fun hasBrokenDevice(): Boolean = brokenDevices > 0

    fun hasPowerOn(): Boolean = onDevices > 0

    companion object {
        fun fromJson(obj: JSONObject?): RoomModel {
            if (obj == null) return RoomModel()
            val occupantsArr = obj.optJSONArray("occupants")
            val occupantsList = mutableListOf<UserModel>()
            if (occupantsArr != null) {
                for (i in 0 until occupantsArr.length()) {
                    occupantsArr.optJSONObject(i)?.let {
                        occupantsList.add(UserModel.fromJson(it))
                    }
                }
            }
            return RoomModel(
                id = obj.optString("id", ""),
                roomName = obj.optString("roomName", ""),
                roomCode = obj.optString("roomCode", ""),
                floor = obj.optString("floor", ""),
                price = obj.optLong("price", 0L),
                capacity = obj.optInt("capacity", 2),
                status = obj.optString("status", "empty"),
                esp32Id = obj.optString("esp32Id", ""),
                occupantCount = obj.optInt("occupantCount", occupantsList.size),
                totalDevices = obj.optInt("totalDevices", 0),
                activeDevices = obj.optInt("activeDevices", 0),
                brokenDevices = obj.optInt("brokenDevices", 0),
                onDevices = obj.optInt("onDevices", 0),
                occupants = occupantsList,
                createdAt = obj.optLong("createdAt", 0L)
            )
        }
    }
}
