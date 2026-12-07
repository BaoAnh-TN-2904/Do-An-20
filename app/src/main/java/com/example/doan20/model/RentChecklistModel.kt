package com.example.doan20.model

import com.example.doan20.utils.UiHelper
import org.json.JSONObject

data class RentSummary(
    val totalRooms: Int = 0,
    val paidCount: Int = 0,
    val unpaidCount: Int = 0,
    val overdueCount: Int = 0,
    val totalAmount: Long = 0L,
    val paidAmount: Long = 0L
) {
    companion object {
        fun fromJson(obj: JSONObject?): RentSummary {
            if (obj == null) return RentSummary()
            return RentSummary(
                totalRooms = obj.optInt("totalRooms", 0),
                paidCount = obj.optInt("paidCount", 0),
                unpaidCount = obj.optInt("unpaidCount", 0),
                overdueCount = obj.optInt("overdueCount", 0),
                totalAmount = obj.optLong("totalAmount", 0L),
                paidAmount = obj.optLong("paidAmount", 0L)
            )
        }
    }
}

data class RentChecklistModel(
    val id: String = "",
    val roomId: String = "",
    val roomName: String = "",
    val roomCode: String = "",
    val floor: String = "",
    val occupantNames: String = "",
    val monthKey: String = "",
    val amount: Long = 0L,
    val dueDate: Long = 0L,
    val isPaid: Boolean = false,
    val paidAt: Long = 0L,
    val note: String = "",
    val isOverdue: Boolean = false,
    val isDueSoon: Boolean = false
) {
    fun getFormattedAmount(): String {
        return "${UiHelper.formatNumber(amount)}đ"
    }

    fun getMonthDisplay(): String {
        val parts = monthKey.split("-")
        return if (parts.size == 2) "Tháng ${parts[1]}/${parts[0]}" else monthKey
    }

    fun getDueDateDisplay(): String {
        return UiHelper.parseDateToDisplay(dueDate) ?: "Chưa đặt"
    }

    fun getPaidDateDisplay(): String {
        return if (paidAt > 0L) UiHelper.parseDateToDisplay(paidAt) ?: "" else ""
    }

    fun getStatusLabel(): String {
        return when {
            isPaid -> "Đã đóng"
            isOverdue -> "Quá hạn"
            isDueSoon -> "Sắp đến hạn"
            else -> "Chưa đóng"
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): RentChecklistModel {
            return RentChecklistModel(
                id = obj.optString("id", ""),
                roomId = obj.optString("roomId", ""),
                roomName = obj.optString("roomName", ""),
                roomCode = obj.optString("roomCode", ""),
                floor = obj.optString("floor", ""),
                occupantNames = obj.optString("occupantNames", ""),
                monthKey = obj.optString("monthKey", ""),
                amount = obj.optLong("amount", 0L),
                dueDate = obj.optLong("dueDate", 0L),
                isPaid = obj.optBoolean("isPaid", false),
                paidAt = obj.optLong("paidAt", 0L),
                note = obj.optString("note", ""),
                isOverdue = obj.optBoolean("isOverdue", false),
                isDueSoon = obj.optBoolean("isDueSoon", false)
            )
        }
    }
}
