package com.example.doan20.user

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.doan20.R
import com.example.doan20.chat.ChatImageViewerDialog
import com.example.doan20.databinding.BottomSheetNotificationsBinding
import com.example.doan20.utils.UiHelper
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.card.MaterialCardView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotificationsBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetNotificationsBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetNotificationsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnCloseNotifications.setOnClickListener { dismiss() }
        binding.btnMarkAllRead.setOnClickListener {
            (activity as? MainActivity)?.markAllNotificationsAsRead()
            populateNotifications()
        }
        (activity as? MainActivity)?.refreshNotifications()
        populateNotifications()
    }

    private fun populateNotifications() {
        val main = activity as? MainActivity
        val landlordNotifications = main?.notificationList ?: emptyList()
        val items = main?.deviceList ?: emptyList()
        binding.layoutNotificationsContainer.removeAllViews()

        val provisionFailedItems = items.filter { it.isElectronic() && it.isProvisionFailed() }
        val brokenItems = items.filter { it.isBroken() }
        val turnedOnItems = items.filter { it.isOn && it.isElectronic() }

        val hasUnread = landlordNotifications.any { !it.isRead }
        binding.btnMarkAllRead.visibility = if (hasUnread) View.VISIBLE else View.GONE

        if (landlordNotifications.isEmpty() && provisionFailedItems.isEmpty() && brokenItems.isEmpty() && turnedOnItems.isEmpty()) {
            binding.layoutEmptyNotifications.visibility = View.VISIBLE
            binding.scrollNotifications.visibility = View.GONE
            return
        }

        binding.layoutEmptyNotifications.visibility = View.GONE
        binding.scrollNotifications.visibility = View.VISIBLE

        val sdf = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
        for (notif in landlordNotifications) {
            val timeStr = if (notif.createdAt > 0L) sdf.format(Date(notif.createdAt)) else ""
            val scopeTag = notif.targetLabel.ifBlank { "Chủ nhà" }
            val unreadTag = if (!notif.isRead) "Mới · $timeStr" else "Đã đọc · $timeStr"
            val headerTitle = if (!notif.isRead) "● ${notif.title}" else notif.title
            val bodyText = "[${notif.getCategoryDisplay()} · $scopeTag]\n${notif.message}"

            addNotificationCard(
                title = headerTitle,
                time = unreadTag.trim(' ', '·'),
                desc = if (!notif.isRead) "$bodyText\n(Chạm để đánh dấu đã đọc)" else bodyText,
                isBroken = notif.category == "maintenance" && !notif.isRead,
                isMutedRead = notif.isRead,
                imageBase64 = notif.imageBase64,
                onClick = if (!notif.isRead) {
                    {
                        main?.markNotificationAsRead(notif.id)
                        populateNotifications()
                    }
                } else null
            )
        }

        for (device in provisionFailedItems) {
            val gpioLabel = if (device.gpioPin > 0) "GPIO ${device.gpioPin}" else "Lỗi GPIO"
            val desc = device.provisionMessage.ifBlank {
                "Không thể khởi tạo chân $gpioLabel trên ESP32. Chạm để đổi chân GPIO khác."
            }
            addNotificationCard(
                title = "Khởi tạo ESP32 thất bại: ${device.name}",
                time = gpioLabel,
                desc = "$desc\n(Chạm để sửa chân GPIO)",
                isBroken = true,
                onClick = {
                    dismiss()
                    val intent = Intent(requireContext(), AddItemActivity::class.java).apply {
                        putExtra("DEVICE_ID", device.id)
                        putExtra("USER_ID", main?.currentUser?.uid.orEmpty())
                        putExtra("ESP32_ID", main?.currentUser?.esp32Id.orEmpty())
                    }
                    startActivity(intent)
                }
            )
        }

        for (device in brokenItems) {
            val dateText = UiHelper.parseDateToDisplay(device.purchaseDate)
            val notesStr = device.note.trim()
            addNotificationCard(
                title = "${device.name} gặp sự cố hỏng hóc",
                time = if (!dateText.isNullOrBlank()) "Ngày mua: $dateText" else "Cần bảo trì",
                desc = notesStr.ifBlank { "Vật dụng này đang ở trạng thái Hỏng. Vui lòng kiểm tra hoặc bảo trì." },
                isBroken = true
            )
        }

        for (device in turnedOnItems) {
            addNotificationCard(
                title = "${device.name} đang hoạt động",
                time = "Đang bật",
                desc = if (device.gpioPin > 0) "Thiết bị đang được cấp nguồn điện (GPIO ${device.gpioPin})." else "Thiết bị đang bật nguồn.",
                isBroken = false
            )
        }
    }

    private fun addNotificationCard(
        title: String,
        time: String,
        desc: String,
        isBroken: Boolean,
        isMutedRead: Boolean = false,
        imageBase64: String = "",
        onClick: (() -> Unit)? = null
    ) {
        val card = MaterialCardView(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (10 * resources.displayMetrics.density).toInt()
            }
            radius = 12 * resources.displayMetrics.density
            strokeWidth = (1 * resources.displayMetrics.density).toInt()
            strokeColor = when {
                isMutedRead -> ContextCompat.getColor(requireContext(), R.color.border)
                isBroken -> Color.parseColor("#FECACA")
                else -> Color.parseColor("#BFDBFE")
            }
            setCardBackgroundColor(
                when {
                    isMutedRead -> ContextCompat.getColor(requireContext(), R.color.surface)
                    isBroken -> ContextCompat.getColor(requireContext(), R.color.stat_broken_bg)
                    else -> ContextCompat.getColor(requireContext(), R.color.stat_total_bg)
                }
            )
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        }

        val root = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (14 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val topRow = RelativeLayout(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val tvTime = TextView(requireContext()).apply {
            id = View.generateViewId()
            text = time
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_muted))
            textSize = 11f
            layoutParams = RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.WRAP_CONTENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT
            ).apply { addRule(RelativeLayout.ALIGN_PARENT_END) }
        }

        val tvTitle = TextView(requireContext()).apply {
            text = title
            setTextColor(
                when {
                    isMutedRead -> ContextCompat.getColor(requireContext(), R.color.text_primary)
                    isBroken -> ContextCompat.getColor(requireContext(), R.color.status_broken)
                    else -> ContextCompat.getColor(requireContext(), R.color.primary_blue)
                }
            )
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = RelativeLayout.LayoutParams(
                RelativeLayout.LayoutParams.MATCH_PARENT,
                RelativeLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_START)
                addRule(RelativeLayout.LEFT_OF, tvTime.id)
                marginEnd = (8 * resources.displayMetrics.density).toInt()
            }
        }

        topRow.addView(tvTime)
        topRow.addView(tvTitle)

        val tvDesc = TextView(requireContext()).apply {
            text = desc
            setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
            textSize = 12f
            setLineSpacing(2 * resources.displayMetrics.density, 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * resources.displayMetrics.density).toInt() }
        }

        root.addView(topRow)
        root.addView(tvDesc)
        if (imageBase64.isNotBlank()) {
            val iv = ImageView(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (150 * resources.displayMetrics.density).toInt()
                ).apply { topMargin = (8 * resources.displayMetrics.density).toInt() }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setOnClickListener { ChatImageViewerDialog.show(requireContext(), imageBase64) }
            }
            UiHelper.loadBase64Image(iv, imageBase64, R.drawable.app_logo)
            root.addView(iv)
        }
        card.addView(root)
        binding.layoutNotificationsContainer.addView(card)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "NotificationsBottomSheet"
    }
}
