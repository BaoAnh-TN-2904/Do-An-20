package com.example.doan20.admin

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.doan20.auth.LoginActivity
import com.example.doan20.databinding.ActivityAdminAiChatBinding
import com.example.doan20.model.DeviceModel
import com.example.doan20.model.NotificationModel
import com.example.doan20.model.RoomModel
import com.example.doan20.model.UserModel
import com.example.doan20.network.ApiClient
import com.example.doan20.network.ApiClient.AiChatMessage
import com.example.doan20.network.ApiClient.ProposedAction
import com.example.doan20.network.ApiClient.ProposedDevice
import com.example.doan20.network.ApiClient.ProposedNotification
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.user.AddItemActivity
import com.example.doan20.utils.MqttManager
import com.example.doan20.utils.UiHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class AdminAiChatActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminAiChatBinding
    private lateinit var adapter: AdminAiChatAdapter

    private val messages = mutableListOf<AiChatMessage>()
    private val allRooms = mutableListOf<RoomModel>()
    private val allTenants = mutableListOf<UserModel>()
    private val roomAssets = mutableListOf<DeviceModel>()

    private var focusedRoomId: String = ""
    private var focusedRoomName: String = ""
    private var isSending = false
    private var pendingProposedPosition: Int = -1

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, _ ->
        when (eventType) {
            "rooms_changed", "devices_changed", "users_changed" -> loadPropertyContext()
        }
    }

    private val addOrEditItemLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            pendingProposedPosition = -1
            return@registerForActivityResult
        }

        val pos = pendingProposedPosition
        pendingProposedPosition = -1
        val data = result.data

        if (pos in messages.indices && data != null) {
            val msg = messages[pos]
            val existingAction = msg.proposedAction
            val savedId = data.getStringExtra("SAVED_DEVICE_ID").orEmpty()
            val savedName = data.getStringExtra("SAVED_NAME").orEmpty()
            if (existingAction != null && savedName.isNotBlank()) {
                existingAction.device = ProposedDevice(
                    name = savedName,
                    category = data.getStringExtra("SAVED_CATEGORY").orEmpty().ifBlank { "other" },
                    categoryDisplay = data.getStringExtra("SAVED_CATEGORY_DISPLAY").orEmpty().ifBlank { "Khác" },
                    purchasePrice = data.getStringExtra("SAVED_PRICE").orEmpty().ifBlank { "0" },
                    gpioPin = data.getLongExtra("SAVED_GPIO", 0L),
                    status = data.getStringExtra("SAVED_STATUS").orEmpty().ifBlank { "active" },
                    note = data.getStringExtra("SAVED_NOTE").orEmpty()
                )
            }
            msg.isSaving = false
            msg.isCompleted = true
            if (savedId.isNotBlank()) {
                msg.savedDeviceId = savedId
            }
            adapter.notifyItemChanged(pos)
        }
        loadPropertyContext()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val currentUser = SessionManager.getCurrentUser(this)
        if (!SessionManager.isLoggedIn(this) || currentUser == null || !currentUser.isAdmin()) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        enableEdgeToEdge()
        binding = ActivityAdminAiChatBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarPadding(binding.root)

        focusedRoomId = intent.getStringExtra("ROOM_ID").orEmpty()
        focusedRoomName = intent.getStringExtra("ROOM_NAME").orEmpty()

        setupRecyclerView()
        setupListeners()
        addWelcomeMessage()
        RealtimeClient.addListener(realtimeListener)
        loadPropertyContext()
    }

    private fun setupRecyclerView() {
        adapter = AdminAiChatAdapter(
            messages = messages,
            onConfirmDeviceAction = { position, msg -> executeDeviceAction(position, msg) },
            onOpenDeviceForm = { position, msg -> openDeviceForm(position, msg) },
            onSendNotification = { position, msg -> sendProposedNotification(position, msg) },
            onEditNotification = { position, msg -> showEditNotificationDialog(position, msg) },
            onCopyNotification = { msg -> copyNotificationText(msg) }
        )
        binding.rvAdminAiMessages.apply {
            layoutManager = LinearLayoutManager(this@AdminAiChatActivity).apply {
                stackFromEnd = true
            }
            adapter = this@AdminAiChatActivity.adapter
        }
    }

    private fun setupListeners() {
        binding.ivBack.setOnClickListener { finish() }
        binding.btnAiConfig.setOnClickListener { showAiStatusDialog() }
        binding.btnSentNotifications.setOnClickListener { showSentNotificationsDialog() }

        binding.btnClearAdminAiChat.setOnClickListener {
            messages.clear()
            addWelcomeMessage()
            adapter.notifyDataSetChanged()
        }

        binding.btnSendAdminAi.setOnClickListener {
            sendMessage(binding.etAdminAiMessage.text?.toString().orEmpty())
        }

        binding.etAdminAiMessage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage(binding.etAdminAiMessage.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        binding.chipAdminOverview.setOnClickListener {
            sendMessage("Tóm tắt nhanh tình hình toàn khu trọ hiện tại (phòng đang ở, phòng trống, người chờ xếp phòng, tổng tiền phòng dự kiến).")
        }
        binding.chipAdminPowerEmpty.setOnClickListener {
            sendMessage("Kiểm tra phòng nào đang trống hoặc có thiết bị điện đang bật?")
        }
        binding.chipAdminBroken.setOnClickListener {
            sendMessage("Thống kê tất cả tài sản chung đang bị hỏng theo từng phòng.")
        }
        binding.chipAdminRemindRent.setOnClickListener {
            val targetHint = if (focusedRoomName.isNotBlank()) "cho $focusedRoomName" else "cho các phòng đang ở"
            sendMessage("Soạn giúp tôi thông báo nhắc tiền phòng tháng này $targetHint.")
        }
        binding.chipAdminMaintenance.setOnClickListener {
            val targetHint = if (focusedRoomName.isNotBlank()) "cho $focusedRoomName" else "cho toàn khu trọ"
            sendMessage("Soạn thông báo bảo trì điện nước cuối tuần $targetHint.")
        }
    }

    private fun addWelcomeMessage() {
        val intro = if (focusedRoomName.isNotBlank()) {
            "Mình là Trợ lý AI Chủ nhà (đang xem $focusedRoomName). Bạn có thể hỏi tổng hợp toàn khu trọ, nhờ soạn & gửi thông báo cho khách thuê, hoặc thêm/sửa tài sản phòng."
        } else {
            "Mình là Trợ lý AI Chủ nhà. Bạn có thể hỏi tổng hợp phòng trống, thiết bị hỏng/đang bật toàn khu trọ, hoặc nhờ mình soạn & gửi thông báo cho khách thuê."
        }
        messages.add(AiChatMessage(role = "assistant", text = intro))
    }

    private fun loadPropertyContext() {
        ApiClient.getRoomsOverview(
            context = this,
            onSuccess = { overview ->
                if (isFinishing || isDestroyed) return@getRoomsOverview
                allRooms.clear()
                allRooms.addAll(overview.rooms)
                updateScopeBanner()
            },
            onError = {}
        )

        ApiClient.getTenants(
            context = this,
            onSuccess = { tenants ->
                if (isFinishing || isDestroyed) return@getTenants
                allTenants.clear()
                allTenants.addAll(tenants)
            },
            onError = {}
        )

        ApiClient.getDevices(
            context = this,
            onSuccess = { devices ->
                if (isFinishing || isDestroyed) return@getDevices
                roomAssets.clear()
                roomAssets.addAll(devices)
                updateScopeBanner()
            },
            onError = {}
        )
    }

    private fun updateScopeBanner() {
        val totalRooms = allRooms.size
        val emptyRooms = allRooms.count { it.isEmptyRoom() }
        val totalAssets = roomAssets.size
        binding.tvAdminAiScope.text = if (focusedRoomName.isNotBlank()) {
            "Đang focus: $focusedRoomName · Toàn khu $totalRooms phòng · $totalAssets tài sản"
        } else {
            "Toàn khu trọ: $totalRooms phòng ($emptyRooms trống) · $totalAssets tài sản"
        }
    }

    private fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || isSending) return

        val historySnapshot = messages.drop(1).toList()
        messages.add(AiChatMessage(role = "user", text = text))
        adapter.notifyItemInserted(messages.size - 1)
        binding.rvAdminAiMessages.scrollToPosition(messages.size - 1)
        binding.etAdminAiMessage.text?.clear()

        setSendingState(true)

        ApiClient.chatWithAi(
            context = this,
            message = text,
            history = historySnapshot,
            roomId = focusedRoomId,
            onSuccess = { res ->
                if (isFinishing || isDestroyed) return@chatWithAi
                setSendingState(false)
                messages.add(
                    AiChatMessage(
                        role = "assistant",
                        text = res.reply,
                        modelTag = "Trợ lý AI Chủ nhà",
                        proposedAction = res.proposedAction
                    )
                )
                adapter.notifyItemInserted(messages.size - 1)
                binding.rvAdminAiMessages.scrollToPosition(messages.size - 1)
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@chatWithAi
                setSendingState(false)
                messages.add(
                    AiChatMessage(
                        role = "assistant",
                        text = "Không thể kết nối AI: ${err.message}"
                    )
                )
                adapter.notifyItemInserted(messages.size - 1)
                binding.rvAdminAiMessages.scrollToPosition(messages.size - 1)
                Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun sendProposedNotification(position: Int, msg: AiChatMessage) {
        val action = msg.proposedAction ?: return
        val notif = action.notification ?: return
        if (msg.isSaving || msg.isCompleted) return

        msg.isSaving = true
        adapter.notifyItemChanged(position)

        ApiClient.sendNotification(
            context = this,
            targetScope = notif.targetScope,
            targetRoomId = notif.targetRoomId,
            targetUserId = notif.targetUserId,
            category = notif.category,
            title = notif.title,
            message = notif.message,
            onSuccess = { sent ->
                if (isFinishing || isDestroyed) return@sendNotification
                msg.isSaving = false
                msg.isCompleted = true
                adapter.notifyItemChanged(position)
                Toast.makeText(
                    this,
                    "Đã gửi thông báo tới ${sent.targetLabel.ifBlank { notif.targetLabel }}!",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@sendNotification
                msg.isSaving = false
                adapter.notifyItemChanged(position)
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun showEditNotificationDialog(position: Int, msg: AiChatMessage) {
        val notif = msg.proposedAction?.notification ?: return
        if (msg.isSaving || msg.isCompleted) return

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val scopeItems = listOf(
            "all" to "Toàn khu trọ",
            "room" to "Theo phòng",
            "user" to "Khách thuê cụ thể"
        )
        val scopeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@AdminAiChatActivity,
                android.R.layout.simple_spinner_dropdown_item,
                scopeItems.map { it.second }
            )
            setSelection(scopeItems.indexOfFirst { it.first == notif.targetScope }.coerceAtLeast(0))
        }

        val targetLabelView = TextView(this).apply {
            text = "Chọn đối tượng nhận:"
            setPadding(4, 14, 4, 4)
        }
        val targetSpinner = Spinner(this)

        fun populateTargetSpinner(scope: String) {
            when (scope) {
                "room" -> {
                    targetLabelView.visibility = View.VISIBLE
                    targetSpinner.visibility = View.VISIBLE
                    val labels = if (allRooms.isNotEmpty()) {
                        allRooms.map { "${it.roomName} (${it.occupantCount} người)" }
                    } else {
                        listOf("Chưa có phòng nào")
                    }
                    targetSpinner.adapter = ArrayAdapter(
                        this@AdminAiChatActivity,
                        android.R.layout.simple_spinner_dropdown_item,
                        labels
                    )
                    val idx = allRooms.indexOfFirst { it.id == notif.targetRoomId }
                    if (idx >= 0) targetSpinner.setSelection(idx)
                }
                "user" -> {
                    targetLabelView.visibility = View.VISIBLE
                    targetSpinner.visibility = View.VISIBLE
                    val labels = if (allTenants.isNotEmpty()) {
                        allTenants.map {
                            val roomPart = if (it.roomName.isNotBlank()) " (${it.roomName})" else " (Chờ xếp)"
                            "${it.fullName}$roomPart"
                        }
                    } else {
                        listOf("Chưa có khách thuê nào")
                    }
                    targetSpinner.adapter = ArrayAdapter(
                        this@AdminAiChatActivity,
                        android.R.layout.simple_spinner_dropdown_item,
                        labels
                    )
                    val idx = allTenants.indexOfFirst { it.uid == notif.targetUserId }
                    if (idx >= 0) targetSpinner.setSelection(idx)
                }
                else -> {
                    targetLabelView.visibility = View.GONE
                    targetSpinner.visibility = View.GONE
                }
            }
        }

        scopeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                populateTargetSpinner(scopeItems[pos].first)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        populateTargetSpinner(notif.targetScope)

        val categoryItems = listOf(
            "general" to "Thông báo chung",
            "rent" to "Tiền phòng / Hóa đơn",
            "maintenance" to "Bảo trì / Sửa chữa"
        )
        val categorySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@AdminAiChatActivity,
                android.R.layout.simple_spinner_dropdown_item,
                categoryItems.map { it.second }
            )
            setSelection(categoryItems.indexOfFirst { it.first == notif.category }.coerceAtLeast(0))
        }

        val etTitle = EditText(this).apply {
            hint = "Tiêu đề thông báo *"
            setText(notif.title)
        }
        val etMessage = EditText(this).apply {
            hint = "Nội dung thông báo *"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
            maxLines = 6
            setText(notif.message)
        }

        val tvScopeTitle = TextView(this).apply { text = "Phạm vi gửi:"; setPadding(4, 4, 4, 4) }
        val tvCatTitle = TextView(this).apply { text = "Phân loại:"; setPadding(4, 14, 4, 4) }

        container.addView(tvScopeTitle)
        container.addView(scopeSpinner)
        container.addView(targetLabelView)
        container.addView(targetSpinner)
        container.addView(tvCatTitle)
        container.addView(categorySpinner)
        container.addView(etTitle)
        container.addView(etMessage)

        fun applyEdits(): Boolean {
            val newTitle = etTitle.text.toString().trim()
            val newBody = etMessage.text.toString().trim()
            if (newTitle.isBlank() || newBody.isBlank()) {
                Toast.makeText(this, "Vui lòng nhập đầy đủ tiêu đề và nội dung", Toast.LENGTH_SHORT).show()
                return false
            }

            val chosenScope = scopeItems[scopeSpinner.selectedItemPosition].first
            var chosenRoomId = ""
            var chosenRoomName = ""
            var chosenUserId = ""
            var chosenUserName = ""
            var chosenLabel = "Toàn khu trọ"

            if (chosenScope == "room") {
                val room = allRooms.getOrNull(targetSpinner.selectedItemPosition)
                if (room == null) {
                    Toast.makeText(this, "Không có phòng khả dụng", Toast.LENGTH_SHORT).show()
                    return false
                }
                chosenRoomId = room.id
                chosenRoomName = room.roomName
                chosenLabel = room.roomName
            } else if (chosenScope == "user") {
                val tenant = allTenants.getOrNull(targetSpinner.selectedItemPosition)
                if (tenant == null) {
                    Toast.makeText(this, "Không có khách thuê khả dụng", Toast.LENGTH_SHORT).show()
                    return false
                }
                chosenUserId = tenant.uid
                chosenUserName = tenant.fullName
                chosenLabel = if (tenant.roomName.isNotBlank()) "${tenant.fullName} (${tenant.roomName})" else tenant.fullName
            }

            notif.targetScope = chosenScope
            notif.targetRoomId = chosenRoomId
            notif.targetRoomName = chosenRoomName
            notif.targetUserId = chosenUserId
            notif.targetUserName = chosenUserName
            notif.targetLabel = chosenLabel
            notif.category = categoryItems[categorySpinner.selectedItemPosition].first
            notif.title = newTitle
            notif.message = newBody
            adapter.notifyItemChanged(position)
            return true
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Chỉnh sửa thông báo")
            .setView(container)
            .setPositiveButton("Lưu & Gửi") { _, _ ->
                if (applyEdits()) {
                    sendProposedNotification(position, msg)
                }
            }
            .setNeutralButton("Lưu nháp") { _, _ ->
                applyEdits()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun copyNotificationText(msg: AiChatMessage) {
        val notif = msg.proposedAction?.notification ?: return
        val fullText = "${notif.title}\n\n${notif.message}"
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Thong bao khach thue", fullText))
        Toast.makeText(this, "Đã sao chép nội dung thông báo!", Toast.LENGTH_SHORT).show()
    }

    private fun executeDeviceAction(position: Int, msg: AiChatMessage) {
        val action = msg.proposedAction ?: return
        if (msg.isSaving || msg.isCompleted) return

        when (action.type) {
            "CREATE_DEVICE" -> executeCreateRoomAsset(position, msg, action)
            "UPDATE_DEVICE" -> executeUpdateRoomAsset(position, msg, action)
            "DELETE_DEVICE" -> executeDeleteRoomAsset(position, msg, action)
        }
    }

    private fun executeCreateRoomAsset(position: Int, msg: AiChatMessage, action: ProposedAction) {
        val targetRoomId = action.roomId.ifBlank { focusedRoomId }
        if (targetRoomId.isBlank()) {
            if (allRooms.isEmpty()) {
                Toast.makeText(this, "Chưa có phòng nào để thêm tài sản.", Toast.LENGTH_SHORT).show()
                return
            }
            val labels = allRooms.map { it.roomName }.toTypedArray()
            MaterialAlertDialogBuilder(this)
                .setTitle("Chọn phòng cho \"${action.device.name}\"")
                .setItems(labels) { _, which ->
                    val picked = allRooms[which]
                    action.roomId = picked.id
                    action.roomName = picked.roomName
                    action.esp32Id = picked.esp32Id
                    adapter.notifyItemChanged(position)
                    executeCreateRoomAsset(position, msg, action)
                }
                .setNegativeButton("Hủy", null)
                .show()
            return
        }

        val currentUser = SessionManager.getCurrentUser(this) ?: return
        val roomObj = allRooms.find { it.id == targetRoomId }
        val esp32Id = MqttManager.normalizeEsp32Id(action.esp32Id.ifBlank { roomObj?.esp32Id.orEmpty() })

        val proposed = action.device
        val docId = UUID.randomUUID().toString()
        val isElectronic = proposed.category == "electronics"
        val provStatus = if (isElectronic && proposed.gpioPin > 0L) "PENDING" else "NONE"

        val device = DeviceModel(
            id = docId,
            devicedId = docId,
            roomId = targetRoomId,
            userId = currentUser.uid,
            ownerType = "room",
            name = proposed.name,
            category = proposed.category,
            gpioPin = proposed.gpioPin,
            imageBase64 = "",
            note = proposed.note,
            purchaseDate = System.currentTimeMillis().toString(),
            purchasePrice = proposed.purchasePrice,
            status = proposed.status,
            createdAt = System.currentTimeMillis().toString(),
            isOn = false,
            provisionStatus = provStatus,
            provisionMessage = ""
        )

        msg.isSaving = true
        adapter.notifyItemChanged(position)

        ApiClient.createDevice(
            context = this,
            device = device,
            onSuccess = { saved ->
                if (isFinishing || isDestroyed) return@createDevice
                msg.isSaving = false
                msg.isCompleted = true
                msg.savedDeviceId = saved.id
                adapter.notifyItemChanged(position)
                loadPropertyContext()

                if (saved.isElectronic() && saved.gpioPin > 0L && esp32Id.isNotBlank()) {
                    MqttManager.publish(
                        MqttManager.provisionTopic(esp32Id, saved.id),
                        MqttManager.buildProvisionPayload(saved.id, saved.name, saved.gpioPin.toInt()),
                        retain = true
                    )
                }
                Toast.makeText(this, "Đã thêm ${saved.name} vào phòng!", Toast.LENGTH_SHORT).show()
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@createDevice
                msg.isSaving = false
                adapter.notifyItemChanged(position)
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun executeUpdateRoomAsset(position: Int, msg: AiChatMessage, action: ProposedAction) {
        val targetId = action.targetDeviceId
        if (targetId.isBlank()) return

        val existing = roomAssets.find { it.id == targetId }
        val roomId = action.roomId.ifBlank { existing?.roomId.orEmpty() }
        val roomObj = allRooms.find { it.id == roomId }
        val esp32Id = MqttManager.normalizeEsp32Id(action.esp32Id.ifBlank { roomObj?.esp32Id.orEmpty() })
        val proposed = action.device
        val isElectronic = proposed.category == "electronics"
        val provStatus = if (isElectronic && proposed.gpioPin > 0L) "PENDING" else "NONE"
        val currentUser = SessionManager.getCurrentUser(this) ?: return

        val updatedModel = DeviceModel(
            id = targetId,
            devicedId = existing?.devicedId?.ifBlank { targetId } ?: targetId,
            roomId = roomId,
            userId = existing?.userId?.ifBlank { currentUser.uid } ?: currentUser.uid,
            ownerType = "room",
            name = proposed.name,
            category = proposed.category,
            gpioPin = proposed.gpioPin,
            imageBase64 = existing?.imageBase64.orEmpty(),
            note = proposed.note,
            purchaseDate = existing?.purchaseDate.orEmpty(),
            purchasePrice = proposed.purchasePrice,
            status = proposed.status,
            createdAt = existing?.createdAt.orEmpty(),
            isOn = existing?.isOn ?: false,
            provisionStatus = if (existing?.gpioPin == proposed.gpioPin) existing.provisionStatus else provStatus,
            provisionMessage = ""
        )

        msg.isSaving = true
        adapter.notifyItemChanged(position)

        ApiClient.updateDevice(
            context = this,
            device = updatedModel,
            onSuccess = { saved ->
                if (isFinishing || isDestroyed) return@updateDevice
                msg.isSaving = false
                msg.isCompleted = true
                msg.savedDeviceId = saved.id
                adapter.notifyItemChanged(position)
                loadPropertyContext()

                if (existing != null && existing.gpioPin > 0L && (!saved.isElectronic() || saved.gpioPin != existing.gpioPin) && esp32Id.isNotBlank()) {
                    MqttManager.publish(MqttManager.provisionTopic(esp32Id, saved.id), "", retain = true)
                    MqttManager.publish(MqttManager.ackTopic(esp32Id, saved.id), "", retain = true)
                    MqttManager.publish(
                        MqttManager.removeTopic(esp32Id, saved.id),
                        MqttManager.buildRemovePayload(saved.id, existing.gpioPin.toInt())
                    )
                }
                if (saved.isElectronic() && saved.gpioPin > 0L && saved.gpioPin != existing?.gpioPin && esp32Id.isNotBlank()) {
                    MqttManager.publish(
                        MqttManager.provisionTopic(esp32Id, saved.id),
                        MqttManager.buildProvisionPayload(saved.id, saved.name, saved.gpioPin.toInt()),
                        retain = true
                    )
                }
                Toast.makeText(this, "Đã cập nhật ${saved.name}!", Toast.LENGTH_SHORT).show()
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@updateDevice
                msg.isSaving = false
                adapter.notifyItemChanged(position)
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun executeDeleteRoomAsset(position: Int, msg: AiChatMessage, action: ProposedAction) {
        val targetId = action.targetDeviceId
        if (targetId.isBlank()) return

        val existing = roomAssets.find { it.id == targetId }
        val roomId = action.roomId.ifBlank { existing?.roomId.orEmpty() }
        val roomObj = allRooms.find { it.id == roomId }
        val esp32Id = MqttManager.normalizeEsp32Id(action.esp32Id.ifBlank { roomObj?.esp32Id.orEmpty() })

        msg.isSaving = true
        adapter.notifyItemChanged(position)

        ApiClient.deleteDevice(
            context = this,
            deviceId = targetId,
            onSuccess = {
                if (isFinishing || isDestroyed) return@deleteDevice
                msg.isSaving = false
                msg.isCompleted = true
                adapter.notifyItemChanged(position)
                loadPropertyContext()

                val gpio = existing?.gpioPin ?: action.device.gpioPin
                val isElec = existing?.isElectronic() ?: (action.device.category == "electronics")
                if (isElec && gpio > 0L && esp32Id.isNotBlank()) {
                    MqttManager.publish(MqttManager.provisionTopic(esp32Id, targetId), "", retain = true)
                    MqttManager.publish(MqttManager.ackTopic(esp32Id, targetId), "", retain = true)
                    MqttManager.publish(
                        MqttManager.removeTopic(esp32Id, targetId),
                        MqttManager.buildRemovePayload(targetId, gpio.toInt())
                    )
                }
                Toast.makeText(this, "Đã xóa ${action.device.name}!", Toast.LENGTH_SHORT).show()
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@deleteDevice
                msg.isSaving = false
                adapter.notifyItemChanged(position)
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun openDeviceForm(position: Int, msg: AiChatMessage) {
        val action = msg.proposedAction ?: return
        if (action.type == "DELETE_DEVICE" || action.type == "SEND_NOTIFICATION") return

        val roomId = action.roomId.ifBlank { focusedRoomId }
        val roomObj = allRooms.find { it.id == roomId }
        val currentUser = SessionManager.getCurrentUser(this)
        pendingProposedPosition = position

        val existingId = when {
            msg.isCompleted && msg.savedDeviceId.isNotBlank() -> msg.savedDeviceId
            action.type == "UPDATE_DEVICE" && action.targetDeviceId.isNotBlank() -> action.targetDeviceId
            else -> ""
        }

        val intent = Intent(this, AddItemActivity::class.java).apply {
            putExtra("USER_ID", currentUser?.uid.orEmpty())
            putExtra("ROOM_ID", roomId)
            putExtra("ESP32_ID", action.esp32Id.ifBlank { roomObj?.esp32Id.orEmpty() })
            putExtra("OWNER_TYPE", "room")

            if (existingId.isNotBlank()) {
                putExtra("DEVICE_ID", existingId)
            } else {
                val proposed = action.device
                putExtra("PREFILL_NAME", proposed.name)
                putExtra("PREFILL_CATEGORY", proposed.categoryDisplay)
                putExtra("PREFILL_PRICE", proposed.purchasePrice)
                putExtra("PREFILL_GPIO", proposed.gpioPin)
                putExtra("PREFILL_STATUS", proposed.status)
                putExtra("PREFILL_NOTE", proposed.note)
            }
        }
        addOrEditItemLauncher.launch(intent)
    }

    private fun showSentNotificationsDialog() {
        ApiClient.getNotifications(
            context = this,
            onSuccess = { list, _ ->
                if (isFinishing || isDestroyed) return@getNotifications
                if (list.isEmpty()) {
                    Toast.makeText(this, "Chưa có thông báo nào được gửi", Toast.LENGTH_SHORT).show()
                    return@getNotifications
                }
                val sdf = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
                val labels = list.map { n ->
                    val timeStr = if (n.createdAt > 0L) sdf.format(Date(n.createdAt)) else ""
                    "${n.title}\n${n.targetLabel} · Đã đọc ${n.readCount}/${n.recipientCount} · $timeStr"
                }.toTypedArray()

                MaterialAlertDialogBuilder(this)
                    .setTitle("Thông báo đã gửi (${list.size})")
                    .setItems(labels) { _, idx ->
                        showSentNotificationDetailDialog(list[idx])
                    }
                    .setPositiveButton("Đóng", null)
                    .show()
            },
            onError = { err ->
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun showSentNotificationDetailDialog(notif: NotificationModel) {
        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        val timeStr = if (notif.createdAt > 0L) sdf.format(Date(notif.createdAt)) else ""
        val detail = "Đối tượng: ${notif.targetLabel}\n" +
            "Phân loại: ${notif.getCategoryDisplay()}\n" +
            "Thời gian: $timeStr\n" +
            "Đã đọc: ${notif.readCount}/${notif.recipientCount}\n\n" +
            notif.message

        MaterialAlertDialogBuilder(this)
            .setTitle(notif.title)
            .setMessage(detail)
            .setPositiveButton("Đóng", null)
            .setNeutralButton("Copy") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Thong bao", "${notif.title}\n\n${notif.message}"))
                Toast.makeText(this, "Đã sao chép nội dung thông báo!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Thu hồi / Xóa") { _, _ ->
                ApiClient.deleteNotification(
                    context = this,
                    notificationId = notif.id,
                    onSuccess = {
                        Toast.makeText(this, "Đã thu hồi thông báo", Toast.LENGTH_SHORT).show()
                    },
                    onError = { err ->
                        Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
                    }
                )
            }
            .show()
    }

    private fun showAiStatusDialog() {
        ApiClient.getAiStatus(
            context = this,
            onSuccess = { json ->
                if (isFinishing || isDestroyed) return@getAiStatus
                val providers = json.optJSONArray("providers")
                val sb = StringBuilder()
                sb.append("File cấu hình: ").append(json.optString("configFile", ".env.ai")).append("\n")
                sb.append("Thứ tự fallback: ").append(json.optJSONArray("providerOrder")?.join(", ")?.replace("\"", "")).append("\n\n")

                if (providers != null) {
                    for (i in 0 until providers.length()) {
                        val p = providers.optJSONObject(i) ?: continue
                        val state = when {
                            !p.optBoolean("enabled", false) -> "Đang tắt"
                            p.optBoolean("configured", false) -> "Sẵn sàng"
                            else -> "Thiếu API Key"
                        }
                        sb.append("• ${p.optString("id").uppercase()} (${p.optString("name")}): $state\n")
                        sb.append("  Model: ${p.optString("model")}\n")
                        sb.append("  URL: ${p.optString("baseUrl")}\n\n")
                    }
                }
                sb.append("Chỉnh sửa trực tiếp trong file .env.ai ở thư mục dự án (không cần build lại APK).")

                MaterialAlertDialogBuilder(this)
                    .setTitle("Trạng thái AI Gateway (.env.ai)")
                    .setMessage(sb.toString().trim())
                    .setPositiveButton("Đóng", null)
                    .show()
            },
            onError = { err ->
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun setSendingState(sending: Boolean) {
        isSending = sending
        binding.btnSendAdminAi.isEnabled = !sending
        binding.layoutAdminAiTyping.visibility = if (sending) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        super.onDestroy()
        RealtimeClient.removeListener(realtimeListener)
    }
}
