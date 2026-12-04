package com.example.doan20.admin

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.ItemAdminRoomBinding
import com.example.doan20.model.RoomModel

class AdminRoomAdapter(
    private var rooms: List<RoomModel>,
    private val onRoomClick: (RoomModel) -> Unit,
    private val onRoomPowerToggle: (RoomModel, Boolean) -> Unit
) : RecyclerView.Adapter<AdminRoomAdapter.RoomViewHolder>() {

    inner class RoomViewHolder(val binding: ItemAdminRoomBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RoomViewHolder {
        val binding = ItemAdminRoomBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return RoomViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RoomViewHolder, position: Int) {
        val room = rooms[position]
        with(holder.binding) {
            tvRoomName.text = room.roomName
            val initials = room.roomCode.take(3).ifBlank { "P${position + 1}" }
            tvRoomBadge.text = initials

            val floorPart = if (room.floor.isNotBlank()) "${room.floor} · " else ""
            val espPart = if (room.esp32Id.isNotBlank()) " · ESP32: ${room.esp32Id}" else ""
            tvRoomMeta.text = "${floorPart}${room.getFormattedPrice()} · Mã: ${room.roomCode}$espPart"

            val brokenText = if (room.brokenDevices > 0) " · ${room.brokenDevices} hỏng" else ""
            tvRoomStats.text =
                "${room.occupantCount}/${room.capacity} người · ${room.totalDevices} tài sản · ${room.onDevices} đang bật$brokenText"

            val smart = room.smartStatus
            if (smart != null) {
                tvRoomSmartBadge.visibility = View.VISIBLE
                if (smart.online) {
                    val presenceText = if (smart.presenceDetected) "Có người" else "Vắng người"
                    tvRoomSmartBadge.text = "● Smart Online · $presenceText · ${smart.mode} (${smart.brightness}%)"
                    tvRoomSmartBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
                    tvRoomSmartBadge.setTextColor(Color.parseColor("#16A34A"))
                } else {
                    tvRoomSmartBadge.text = "○ Smart ESP32 Offline"
                    tvRoomSmartBadge.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                    tvRoomSmartBadge.setTextColor(Color.parseColor("#DC2626"))
                }
            } else {
                tvRoomSmartBadge.visibility = View.GONE
            }

            when (room.status.trim().lowercase()) {
                "occupied" -> {
                    tvRoomStatusPill.text = "Đang ở"
                    tvRoomStatusPill.setBackgroundResource(R.drawable.bg_admin_badge_active)
                    tvRoomStatusPill.setTextColor(Color.parseColor("#16A34A"))
                }
                "maintenance" -> {
                    tvRoomStatusPill.text = "Bảo trì"
                    tvRoomStatusPill.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                    tvRoomStatusPill.setTextColor(Color.parseColor("#DC2626"))
                }
                else -> {
                    tvRoomStatusPill.text = "Phòng trống"
                    tvRoomStatusPill.setBackgroundResource(R.drawable.bg_badge_category)
                    tvRoomStatusPill.setTextColor(Color.parseColor("#64748B"))
                }
            }

            val canTogglePower = room.totalDevices > 0 || smart != null
            switchRoomPower.isEnabled = canTogglePower
            switchRoomPower.setOnCheckedChangeListener(null)
            switchRoomPower.isChecked = room.hasPowerOn()
            switchRoomPower.setOnCheckedChangeListener { _, isChecked ->
                onRoomPowerToggle(room, isChecked)
            }

            root.setOnClickListener { onRoomClick(room) }
        }
    }

    override fun getItemCount(): Int = rooms.size

    fun updateData(newList: List<RoomModel>) {
        rooms = newList
        notifyDataSetChanged()
    }
}
