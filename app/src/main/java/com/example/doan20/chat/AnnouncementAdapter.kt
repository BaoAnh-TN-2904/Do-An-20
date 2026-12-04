package com.example.doan20.chat

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.databinding.ItemChatAnnouncementBinding
import com.example.doan20.model.NotificationModel
import com.example.doan20.utils.UiHelper

class AnnouncementAdapter(
    private var items: List<NotificationModel>,
    private val isAdmin: Boolean,
    private val onItemClick: (NotificationModel) -> Unit,
    private val onImageClick: (String) -> Unit,
    private val onDeleteClick: (NotificationModel) -> Unit
) : RecyclerView.Adapter<AnnouncementAdapter.ViewHolder>() {

    fun updateData(next: List<NotificationModel>) {
        items = next
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemChatAnnouncementBinding.inflate(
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
        private val binding: ItemChatAnnouncementBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: NotificationModel) {
            val ctx = binding.root.context
            binding.tvCategoryBadge.text = item.getCategoryDisplay()
            binding.tvTargetScopeBadge.text = "· ${item.targetLabel.ifBlank { "Toàn khu trọ" }}"
            binding.tvAnnouncementTime.text = UiHelper.formatChatTime(item.createdAt)
            binding.tvAnnouncementTitle.text = item.title
            binding.tvAnnouncementBody.text = item.message

            val showUnread = !isAdmin && !item.isRead
            binding.viewUnreadDot.visibility = if (showUnread) View.VISIBLE else View.GONE
            binding.cardAnnouncement.strokeColor = ContextCompat.getColor(
                ctx,
                if (showUnread) R.color.primary_blue_light else R.color.border
            )
            binding.cardAnnouncement.setCardBackgroundColor(
                ContextCompat.getColor(
                    ctx,
                    if (showUnread) R.color.primary_blue_tint else R.color.surface
                )
            )

            if (item.imageBase64.isNotBlank()) {
                binding.ivAnnouncementImage.visibility = View.VISIBLE
                UiHelper.loadBase64Image(binding.ivAnnouncementImage, item.imageBase64, R.drawable.app_logo)
                binding.ivAnnouncementImage.setOnClickListener {
                    onImageClick(item.imageBase64)
                }
            } else {
                binding.ivAnnouncementImage.visibility = View.GONE
                binding.ivAnnouncementImage.setOnClickListener(null)
            }

            if (isAdmin) {
                binding.tvAnnouncementMeta.text =
                    "Từ: ${item.senderName.ifBlank { "Chủ nhà" }} · Đã xem: ${item.readCount}/${item.recipientCount}"
                binding.btnDeleteAnnouncement.visibility = View.VISIBLE
                binding.btnDeleteAnnouncement.setOnClickListener { onDeleteClick(item) }
            } else {
                val readHint = if (item.isRead) "Đã đọc" else "Chạm để đánh dấu đã đọc"
                binding.tvAnnouncementMeta.text = "Từ: ${item.senderName.ifBlank { "Chủ nhà" }} · $readHint"
                binding.btnDeleteAnnouncement.visibility = View.GONE
                binding.btnDeleteAnnouncement.setOnClickListener(null)
            }

            binding.root.setOnClickListener { onItemClick(item) }
        }
    }
}
