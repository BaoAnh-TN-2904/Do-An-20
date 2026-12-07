package com.example.doan20.model

import com.example.doan20.utils.UiHelper
import org.json.JSONObject

data class InspectionSummary(
    val total: Int = 0,
    val overdueCount: Int = 0,
    val dueSoonCount: Int = 0,
    val okCount: Int = 0
) {
    companion object {
        fun fromJson(obj: JSONObject?): InspectionSummary {
            if (obj == null) return InspectionSummary()
            return InspectionSummary(
                total = obj.optInt("total", 0),
                overdueCount = obj.optInt("overdueCount", 0),
                dueSoonCount = obj.optInt("dueSoonCount", 0),
                okCount = obj.optInt("okCount", 0)
            )
        }
    }
}

data class DeviceInspectionModel(
    val id: String = "",
    val deviceId: String = "",
    val roomId: String = "",
    val checkedByUid: String = "",
    val checkedByName: String = "",
    val checkedByRole: String = "user",
    val resultStatus: String = "active",
    val note: String = "",
    val checkedAt: Long = 0L,
    val nextCheckAt: Long = 0L
) {
    fun isBrokenResult(): Boolean = resultStatus.equals("broken", ignoreCase = true)

    fun getCheckedAtDisplay(): String = UiHelper.parseDateToDisplay(checkedAt) ?: ""

    fun getNextCheckAtDisplay(): String = UiHelper.parseDateToDisplay(nextCheckAt) ?: ""

    companion object {
        fun fromJson(obj: JSONObject): DeviceInspectionModel {
            return DeviceInspectionModel(
                id = obj.optString("id", ""),
                deviceId = obj.optString("deviceId", ""),
                roomId = obj.optString("roomId", ""),
                checkedByUid = obj.optString("checkedByUid", ""),
                checkedByName = obj.optString("checkedByName", ""),
                checkedByRole = obj.optString("checkedByRole", "user"),
                resultStatus = obj.optString("resultStatus", "active"),
                note = obj.optString("note", ""),
                checkedAt = obj.optLong("checkedAt", 0L),
                nextCheckAt = obj.optLong("nextCheckAt", 0L)
            )
        }
    }
}
