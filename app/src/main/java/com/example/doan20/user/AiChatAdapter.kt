package com.example.doan20.user

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.databinding.ItemAiMessageBinding
import com.example.doan20.network.ApiClient.AiChatMessage
import com.example.doan20.utils.UiHelper

class AiChatAdapter(
    private val messages: List<AiChatMessage>,
    private val onConfirmProposed: (position: Int, message: AiChatMessage) -> Unit,
    private val onEditProposed: (position: Int, message: AiChatMessage) -> Unit
) : RecyclerView.Adapter<AiChatAdapter.MessageViewHolder>() {

    inner class MessageViewHolder(val binding: ItemAiMessageBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val binding = ItemAiMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return MessageViewHolder(binding)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        val msg = messages[position]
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

                val proposed = msg.proposedDevice
                if (proposed != null) {
                    cardProposedDevice.visibility = View.VISIBLE
                    tvProposedName.text = proposed.name

                    val priceLong = proposed.purchasePrice.replace("[^0-9]".toRegex(), "").toLongOrNull() ?: 0L
                    val priceLabel = if (priceLong > 0L) "${UiHelper.formatNumber(priceLong)}đ" else "0đ"
                    val gpioPart = if (proposed.gpioPin > 0L) " · GPIO ${proposed.gpioPin}" else ""
                    val statusPart = if (proposed.status == "broken") " · Hỏng" else ""
                    tvProposedMeta.text = "${proposed.categoryDisplay} · $priceLabel$gpioPart$statusPart"

                    if (proposed.note.isNotBlank()) {
                        tvProposedNote.visibility = View.VISIBLE
                        tvProposedNote.text = "Ghi chú: ${proposed.note}"
                    } else {
                        tvProposedNote.visibility = View.GONE
                    }

                    when {
                        msg.isAdded -> {
                            btnConfirmProposed.isEnabled = false
                            btnConfirmProposed.text = "✓ Đã thêm"
                            if (msg.savedDeviceId.isNotBlank()) {
                                btnEditProposed.visibility = View.VISIBLE
                                btnEditProposed.isEnabled = true
                                btnEditProposed.text = "Sửa lại"
                            } else {
                                btnEditProposed.visibility = View.GONE
                            }
                        }
                        msg.isSaving -> {
                            btnConfirmProposed.isEnabled = false
                            btnConfirmProposed.text = "Đang lưu..."
                            btnEditProposed.isEnabled = false
                            btnEditProposed.visibility = View.VISIBLE
                            btnEditProposed.text = "Mở form sửa"
                        }
                        else -> {
                            btnConfirmProposed.isEnabled = true
                            btnConfirmProposed.text = "✓ Xác nhận thêm"
                            btnEditProposed.isEnabled = true
                            btnEditProposed.visibility = View.VISIBLE
                            btnEditProposed.text = "Mở form sửa"
                        }
                    }

                    btnConfirmProposed.setOnClickListener {
                        val pos = holder.bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION) {
                            onConfirmProposed(pos, msg)
                        }
                    }
                    btnEditProposed.setOnClickListener {
                        val pos = holder.bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION) {
                            onEditProposed(pos, msg)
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
