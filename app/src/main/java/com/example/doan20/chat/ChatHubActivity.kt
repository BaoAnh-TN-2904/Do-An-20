package com.example.doan20.chat

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.auth.LoginActivity
import com.example.doan20.databinding.ActivityChatHubBinding
import com.example.doan20.databinding.BottomSheetAdminAnnouncementBinding
import com.example.doan20.databinding.BottomSheetChatContactsBinding
import com.example.doan20.databinding.ItemChatContactBinding
import com.example.doan20.model.ChatContactModel
import com.example.doan20.model.ChatConversationModel
import com.example.doan20.model.NotificationModel
import com.example.doan20.model.RoomModel
import com.example.doan20.model.UserModel
import com.example.doan20.network.ApiClient
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.utils.UiHelper
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

class ChatHubActivity : AppCompatActivity() {

    private lateinit var binding: ActivityChatHubBinding
    private lateinit var announcementAdapter: AnnouncementAdapter
    private lateinit var conversationAdapter: ConversationAdapter

    private var isAdmin: Boolean = false
    private var activeTab: Int = TAB_ANNOUNCEMENTS

    private val notifications = mutableListOf<NotificationModel>()
    private val allConversations = mutableListOf<ChatConversationModel>()
    private var unreadNotifCount: Int = 0
    private var unreadChatCount: Int = 0

    private var onNotifImagePickedCallback: ((String) -> Unit)? = null

