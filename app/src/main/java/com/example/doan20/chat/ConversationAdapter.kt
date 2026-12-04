package com.example.doan20.chat

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.ItemChatConversationBinding
import com.example.doan20.model.ChatConversationModel
import com.example.doan20.utils.UiHelper

class ConversationAdapter(
    private var items: List<ChatConversationModel>,
    private val onClick: (ChatConversationModel) -> Unit
) : RecyclerView.Adapter<ConversationAdapter.ViewHolder>() {

    fun updateData(next: List<ChatConversationModel>) {
        items = next
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemChatConversationBinding.inflate(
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

    inner class ViewHolder(
        private val binding: ItemChatConversationBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: ChatConversationModel) {
            val ctx = binding.root.context
            binding.tvAvatarText.text = item.getInitials()
            binding.tvConversationTitle.text = item.title
            binding.tvConversationSubtitle.text = item.subtitle

            val isRoomOrAdmin = item.isRoomGroup() || item.peerRole == "admin"
            binding.tvConversationSubtitle.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isRoomOrAdmin) R.color.primary_blue else R.color.text_secondary
                )
            )

            binding.tvLastMessage.text = item.lastMessageText.ifBlank {
                if (item.isRoomGroup()) "Nhóm chat phòng — chưa có tin nhắn" else "Chạm để bắt đầu trò chuyện"
            }
            binding.tvConversationTime.text = UiHelper.formatChatTime(item.lastMessageAt)

            if (item.unreadCount > 0) {
                binding.tvUnreadBadge.visibility = View.VISIBLE
                binding.tvUnreadBadge.text = if (item.unreadCount > 99) "99+" else item.unreadCount.toString()
            } else {
                binding.tvUnreadBadge.visibility = View.GONE
            }

            binding.root.setOnClickListener { onClick(item) }
        }
    }
}
