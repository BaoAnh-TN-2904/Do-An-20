package com.example.doan20.model

import com.example.doan20.utils.UiHelper
import org.json.JSONObject

data class DeviceModel(
    var id: String = "",
    val devicedId: String = "",
    val roomId: String = "",
    val userId: String = "",
    val ownerType: String = "personal", // "room" (Tài sản chung của phòng) | "personal" (Đồ cá nhân)
    val name: String = "",
    val category: String = "other",
    val gpioPin: Long = 0L,
    val imageBase64: String = "",
    val note: String = "",
    val purchaseDate: String = "",
    val purchasePrice: String = "0",
    var status: String = "active", // "active" (Hoạt động), "broken" (Hỏng)
    val createdAt: String = "",
    var isOn: Boolean = false,
    var provisionStatus: String = "NONE", // "NONE", "PENDING", "READY", "FAILED"
    var provisionMessage: String = ""
) {
    fun isRoomAsset(): Boolean = ownerType.trim().equals("room", ignoreCase = true)

    fun isPersonal(): Boolean = !isRoomAsset()

    fun isProvisionFailed(): Boolean {
        return provisionStatus.equals("FAILED", ignoreCase = true)
    }

    fun isElectronic(): Boolean {
        val key = category.trim().lowercase()
        return key == "electronics" || key == "electronic" || key == "điện tử"
    }

    fun isBroken(): Boolean {
        val s = status.trim().lowercase()
        return s == "broken" || s == "hỏng" || s == "hong"
    }

    fun isActive(): Boolean {
        return !isBroken()
    }

    fun getCategoryDisplayName(): String {
        return when (category.trim().lowercase()) {
            "electronics", "electronic", "điện tử" -> "Điện tử"
            "furniture", "nội thất" -> "Nội thất"
            "personal_items", "đồ dùng cá nhân" -> "Đồ dùng cá nhân"
            "other", "khác" -> "Khác"
            "lighting" -> "Thiết bị chiếu sáng"
            "climate" -> "Điều hòa & Làm mát"
            "security" -> "Thiết bị an ninh"
            "appliance" -> "Thiết bị gia dụng"
            else -> category.ifBlank { "Khác" }
        }
    }

    fun getOwnerTypeDisplay(): String {
        return if (isRoomAsset()) "Tài sản phòng" else "Đồ cá nhân"
    }

    fun getPriceLong(): Long {
        return purchasePrice.replace("[^0-9]".toRegex(), "").toLongOrNull() ?: 0L
    }

    fun getFormattedPrice(): String {
        val priceLong = getPriceLong()
        return if (priceLong > 0L) "${UiHelper.formatNumber(priceLong)}đ" else "Chưa cập nhật"
    }

    fun getFormattedDate(): String {
        return UiHelper.parseDateToDisplay(purchaseDate) ?: "Chưa cập nhật"
    }

    fun toJson(): JSONObject {
        return JSONObject().apply {
            if (id.isNotBlank()) put("id", id)
            put("devicedId", devicedId.ifBlank { id })
            put("roomId", roomId)
            put("userId", userId)
            put("ownerType", if (isRoomAsset()) "room" else "personal")
            put("name", name)
            put("category", toApiCategory(category))
            put("gpioPin", gpioPin)
            put("imageBase64", imageBase64)
            put("note", note)
            put("purchaseDate", purchaseDate)
            put("purchasePrice", purchasePrice)
            put("status", status)
            put("isOn", isOn)
            put("provisionStatus", provisionStatus)
            put("provisionMessage", provisionMessage)
            put("createdAt", createdAt.ifBlank { System.currentTimeMillis().toString() })
        }
    }

    companion object {
        fun toApiCategory(displayOrKey: String): String {
            return when (displayOrKey.trim().lowercase()) {
                "điện tử", "electronics", "electronic" -> "electronics"
                "nội thất", "furniture" -> "furniture"
                "đồ dùng cá nhân", "personal_items" -> "personal_items"
                "khác", "other" -> "other"
                else -> displayOrKey.ifBlank { "other" }
            }
        }

        fun fromJson(obj: JSONObject): DeviceModel {
            val id = obj.optString("id", "")
            val rawImage = obj.optString("imageBase64", "")
            val cleanImage = if (rawImage.trim().startsWith("http", ignoreCase = true)) "" else rawImage

            return DeviceModel(
                id = id,
                devicedId = obj.optString("devicedId", id).ifBlank { id },
                roomId = obj.optString("roomId", ""),
                userId = obj.optString("userId", ""),
                ownerType = obj.optString("ownerType", "personal").ifBlank { "personal" },
                name = obj.optString("name", ""),
                category = obj.optString("category", "other"),
                gpioPin = obj.optLong("gpioPin", 0L),
                imageBase64 = cleanImage,
                note = obj.optString("note", ""),
                purchaseDate = obj.optString("purchaseDate", ""),
                purchasePrice = obj.optString("purchasePrice", "0"),
                status = obj.optString("status", "active"),
                createdAt = obj.optString("createdAt", ""),
                isOn = obj.optBoolean("isOn", false),
                provisionStatus = obj.optString("provisionStatus", "NONE"),
                provisionMessage = obj.optString("provisionMessage", "")
            )
        }
    }
}