    private val pickNotifImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        Thread {
            val encoded = UiHelper.encodeUriToResizedDataUrl(this, uri, maxDim = 720)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (encoded.isNullOrBlank()) {
                    Toast.makeText(this, "Không thể đọc ảnh đã chọn", Toast.LENGTH_SHORT).show()
                } else {
                    onNotifImagePickedCallback?.invoke(encoded)
                }
            }
        }.start()
    }

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, _ ->
        when (eventType) {
            "notifications_changed" -> loadAnnouncements()
            "chat_message", "chat_message_deleted", "chat_unread_changed", "rooms_changed", "users_changed" -> {
                loadConversations()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val currentUser = SessionManager.getCurrentUser(this)
        if (!SessionManager.isLoggedIn(this) || currentUser == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        isAdmin = currentUser.isAdmin()
        activeTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_ANNOUNCEMENTS)

        enableEdgeToEdge()
        binding = ActivityChatHubBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarAndImePadding(binding.root)

        setupHeaderAndTabs()
        setupLists()
        switchTab(activeTab)

        RealtimeClient.addListener(realtimeListener)
        RealtimeClient.connect(this)
        loadAll()
    }

    override fun onResume() {
        super.onResume()
        loadAll()
    }

    private fun setupHeaderAndTabs() {
        binding.ivBack.setOnClickListener { finish() }
        binding.btnTabAnnouncements.setOnClickListener { switchTab(TAB_ANNOUNCEMENTS) }
        binding.btnTabPrivateChat.setOnClickListener { switchTab(TAB_PRIVATE_CHAT) }

        if (isAdmin) {
            binding.tvAnnouncementRuleHint.text = "Chỉ Chủ nhà được quyền gửi & xóa thông báo tại đây"
            binding.btnComposeAnnouncement.visibility = View.VISIBLE
            binding.btnMarkAllAnnouncementsRead.visibility = View.GONE
            binding.btnComposeAnnouncement.setOnClickListener { showComposeAnnouncementSheet() }
        } else {
            binding.tvAnnouncementRuleHint.text = "Kênh thông báo từ Chủ nhà (chỉ đọc)"
            binding.btnComposeAnnouncement.visibility = View.GONE
            binding.btnMarkAllAnnouncementsRead.setOnClickListener { markAllAnnouncementsRead() }
        }

        binding.etSearchConversation.doAfterTextChanged {
            filterConversations()
        }
        binding.btnNewDirectChat.setOnClickListener {
            showContactsBottomSheet()
        }
    }

    private fun setupLists() {
        announcementAdapter = AnnouncementAdapter(
            items = emptyList(),
            isAdmin = isAdmin,
            onItemClick = { notif ->
                if (!isAdmin && !notif.isRead) {
                    notif.isRead = true
                    unreadNotifCount = notifications.count { !it.isRead }
                    announcementAdapter.notifyDataSetChanged()
                    updateTabLabels()
                    ApiClient.markNotificationRead(this, notif.id)
                }
            },
            onImageClick = { imageBase64 ->
                ChatImageViewerDialog.show(this, imageBase64)
            },
            onDeleteClick = { notif ->
                confirmDeleteAnnouncement(notif)
            }
        )
        binding.rvAnnouncements.apply {
            layoutManager = LinearLayoutManager(this@ChatHubActivity)
            adapter = announcementAdapter
        }

        conversationAdapter = ConversationAdapter(
            items = emptyList(),
            onClick = { conv ->
                ChatConversationActivity.launch(this, conv)
            }
        )
        binding.rvConversations.apply {
            layoutManager = LinearLayoutManager(this@ChatHubActivity)
            adapter = conversationAdapter
        }
    }

    private fun switchTab(tab: Int) {
        activeTab = tab
        val isAnnouncements = tab == TAB_ANNOUNCEMENTS

        binding.layoutAnnouncementsTab.visibility = if (isAnnouncements) View.VISIBLE else View.GONE
        binding.layoutPrivateChatTab.visibility = if (isAnnouncements) View.GONE else View.VISIBLE

        val activeBg = ContextCompat.getColor(this, R.color.primary_blue)
        val activeText = ContextCompat.getColor(this, R.color.white)
        val inactiveBg = ContextCompat.getColor(this, R.color.transparent)
        val inactiveText = ContextCompat.getColor(this, R.color.text_secondary)

        binding.btnTabAnnouncements.setBackgroundColor(if (isAnnouncements) activeBg else inactiveBg)
        binding.btnTabAnnouncements.setTextColor(if (isAnnouncements) activeText else inactiveText)

        binding.btnTabPrivateChat.setBackgroundColor(if (!isAnnouncements) activeBg else inactiveBg)
        binding.btnTabPrivateChat.setTextColor(if (!isAnnouncements) activeText else inactiveText)
    }

    private fun updateTabLabels() {
        binding.btnTabAnnouncements.text = if (!isAdmin && unreadNotifCount > 0) {
            "Thông báo ($unreadNotifCount)"
        } else {
            "Thông báo Admin"
        }
        binding.btnTabPrivateChat.text = if (unreadChatCount > 0) {
            "Khung chat riêng ($unreadChatCount)"
        } else {
            "Khung chat riêng"
        }

        if (!isAdmin) {
            binding.btnMarkAllAnnouncementsRead.visibility =
                if (unreadNotifCount > 0) View.VISIBLE else View.GONE
        }
    }

    private fun loadAll() {
        loadAnnouncements()
        loadConversations()
    }

    private fun loadAnnouncements() {
        ApiClient.getNotifications(
            context = this,
            onSuccess = { list, unread ->
                if (isFinishing || isDestroyed) return@getNotifications
                notifications.clear()
                notifications.addAll(list)
                unreadNotifCount = if (isAdmin) 0 else unread
                announcementAdapter.updateData(notifications.toList())
                updateTabLabels()

                val empty = notifications.isEmpty()
                binding.tvEmptyAnnouncements.visibility = if (empty) View.VISIBLE else View.GONE
                binding.rvAnnouncements.visibility = if (empty) View.GONE else View.VISIBLE
            },
            onError = { err ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private fun loadConversations() {
        ApiClient.getChatConversations(
            context = this,
            onSuccess = { list, totalUnread ->
                if (isFinishing || isDestroyed) return@getChatConversations
                allConversations.clear()
                allConversations.addAll(list)
                unreadChatCount = totalUnread
                updateTabLabels()
                filterConversations()
            },
            onError = { err ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private fun filterConversations() {
        val query = binding.etSearchConversation.text?.toString()?.trim()?.lowercase().orEmpty()
        val filtered = if (query.isBlank()) {
            allConversations.toList()
        } else {
            allConversations.filter {
                it.title.lowercase().contains(query) ||
                    it.subtitle.lowercase().contains(query) ||
                    it.lastMessageText.lowercase().contains(query)
            }
        }
        conversationAdapter.updateData(filtered)
        val empty = filtered.isEmpty()
        binding.tvEmptyConversations.visibility = if (empty) View.VISIBLE else View.GONE
        binding.rvConversations.visibility = if (empty) View.GONE else View.VISIBLE
    }

    private fun markAllAnnouncementsRead() {
        notifications.forEach { it.isRead = true }
        unreadNotifCount = 0
        announcementAdapter.notifyDataSetChanged()
        updateTabLabels()
        ApiClient.markAllNotificationsRead(this)
    }

    private fun confirmDeleteAnnouncement(notif: NotificationModel) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Xóa thông báo?")
            .setMessage("Thông báo \"${notif.title}\" sẽ bị xóa khỏi danh sách của bạn và người thuê.")
            .setPositiveButton("Xóa") { _, _ ->
                ApiClient.deleteNotification(
                    context = this,
                    notificationId = notif.id,
                    onSuccess = {
                        if (isFinishing || isDestroyed) return@deleteNotification
                        Toast.makeText(this, "Đã xóa thông báo", Toast.LENGTH_SHORT).show()
                        loadAnnouncements()
                    },
                    onError = { err ->
                        Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                    }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showContactsBottomSheet() {
        ApiClient.getChatContacts(
            context = this,
            onSuccess = { contacts ->
                if (isFinishing || isDestroyed) return@getChatContacts
                if (contacts.isEmpty()) {
                    Toast.makeText(this, "Chưa có liên hệ nào khả dụng", Toast.LENGTH_SHORT).show()
                    return@getChatContacts
                }
                val dialog = BottomSheetDialog(this)
                val sheetBinding = BottomSheetChatContactsBinding.inflate(layoutInflater)
                dialog.setContentView(sheetBinding.root)
                UiHelper.configureKeyboardFriendlyBottomSheet(dialog, sheetBinding.root)

                var displayedContacts = contacts
                val contactAdapter = object : RecyclerView.Adapter<ContactViewHolder>() {
                    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ContactViewHolder {
                        val b = ItemChatContactBinding.inflate(
                            LayoutInflater.from(parent.context),
                            parent,
                            false
                        )
                        return ContactViewHolder(b)
                    }

                    override fun onBindViewHolder(holder: ContactViewHolder, position: Int) {
                        val c = displayedContacts[position]
                        holder.binding.tvContactInitials.text = c.getInitials()
                        holder.binding.tvContactName.text = c.fullName
                        holder.binding.tvContactRoom.text = c.roomName
                        holder.binding.tvContactRoleBadge.visibility =
                            if (c.isAdmin()) View.VISIBLE else View.GONE
                        holder.binding.root.setOnClickListener {
                            dialog.dismiss()
                            openDirectConversation(c)
                        }
                    }

                    override fun getItemCount(): Int = displayedContacts.size
                }

                sheetBinding.rvContacts.apply {
                    layoutManager = LinearLayoutManager(this@ChatHubActivity)
                    adapter = contactAdapter
                }
                sheetBinding.etSearchContact.doAfterTextChanged { editable ->
                    val q = editable?.toString()?.trim()?.lowercase().orEmpty()
                    displayedContacts = if (q.isBlank()) {
                        contacts
                    } else {
                        contacts.filter {
                            it.fullName.lowercase().contains(q) || it.roomName.lowercase().contains(q)
                        }
                    }
                    contactAdapter.notifyDataSetChanged()
                }
                dialog.show()
            },
            onError = { err ->
                Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun openDirectConversation(contact: ChatContactModel) {
        ApiClient.openDirectChat(
            context = this,
            peerUid = contact.uid,
            onSuccess = { conv ->
                if (isFinishing || isDestroyed) return@openDirectChat
                loadConversations()
                ChatConversationActivity.launch(this, conv)
            },
            onError = { err ->
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun showComposeAnnouncementSheet() {
        ApiClient.getRoomsOverview(
            context = this,
            onSuccess = { overview ->
                if (isFinishing || isDestroyed) return@getRoomsOverview
                ApiClient.getTenants(
                    context = this,
                    onSuccess = { tenants ->
                        if (isFinishing || isDestroyed) return@getTenants
                        openComposeAnnouncementDialog(overview.rooms, tenants)
                    },
                    onError = {
                        if (!isFinishing && !isDestroyed) {
                            openComposeAnnouncementDialog(overview.rooms, emptyList())
                        }
                    }
                )
            },
            onError = { err ->
                Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun openComposeAnnouncementDialog(rooms: List<RoomModel>, tenants: List<UserModel>) {
        val dialog = BottomSheetDialog(this)
        val sheet = BottomSheetAdminAnnouncementBinding.inflate(layoutInflater)
        dialog.setContentView(sheet.root)
        UiHelper.configureKeyboardFriendlyBottomSheet(dialog, sheet.root)

        val scopeLabels = listOf("Toàn khu trọ", "Theo phòng", "Cá nhân người thuê")
        val scopeValues = listOf("all", "room", "user")
        sheet.spinnerScope.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            scopeLabels
        )

        val categoryLabels = listOf("Thông báo chung", "Tiền phòng / Hóa đơn", "Bảo trì / Sửa chữa")
        val categoryValues = listOf("general", "rent", "maintenance")
        sheet.spinnerCategory.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            categoryLabels
        )

        var selectedImageBase64 = ""
        onNotifImagePickedCallback = { encoded ->
            selectedImageBase64 = encoded
            sheet.tvNotifImageStatus.text = "Đã đính kèm 1 ảnh"
            sheet.btnRemoveNotifImage.visibility = View.VISIBLE
            sheet.ivNotifImagePreview.visibility = View.VISIBLE
            UiHelper.loadBase64Image(sheet.ivNotifImagePreview, encoded, R.drawable.app_logo)
        }

        sheet.btnPickNotifImage.setOnClickListener {
            pickNotifImageLauncher.launch("image/*")
        }
        sheet.btnRemoveNotifImage.setOnClickListener {
            selectedImageBase64 = ""
            sheet.tvNotifImageStatus.text = "Không có ảnh"
            sheet.btnRemoveNotifImage.visibility = View.GONE
            sheet.ivNotifImagePreview.visibility = View.GONE
        }

        sheet.spinnerScope.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                when (scopeValues[pos]) {
                    "room" -> {
                        sheet.tvTargetLabel.visibility = View.VISIBLE
                        sheet.spinnerTarget.visibility = View.VISIBLE
                        sheet.tvTargetLabel.text = "Chọn phòng nhận thông báo"
                        val items = if (rooms.isEmpty()) listOf("(Chưa có phòng)") else rooms.map { it.roomName }
                        sheet.spinnerTarget.adapter = ArrayAdapter(
                            this@ChatHubActivity,
                            android.R.layout.simple_spinner_dropdown_item,
                            items
                        )
                    }
                    "user" -> {
                        sheet.tvTargetLabel.visibility = View.VISIBLE
                        sheet.spinnerTarget.visibility = View.VISIBLE
                        sheet.tvTargetLabel.text = "Chọn người thuê nhận thông báo"
                        val items = if (tenants.isEmpty()) {
                            listOf("(Chưa có người thuê)")
                        } else {
                            tenants.map {
                                val r = if (it.roomName.isNotBlank()) " (${it.roomName})" else ""
                                "${it.fullName}$r"
                            }
                        }
                        sheet.spinnerTarget.adapter = ArrayAdapter(
                            this@ChatHubActivity,
                            android.R.layout.simple_spinner_dropdown_item,
                            items
                        )
                    }
                    else -> {
                        sheet.tvTargetLabel.visibility = View.GONE
                        sheet.spinnerTarget.visibility = View.GONE
                    }
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        sheet.btnCancelAnnouncement.setOnClickListener { dialog.dismiss() }
        sheet.btnSubmitAnnouncement.setOnClickListener {
            val title = sheet.etNotifTitle.text?.toString()?.trim().orEmpty()
            val message = sheet.etNotifMessage.text?.toString()?.trim().orEmpty()
            if (title.isBlank() || message.isBlank()) {
                Toast.makeText(this, "Vui lòng nhập đầy đủ tiêu đề và nội dung", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val scope = scopeValues[sheet.spinnerScope.selectedItemPosition]
            val category = categoryValues[sheet.spinnerCategory.selectedItemPosition]
            var targetRoomId = ""
            var targetUserId = ""
            if (scope == "room") {
                val r = rooms.getOrNull(sheet.spinnerTarget.selectedItemPosition)
                if (r == null) {
                    Toast.makeText(this, "Chưa có phòng hợp lệ", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                targetRoomId = r.id
            } else if (scope == "user") {
                val u = tenants.getOrNull(sheet.spinnerTarget.selectedItemPosition)
                if (u == null) {
                    Toast.makeText(this, "Chưa có người thuê hợp lệ", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                targetUserId = u.uid
            }

            sheet.btnSubmitAnnouncement.isEnabled = false
            ApiClient.sendNotification(
                context = this,
                targetScope = scope,
                targetRoomId = targetRoomId,
                targetUserId = targetUserId,
                category = category,
                title = title,
                message = message,
                imageBase64 = selectedImageBase64,
                onSuccess = {
                    if (isFinishing || isDestroyed) return@sendNotification
                    Toast.makeText(this, "Đã gửi thông báo thành công", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    loadAnnouncements()
                },
                onError = { err ->
                    if (isFinishing || isDestroyed) return@sendNotification
                    sheet.btnSubmitAnnouncement.isEnabled = true
                    Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
                }
            )
        }

        dialog.setOnDismissListener {
            onNotifImagePickedCallback = null
        }
        dialog.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        RealtimeClient.removeListener(realtimeListener)
    }

    private class ContactViewHolder(val binding: ItemChatContactBinding) :
        RecyclerView.ViewHolder(binding.root)

    companion object {
        const val TAB_ANNOUNCEMENTS = 0
        const val TAB_PRIVATE_CHAT = 1
        const val EXTRA_INITIAL_TAB = "EXTRA_INITIAL_TAB"
    }
}
