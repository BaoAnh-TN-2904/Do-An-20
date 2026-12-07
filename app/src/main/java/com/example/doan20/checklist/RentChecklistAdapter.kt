package com.example.doan20.checklist

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.ItemRentChecklistBinding
import com.example.doan20.model.RentChecklistModel

class RentChecklistAdapter(
    private var items: List<RentChecklistModel>,
    private val isAdmin: Boolean,
    private val onTogglePaid: ((RentChecklistModel, Boolean) -> Unit)? = null,
    private val onEditClick: ((RentChecklistModel) -> Unit)? = null,
    private val onRemindClick: ((RentChecklistModel) -> Unit)? = null
) : RecyclerView.Adapter<RentChecklistAdapter.RentViewHolder>() {

    inner class RentViewHolder(val binding: ItemRentChecklistBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RentViewHolder {
        val binding = ItemRentChecklistBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return RentViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RentViewHolder, position: Int) {
        val item = items[position]
        with(holder.binding) {
            if (isAdmin) {
                val floorPart = if (item.floor.isNotBlank()) " · ${item.floor}" else ""
                tvRentItemTitle.text = "${item.roomName}$floorPart"
                tvRentOccupants.text = if (item.occupantNames.isNotBlank()) {
                    "Khách thuê: ${item.occupantNames}"
                } else {
                    "Chưa có người thuê"
                }
            } else {
                tvRentItemTitle.text = "${item.getMonthDisplay()} · ${item.roomName}"
                tvRentOccupants.text = if (item.isPaid && item.getPaidDateDisplay().isNotBlank()) {
                    "Đã thanh toán ngày ${item.getPaidDateDisplay()}"
                } else {
                    "Chỉ xem — Liên hệ chủ nhà khi cần cập nhật"
                }
            }

            tvRentAmount.text = item.getFormattedAmount()
            tvRentDueDate.text = if (item.isPaid && item.getPaidDateDisplay().isNotBlank()) {
                "Đã đóng: ${item.getPaidDateDisplay()}"
            } else {
                "Hạn: ${item.getDueDateDisplay()}"
            }

            if (item.note.isNotBlank()) {
                tvRentNote.visibility = View.VISIBLE
                tvRentNote.text = "Ghi chú: ${item.note}"
            } else {
                tvRentNote.visibility = View.GONE
            }

            tvRentStatusBadge.text = item.getStatusLabel()
            when {
                item.isPaid -> {
                    tvRentStatusBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
                    tvRentStatusBadge.setTextColor(Color.parseColor("#16A34A"))
                }
                item.isOverdue -> {
                    tvRentStatusBadge.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                    tvRentStatusBadge.setTextColor(Color.parseColor("#DC2626"))
                }
                item.isDueSoon -> {
                    tvRentStatusBadge.setBackgroundResource(R.drawable.bg_badge_category)
                    tvRentStatusBadge.setTextColor(Color.parseColor("#D97706"))
                }
                else -> {
                    tvRentStatusBadge.setBackgroundResource(R.drawable.bg_badge_category)
                    tvRentStatusBadge.setTextColor(Color.parseColor("#2563EB"))
                }
            }

            cbRentPaid.setOnCheckedChangeListener(null)
            cbRentPaid.isChecked = item.isPaid
            cbRentPaid.isEnabled = isAdmin
            if (isAdmin) {
                cbRentPaid.setOnCheckedChangeListener { _, isChecked ->
                    onTogglePaid?.invoke(item, isChecked)
                }
                layoutAdminRentActions.visibility = View.VISIBLE
                btnEditRentItem.setOnClickListener { onEditClick?.invoke(item) }
                btnRemindRentItem.setOnClickListener { onRemindClick?.invoke(item) }
            } else {
                layoutAdminRentActions.visibility = View.GONE
            }
        }
    }

    override fun getItemCount(): Int = items.size

    fun updateData(newList: List<RentChecklistModel>) {
        items = newList
        notifyDataSetChanged()
    }
}
