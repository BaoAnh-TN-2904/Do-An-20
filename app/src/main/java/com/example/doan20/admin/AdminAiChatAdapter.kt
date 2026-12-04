package com.example.doan20.admin

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.ItemAdminAiMessageBinding
import com.example.doan20.network.ApiClient.AiChatMessage
import com.example.doan20.utils.UiHelper

class AdminAiChatAdapter(
    private val messages: List<AiChatMessage>,
    private val onConfirmDeviceAction: (position: Int, message: AiChatMessage) -> Unit,
    private val onOpenDeviceForm: (position: Int, message: AiChatMessage) -> Unit,
    private val onSendNotification: (position: Int, message: AiChatMessage) -> Unit,
    private val onEditNotification: (position: Int, message: AiChatMessage) -> Unit,
    private val onCopyNotification: (message: AiChatMessage) -> Unit
) : RecyclerView.Adapter<AdminAiChatAdapter.MessageViewHolder>() {

    inner class MessageViewHolder(val binding: ItemAdminAiMessageBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemAdminAiMessageBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return MessageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        val msg = messages[position]
        val context = holder.binding.root.context

        with(holder.binding) {
            if (msg.role == "user") {
                layoutUserBubble.visibility = View.VISIBLE
                layoutAssistantBubble.visibility = View.GONE
                tvUserMessage.text = msg.text
                return
            }

            layoutUserBubble.visibility = View.GONE
            layoutAssistantBubble.visibility = View.VISIBLE
            tvAssistantMessage.text = msg.text

            if (msg.modelTag.isNotBlank()) {
                tvAssistantModelTag.visibility = View.VISIBLE
                tvAssistantModelTag.text = msg.modelTag
            } else {
                tvAssistantModelTag.visibility = View.GONE
            }

            val action = msg.proposedAction
            if (action == null) {
                cardProposedNotification.visibility = View.GONE
                cardProposedDevice.visibility = View.GONE
                return
            }

            if (action.type == "SEND_NOTIFICATION" && action.notification != null) {
                cardProposedDevice.visibility = View.GONE
                cardProposedNotification.visibility = View.VISIBLE
                val notif = action.notification!!

                val catLabel = when (notif.category.lowercase()) {
                    "rent" -> "Tiền phòng / Hóa đơn"
                    "maintenance" -> "Bảo trì / Sửa chữa"
                    else -> "Thông báo chung"
                }
                tvNotifProposalBadge.text = "Đề xuất gửi thông báo · $catLabel"
                tvNotifProposalTarget.text = "Người nhận: ${notif.targetLabel.ifBlank { "Toàn khu trọ" }}"
                tvNotifProposalTitle.text = notif.title
                tvNotifProposalBody.text = notif.message

                when {
                    msg.isCompleted -> {
                        btnSendProposedNotif.isEnabled = false
                        btnSendProposedNotif.text = "✓ Đã gửi"
                        btnEditProposedNotif.visibility = View.GONE
                    }
                    msg.isSaving -> {
                        btnSendProposedNotif.isEnabled = false
                        btnSendProposedNotif.text = "Đang gửi..."
                        btnEditProposedNotif.isEnabled = false
                        btnEditProposedNotif.visibility = View.VISIBLE
                    }
                    else -> {
                        btnSendProposedNotif.isEnabled = true
                        btnSendProposedNotif.text = "Gửi trong app"
                        btnEditProposedNotif.isEnabled = true
                        btnEditProposedNotif.visibility = View.VISIBLE
                    }
                }

                btnSendProposedNotif.setOnClickListener {
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) onSendNotification(pos, msg)
                }
                btnEditProposedNotif.setOnClickListener {
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) onEditNotification(pos, msg)
                }
                btnCopyProposedNotif.setOnClickListener {
                    onCopyNotification(msg)
                }
                return
            }

            // Device proposal card (CREATE / UPDATE / DELETE room asset)
            cardProposedNotification.visibility = View.GONE
            cardProposedDevice.visibility = View.VISIBLE

            val proposed = action.device
            val isDelete = action.type == "DELETE_DEVICE"
            val isUpdate = action.type == "UPDATE_DEVICE"

            if (isDelete) {
                cardProposedDevice.setCardBackgroundColor(ContextCompat.getColor(context, R.color.status_broken_bg))
                cardProposedDevice.strokeColor = ContextCompat.getColor(context, R.color.status_broken_border)
                tvProposedTitle.setTextColor(ContextCompat.getColor(context, R.color.status_broken))
                tvProposedTitle.text = "Đề xuất xóa tài sản phòng"
                btnConfirmProposed.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.danger_red)
                )
            } else {
                cardProposedDevice.setCardBackgroundColor(ContextCompat.getColor(context, R.color.primary_blue_container))
                cardProposedDevice.strokeColor = ContextCompat.getColor(context, R.color.primary_blue_light)
                tvProposedTitle.setTextColor(ContextCompat.getColor(context, R.color.primary_blue))
                tvProposedTitle.text = if (isUpdate) "Đề xuất sửa tài sản phòng" else "Đề xuất thêm tài sản phòng"
                btnConfirmProposed.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(context, R.color.primary_blue)
                )
            }

            tvProposedRoom.text = if (action.roomName.isNotBlank()) {
                "Phòng: ${action.roomName}"
            } else {
                "Phòng: Chưa chọn (sẽ hỏi khi lưu)"
            }

            tvProposedName.text = if (isUpdate && action.previousName.isNotBlank() && action.previousName != proposed.name) {
                "${action.previousName} → ${proposed.name}"
            } else {
                proposed.name
            }

            val priceLong = proposed.purchasePrice.replace("[^0-9]".toRegex(), "").toLongOrNull() ?: 0L
            val priceLabel = if (priceLong > 0L) "${UiHelper.formatNumber(priceLong)}đ" else "0đ"
            val gpioPart = if (proposed.gpioPin > 0L) " · GPIO ${proposed.gpioPin}" else ""
            val statusPart = if (proposed.status == "broken") " · Hỏng" else " · Hoạt động"
            tvProposedMeta.text = "${proposed.categoryDisplay} · $priceLabel$gpioPart$statusPart"

            if (proposed.note.isNotBlank()) {
                tvProposedNote.visibility = View.VISIBLE
                tvProposedNote.text = "Ghi chú: ${proposed.note}"
            } else {
                tvProposedNote.visibility = View.GONE
            }

            val canOpenEditForm = when {
                isDelete -> false
                msg.isCompleted -> msg.savedDeviceId.isNotBlank()
                else -> true
            }

            when {
                msg.isCompleted -> {
                    btnConfirmProposed.isEnabled = false
                    btnConfirmProposed.text = when {
                        isDelete -> "✓ Đã xóa"
                        isUpdate -> "✓ Đã cập nhật"
                        else -> "✓ Đã thêm"
                    }
                    if (canOpenEditForm) {
                        btnEditProposed.visibility = View.VISIBLE
                        btnEditProposed.isEnabled = true
                        btnEditProposed.text = "Sửa lại"
                    } else {
                        btnEditProposed.visibility = View.GONE
                    }
                }
                msg.isSaving -> {
                    btnConfirmProposed.isEnabled = false
                    btnConfirmProposed.text = if (isDelete) "Đang xóa..." else "Đang lưu..."
                    btnEditProposed.isEnabled = false
                    btnEditProposed.visibility = if (canOpenEditForm) View.VISIBLE else View.GONE
                }
                else -> {
                    btnConfirmProposed.isEnabled = true
                    btnConfirmProposed.text = when {
                        isDelete -> "Xóa tài sản"
                        isUpdate -> "✓ Xác nhận sửa"
                        else -> "✓ Xác nhận thêm"
                    }
                    btnEditProposed.isEnabled = true
                    btnEditProposed.visibility = if (canOpenEditForm) View.VISIBLE else View.GONE
                    btnEditProposed.text = "Mở form sửa"
                }
            }

            btnConfirmProposed.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onConfirmDeviceAction(pos, msg)
            }
            btnEditProposed.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onOpenDeviceForm(pos, msg)
            }
        }
    }

    override fun getItemCount(): Int = messages.size
}
