package com.example.doan20.user

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.ItemAiMessageBinding
import com.example.doan20.network.ApiClient.AiChatMessage
import com.example.doan20.utils.UiHelper

class AiChatAdapter(
    private val messages: List<AiChatMessage>,
    private val onConfirmAction: (position: Int, message: AiChatMessage) -> Unit,
    private val onOpenEditForm: (position: Int, message: AiChatMessage) -> Unit
) : RecyclerView.Adapter<AiChatAdapter.MessageViewHolder>() {

    inner class MessageViewHolder(val binding: ItemAiMessageBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemAiMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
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
            } else {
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
                if (action != null) {
                    val proposed = action.device
                    val isDelete = action.type == "DELETE_DEVICE"
                    val isUpdate = action.type == "UPDATE_DEVICE"
                    val isStatusOnly = action.type == "UPDATE_STATUS"

                    cardProposedDevice.visibility = View.VISIBLE

                    if (isDelete) {
                        cardProposedDevice.setCardBackgroundColor(ContextCompat.getColor(context, R.color.status_broken_bg))
                        cardProposedDevice.strokeColor = ContextCompat.getColor(context, R.color.status_broken_border)
                        tvProposedTitle.setTextColor(ContextCompat.getColor(context, R.color.status_broken))
                        tvProposedTitle.text = "Đề xuất xóa vật dụng"
                        btnConfirmProposed.backgroundTintList = ColorStateList.valueOf(
                            ContextCompat.getColor(context, R.color.danger_red)
                        )
                    } else {
                        cardProposedDevice.setCardBackgroundColor(ContextCompat.getColor(context, R.color.primary_blue_container))
                        cardProposedDevice.strokeColor = ContextCompat.getColor(context, R.color.primary_blue_light)
                        tvProposedTitle.setTextColor(ContextCompat.getColor(context, R.color.primary_blue))
                        tvProposedTitle.text = when {
                            isUpdate -> "Đề xuất chỉnh sửa vật dụng"
                            isStatusOnly -> "Đề xuất báo trạng thái tài sản phòng"
                            else -> "Đề xuất thêm vật dụng"
                        }
                        btnConfirmProposed.backgroundTintList = ColorStateList.valueOf(
                            ContextCompat.getColor(context, R.color.primary_blue)
                        )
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
                        isDelete || isStatusOnly -> false
                        msg.isCompleted -> msg.savedDeviceId.isNotBlank()
                        else -> true
                    }

                    when {
                        msg.isCompleted -> {
                            btnConfirmProposed.isEnabled = false
                            btnConfirmProposed.text = when {
                                isDelete -> "✓ Đã xóa"
                                isUpdate || isStatusOnly -> "✓ Đã cập nhật"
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
                                isDelete -> "Xóa vật dụng"
                                isUpdate -> "✓ Xác nhận sửa"
                                isStatusOnly -> "✓ Xác nhận báo"
                                else -> "✓ Xác nhận thêm"
                            }
                            btnEditProposed.isEnabled = true
                            btnEditProposed.visibility = if (canOpenEditForm) View.VISIBLE else View.GONE
                            btnEditProposed.text = "Mở form sửa"
                        }
                    }

                    btnConfirmProposed.setOnClickListener {
                        val pos = holder.bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION) {
                            onConfirmAction(pos, msg)
                        }
                    }
                    btnEditProposed.setOnClickListener {
                        val pos = holder.bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION) {
                            onOpenEditForm(pos, msg)
                        }
                    }
                } else {
                    cardProposedDevice.visibility = View.GONE
                }
            }
        }
    }

    override fun getItemCount(): Int = messages.size
}
