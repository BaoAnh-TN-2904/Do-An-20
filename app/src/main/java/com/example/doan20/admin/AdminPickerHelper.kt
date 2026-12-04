package com.example.doan20.admin

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.BottomSheetPickerBinding
import com.example.doan20.databinding.ItemPickerRoomBinding
import com.example.doan20.databinding.ItemPickerTenantBinding
import com.example.doan20.model.RoomModel
import com.example.doan20.model.UserModel
import com.google.android.material.bottomsheet.BottomSheetDialog

object AdminPickerHelper {

    fun showTenantPickerSheet(
        context: Context,
        title: String,
        subtitle: String,
        tenants: List<UserModel>,
        actionLabel: String = "Xếp phòng",
        onSelected: (UserModel) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val binding = BottomSheetPickerBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        binding.tvPickerTitle.text = title
        binding.tvPickerSubtitle.text = subtitle
        binding.btnClosePicker.setOnClickListener { dialog.dismiss() }
        binding.layoutPickerSearch.visibility = if (tenants.size > 3) View.VISIBLE else View.GONE

        var filtered = tenants.toList()
        lateinit var adapter: TenantPickerAdapter

        adapter = TenantPickerAdapter(filtered, actionLabel) { user ->
            dialog.dismiss()
            onSelected(user)
        }

        binding.rvPickerItems.layoutManager = LinearLayoutManager(context)
        binding.rvPickerItems.adapter = adapter

        binding.etPickerSearch.doAfterTextChanged { text ->
            val q = text?.toString()?.trim()?.lowercase().orEmpty()
            filtered = if (q.isBlank()) {
                tenants
            } else {
                tenants.filter {
                    it.fullName.lowercase().contains(q) ||
                        it.email.lowercase().contains(q) ||
                        it.phone.lowercase().contains(q) ||
                        it.roomName.lowercase().contains(q)
                }
            }
            adapter.update(filtered)
            binding.tvPickerEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            binding.rvPickerItems.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        }

        dialog.show()
    }

    fun showRoomPickerSheet(
        context: Context,
        title: String,
        subtitle: String,
        rooms: List<RoomModel>,
        onSelected: (RoomModel) -> Unit
    ) {
        val dialog = BottomSheetDialog(context)
        val binding = BottomSheetPickerBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)

        binding.tvPickerTitle.text = title
        binding.tvPickerSubtitle.text = subtitle
        binding.btnClosePicker.setOnClickListener { dialog.dismiss() }
        binding.layoutPickerSearch.visibility = if (rooms.size > 3) View.VISIBLE else View.GONE

        var filtered = rooms.toList()
        lateinit var adapter: RoomPickerAdapter

        adapter = RoomPickerAdapter(filtered) { room ->
            dialog.dismiss()
            onSelected(room)
        }

        binding.rvPickerItems.layoutManager = LinearLayoutManager(context)
        binding.rvPickerItems.adapter = adapter

        binding.etPickerSearch.doAfterTextChanged { text ->
            val q = text?.toString()?.trim()?.lowercase().orEmpty()
            filtered = if (q.isBlank()) {
                rooms
            } else {
                rooms.filter {
                    it.roomName.lowercase().contains(q) ||
                        it.roomCode.lowercase().contains(q) ||
                        it.floor.lowercase().contains(q)
                }
            }
            adapter.update(filtered)
            binding.tvPickerEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            binding.rvPickerItems.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        }

        dialog.show()
    }

    private class TenantPickerAdapter(
        private var items: List<UserModel>,
        private val actionLabel: String,
        private val onPick: (UserModel) -> Unit
    ) : RecyclerView.Adapter<TenantPickerAdapter.VH>() {

        inner class VH(val binding: ItemPickerTenantBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemPickerTenantBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val user = items[position]
            with(holder.binding) {
                tvTenantAvatar.text = user.getInitials()
                tvTenantName.text = user.fullName
                if (user.userCode.isNotBlank()) {
                    tvTenantCode.visibility = View.VISIBLE
                    tvTenantCode.text = user.userCode
                } else {
                    tvTenantCode.visibility = View.GONE
                }

                val phonePart = if (user.phone.isNotBlank()) " · ${user.phone}" else ""
                tvTenantEmail.text = "${user.email}$phonePart"

                if (user.roomName.isNotBlank()) {
                    tvTenantStatusBadge.text = "Đang ở: ${user.roomName}"
                    tvTenantStatusBadge.setBackgroundResource(R.drawable.bg_badge_category)
                    tvTenantStatusBadge.setTextColor(Color.parseColor("#2563EB"))
                } else {
                    tvTenantStatusBadge.text = "Chờ xếp phòng"
                    tvTenantStatusBadge.setBackgroundColor(Color.parseColor("#FEF3C7"))
                    tvTenantStatusBadge.setTextColor(Color.parseColor("#92400E"))
                }

                tvTenantPickAction.text = actionLabel
                root.setOnClickListener { onPick(user) }
            }
        }

        override fun getItemCount(): Int = items.size

        fun update(newList: List<UserModel>) {
            items = newList
            notifyDataSetChanged()
        }
    }

    private class RoomPickerAdapter(
        private var items: List<RoomModel>,
        private val onPick: (RoomModel) -> Unit
    ) : RecyclerView.Adapter<RoomPickerAdapter.VH>() {

        inner class VH(val binding: ItemPickerRoomBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemPickerRoomBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val room = items[position]
            with(holder.binding) {
                tvRoomPickerCode.text = room.roomCode.take(4).ifBlank { "P" }
                tvRoomPickerName.text = room.roomName

                val floorPart = if (room.floor.isNotBlank()) "${room.floor} · " else ""
                val espPart = if (room.esp32Id.isNotBlank()) " · ESP32: ${room.esp32Id}" else ""
                tvRoomPickerMeta.text = "$floorPart${room.getFormattedPrice()}$espPart"

                val isFull = room.occupantCount >= room.capacity
                tvRoomPickerCapacity.text = "${room.occupantCount}/${room.capacity} người"
                if (isFull) {
                    tvRoomPickerCapacity.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                    tvRoomPickerCapacity.setTextColor(Color.parseColor("#DC2626"))
                } else {
                    tvRoomPickerCapacity.setBackgroundResource(R.drawable.bg_admin_badge_active)
                    tvRoomPickerCapacity.setTextColor(Color.parseColor("#16A34A"))
                }

                root.setOnClickListener { onPick(room) }
            }
        }

        override fun getItemCount(): Int = items.size

        fun update(newList: List<RoomModel>) {
            items = newList
            notifyDataSetChanged()
        }
    }
}
