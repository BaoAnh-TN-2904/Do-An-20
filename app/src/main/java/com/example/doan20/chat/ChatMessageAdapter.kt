package com.example.doan20.chat

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.ItemChatMessageBinding
import com.example.doan20.model.ChatMessageModel
import com.example.doan20.utils.UiHelper

class ChatMessageAdapter(
    private val items: MutableList<ChatMessageModel>,
    private val currentUid: String,
    private val isViewerAdmin: Boolean,
    private val conversationType: String,
    private val onImageClick: (String) -> Unit,
    private val onMessageLongClick: (ChatMessageModel) -> Unit
) : RecyclerView.Adapter<ChatMessageAdapter.ViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemChatMessageBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    fun canCurrentUserDelete(msg: ChatMessageModel): Boolean {
        if (msg.isDeleted) return false
        return msg.canDelete || msg.senderUid == currentUid || (isViewerAdmin && conversationType == "room")
    }

    inner class ViewHolder(
        private val binding: ItemChatMessageBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(msg: ChatMessageModel) {
            val ctx = binding.root.context
            val isMine = msg.senderUid == currentUid
            val timeStr = UiHelper.formatChatTime(msg.createdAt)
            val deletable = canCurrentUserDelete(msg)

            if (isMine) {
                binding.layoutOutgoing.visibility = View.VISIBLE
                binding.layoutIncoming.visibility = View.GONE

                if (msg.isDeleted) {
                    binding.cardOutgoing.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.surface_variant))
                    binding.ivOutgoingImage.visibility = View.GONE
                    binding.tvOutgoingText.visibility = View.VISIBLE
                    binding.tvOutgoingText.text = "Tin nhắn đã bị thu hồi"
                    binding.tvOutgoingText.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                    binding.tvOutgoingText.setTypeface(null, Typeface.ITALIC)
                    binding.tvOutgoingTime.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                } else {
                    binding.cardOutgoing.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.primary_blue))
                    binding.tvOutgoingText.setTextColor(ContextCompat.getColor(ctx, R.color.white))
                    binding.tvOutgoingText.setTypeface(null, Typeface.NORMAL)
                    binding.tvOutgoingTime.setTextColor(0xFFDBEAFE.toInt())

                    if (msg.text.isNotBlank()) {
                        binding.tvOutgoingText.visibility = View.VISIBLE
                        binding.tvOutgoingText.text = msg.text
                    } else {
                        binding.tvOutgoingText.visibility = View.GONE
                    }

                    if (msg.imageBase64.isNotBlank()) {
                        binding.ivOutgoingImage.visibility = View.VISIBLE
                        UiHelper.loadBase64Image(binding.ivOutgoingImage, msg.imageBase64, R.drawable.app_logo)
                        binding.ivOutgoingImage.setOnClickListener { onImageClick(msg.imageBase64) }
                    } else {
                        binding.ivOutgoingImage.visibility = View.GONE
                        binding.ivOutgoingImage.setOnClickListener(null)
                    }
                }

                binding.tvOutgoingTime.text = timeStr
                binding.cardOutgoing.setOnLongClickListener(
                    if (deletable) View.OnLongClickListener { onMessageLongClick(msg); true } else null
                )
            } else {
                binding.layoutOutgoing.visibility = View.GONE
                binding.layoutIncoming.visibility = View.VISIBLE

                val showSenderHeader = conversationType == "room" || msg.isFromAdmin()
                binding.layoutSenderHeader.visibility = if (showSenderHeader) View.VISIBLE else View.GONE
                binding.tvIncomingSender.text = msg.senderName.ifBlank {
                    if (msg.isFromAdmin()) "Chủ nhà" else "Người thuê"
                }
                binding.tvIncomingAdminBadge.visibility = if (msg.isFromAdmin()) View.VISIBLE else View.GONE

                if (msg.isDeleted) {
                    binding.ivIncomingImage.visibility = View.GONE
                    binding.tvIncomingText.visibility = View.VISIBLE
                    binding.tvIncomingText.text = "Tin nhắn đã bị thu hồi"
                    binding.tvIncomingText.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                    binding.tvIncomingText.setTypeface(null, Typeface.ITALIC)
                } else {
                    binding.tvIncomingText.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                    binding.tvIncomingText.setTypeface(null, Typeface.NORMAL)

                    if (msg.text.isNotBlank()) {
                        binding.tvIncomingText.visibility = View.VISIBLE
                        binding.tvIncomingText.text = msg.text
                    } else {
                        binding.tvIncomingText.visibility = View.GONE
                    }

                    if (msg.imageBase64.isNotBlank()) {
                        binding.ivIncomingImage.visibility = View.VISIBLE
                        UiHelper.loadBase64Image(binding.ivIncomingImage, msg.imageBase64, R.drawable.app_logo)
                        binding.ivIncomingImage.setOnClickListener { onImageClick(msg.imageBase64) }
                    } else {
                        binding.ivIncomingImage.visibility = View.GONE
                        binding.ivIncomingImage.setOnClickListener(null)
                    }
                }

                binding.tvIncomingTime.text = timeStr
                binding.cardIncoming.setOnLongClickListener(
                    if (deletable) View.OnLongClickListener { onMessageLongClick(msg); true } else null
                )
            }
        }
    }
}
