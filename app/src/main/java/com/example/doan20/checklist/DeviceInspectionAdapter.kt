package com.example.doan20.checklist

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.ItemDeviceInspectionBinding
import com.example.doan20.model.DeviceModel

class DeviceInspectionAdapter(
    private var devices: List<DeviceModel>,
    private val onItemClick: (DeviceModel) -> Unit,
    private val onInspectClick: (DeviceModel) -> Unit,
    private val onScheduleClick: (DeviceModel) -> Unit
) : RecyclerView.Adapter<DeviceInspectionAdapter.InspectionViewHolder>() {

    inner class InspectionViewHolder(val binding: ItemDeviceInspectionBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): InspectionViewHolder {
        val binding = ItemDeviceInspectionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return InspectionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: InspectionViewHolder, position: Int) {
        val device = devices[position]
        with(holder.binding) {
            tvInspDeviceName.text = device.name
            val roomPrefix = if (device.roomName.isNotBlank()) "${device.roomName} · " else ""
            val ownerTag = if (device.isPersonal()) "Đồ cá nhân · " else ""
            tvInspDeviceMeta.text = "$roomPrefix$ownerTag${device.getCategoryDisplayName()} · ${device.getInspectionCycleLabel()}"

            tvInspNextDue.text = "Hạn KT: ${device.getNextCheckDisplay()}"
            tvInspLastCheck.text = "Gần nhất: ${device.getLastCheckedDisplay()}"

            if (device.lastCheckNote.isNotBlank()) {
                tvInspLastNote.visibility = View.VISIBLE
                val byPart = if (device.lastCheckedByName.isNotBlank()) " (${device.lastCheckedByName})" else ""
                tvInspLastNote.text = "Ghi chú KT$byPart: ${device.lastCheckNote}"
            } else {
                tvInspLastNote.visibility = View.GONE
            }

            tvInspStateBadge.text = device.getInspectionStatusLabel()
            when {
                device.isInspectionOverdue() -> {
                    tvInspStateBadge.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                    tvInspStateBadge.setTextColor(Color.parseColor("#DC2626"))
                }
                device.isInspectionDueSoon() -> {
                    tvInspStateBadge.setBackgroundResource(R.drawable.bg_badge_category)
                    tvInspStateBadge.setTextColor(Color.parseColor("#D97706"))
                }
                else -> {
                    tvInspStateBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
                    tvInspStateBadge.setTextColor(Color.parseColor("#16A34A"))
                }
            }

            root.setOnClickListener { onItemClick(device) }
            btnInspectNow.setOnClickListener { onInspectClick(device) }
            btnEditSchedule.setOnClickListener { onScheduleClick(device) }
        }
    }

    override fun getItemCount(): Int = devices.size

    fun updateData(newList: List<DeviceModel>) {
        devices = newList
        notifyDataSetChanged()
    }
}
