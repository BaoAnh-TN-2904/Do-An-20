package com.example.doan20.model

import com.example.doan20.utils.UiHelper
import org.json.JSONObject

data class SmartRoomStatus(
    val esp32Id: String = "",
    val online: Boolean = false,
    val mode: String = "Manual",
    val brightness: Int = 0,
    val targetLightPercent: Int = 50,
    val noPresenceOffSeconds: Int = 10,
    val noPresenceOffEnabled: Boolean = true,
    val nightAutoEnabled: Boolean = false,
    val webControlActive: Boolean = false,
    val ldrInDoor: Int = 0,
    val ldrOutDoor: Int = 0,
    val ldrInDoorPercent: Int = 0,
    val ldrOutDoorPercent: Int = 0,
    val presenceDetected: Boolean = false,
    val presenceSeconds: Int = 0,
    val movingTargetDetected: Boolean = false,
    val movingTargetSeconds: Int = 0
) {
    companion object {
        fun fromJson(obj: JSONObject?): SmartRoomStatus? {
            if (obj == null) return null
            return SmartRoomStatus(
                esp32Id = obj.optString("esp32Id", ""),
                online = obj.optBoolean("online", false),
                mode = obj.optString("mode", "Manual"),
                brightness = obj.optInt("brightness", 0),
                targetLightPercent = obj.optInt("targetLightPercent", 50),
                noPresenceOffSeconds = obj.optInt("noPresenceOffSeconds", 10),
                noPresenceOffEnabled = obj.optBoolean("noPresenceOffEnabled", true),
                nightAutoEnabled = obj.optBoolean("nightAutoEnabled", false),
                webControlActive = obj.optBoolean("webControlActive", false),
                ldrInDoor = obj.optInt("ldrInDoor", 0),
                ldrOutDoor = obj.optInt("ldrOutDoor", 0),
                ldrInDoorPercent = obj.optInt("ldrInDoorPercent", 0),
                ldrOutDoorPercent = obj.optInt("ldrOutDoorPercent", 0),
                presenceDetected = obj.optBoolean("presenceDetected", false),
                presenceSeconds = obj.optInt("presenceSeconds", 0),
                movingTargetDetected = obj.optBoolean("movingTargetDetected", false),
                movingTargetSeconds = obj.optInt("movingTargetSeconds", 0)
            )
        }
    }
}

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
    val smartStatus: SmartRoomStatus? = null,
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

    fun hasPowerOn(): Boolean = onDevices > 0 || (smartStatus?.online == true && smartStatus.brightness > 0)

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
                smartStatus = SmartRoomStatus.fromJson(obj.optJSONObject("smartStatus")),
                createdAt = obj.optLong("createdAt", 0L)
            )
        }
    }
}
