package com.example.doan20.admin

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.doan20.R
import com.example.doan20.auth.LoginActivity
import com.example.doan20.chat.ChatConversationActivity
import com.example.doan20.checklist.DeviceInspectionActivity
import com.example.doan20.checklist.RentChecklistActivity
import com.example.doan20.databinding.ActivityAdminRoomDetailBinding
import com.example.doan20.model.DeviceModel
import com.example.doan20.model.RoomModel
import com.example.doan20.model.UserModel
import com.example.doan20.network.ApiClient
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.user.AddItemActivity
import com.example.doan20.user.ItemDetailActivity
import com.example.doan20.utils.MqttManager
import com.example.doan20.utils.SmartRoomCardHelper
import com.example.doan20.utils.UiHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

class AdminRoomDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminRoomDetailBinding
    private lateinit var deviceAdapter: AdminDeviceAdapter

    private var roomId: String = ""
    private var currentRoom: RoomModel? = null
    private val roomDevices = mutableListOf<DeviceModel>()
    private var showBrokenOnly = false
    private var activeMqttTargetId: String = ""

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, _ ->
        when (eventType) {
            "rooms_changed", "devices_changed", "users_changed", "smart_room_updated", "rent_changed" -> loadRoomDetail()
        }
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
        binding = ActivityAdminRoomDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarPadding(binding.root)

        roomId = intent.getStringExtra("ROOM_ID").orEmpty()
        val initialRoomName = intent.getStringExtra("ROOM_NAME").orEmpty()
        if (roomId.isBlank()) {
            finish()
            return
        }
        binding.tvHeaderRoomTitle.text = initialRoomName.ifBlank { "Chi tiết phòng" }

        setupRecyclerView()
        setupListeners()
        RealtimeClient.addListener(realtimeListener)
        loadRoomDetail()
    }

    override fun onResume() {
        super.onResume()
        loadRoomDetail()
    }

    private fun setupRecyclerView() {
        deviceAdapter = AdminDeviceAdapter(
            deviceList = emptyList(),
            onItemClick = { device ->
                val intent = Intent(this, ItemDetailActivity::class.java).apply {
                    putExtra("DEVICE_ID", device.id)
                    putExtra("USER_ID", device.userId)
                    putExtra("ESP32_ID", currentRoom?.esp32Id.orEmpty())
                    putExtra("IS_ADMIN", true)
                    putExtra("OWNER_NAME", currentRoom?.roomName ?: "Tài sản phòng")
                    putExtra("OWNER_EMAIL", "Mã phòng: ${currentRoom?.roomCode.orEmpty()}")
                }
                startActivity(intent)
            },
            onSwitchToggle = { device, isChecked ->
                val prev = device.isOn
                device.isOn = isChecked
                val actionName = if (isChecked) "Bật" else "Tắt"
                Toast.makeText(this, "Đã $actionName ${device.name}", Toast.LENGTH_SHORT).show()

                ApiClient.toggleDevice(
                    context = this,
                    deviceId = device.id,
                    isOn = isChecked,
                    onSuccess = {},
                    onError = { err ->
                        device.isOn = prev
                        refreshDeviceList()
                        Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                    }
                )

                val esp = currentRoom?.esp32Id.orEmpty()
                if (esp.isNotBlank()) {
                    val payload = MqttManager.buildSwitchPayload(device.id, isChecked, device.gpioPin.toInt())
                    MqttManager.publish(MqttManager.switchTopic(esp, device.id), payload)
                }
            }
        )

        binding.rvRoomDevices.apply {
            layoutManager = LinearLayoutManager(this@AdminRoomDetailActivity)
            adapter = deviceAdapter
            isNestedScrollingEnabled = false
        }
    }

    private fun setupListeners() {
        binding.ivBack.setOnClickListener { finish() }

        binding.btnRoomGroupChat.setOnClickListener {
            val room = currentRoom
            val targetRoomId = room?.id ?: roomId
            val targetTitle = "Nhóm ${room?.roomName ?: binding.tvHeaderRoomTitle.text}"
            val subtitle = if (room != null) "${room.occupantCount} cư dân & Chủ nhà" else "Nhóm chat phòng"
            val intent = Intent(this, ChatConversationActivity::class.java).apply {
                putExtra(ChatConversationActivity.EXTRA_CONVERSATION_ID, "room:$targetRoomId")
                putExtra(ChatConversationActivity.EXTRA_TITLE, targetTitle)
                putExtra(ChatConversationActivity.EXTRA_SUBTITLE, subtitle)
                putExtra(ChatConversationActivity.EXTRA_TYPE, "room")
            }
            startActivity(intent)
        }

        binding.btnRoomAiChat.setOnClickListener {
            val room = currentRoom
            val intent = Intent(this, AdminAiChatActivity::class.java).apply {
                putExtra("ROOM_ID", room?.id ?: roomId)
                putExtra("ROOM_NAME", room?.roomName ?: binding.tvHeaderRoomTitle.text.toString())
            }
            startActivity(intent)
        }

        binding.btnAddRoomDevice.setOnClickListener {
            val room = currentRoom ?: return@setOnClickListener
            val intent = Intent(this, AddItemActivity::class.java).apply {
                putExtra("ROOM_ID", room.id)
                putExtra("OWNER_TYPE", "room")
                putExtra("ESP32_ID", room.esp32Id)
            }
            startActivity(intent)
        }

        binding.btnEditRoom.setOnClickListener { showEditRoomDialog() }

        binding.btnDeleteRoom.setOnClickListener {
            val room = currentRoom ?: return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setTitle("Xóa ${room.roomName}?")
                .setMessage("Cư dân trong phòng sẽ chuyển về trạng thái Chờ xếp phòng, và toàn bộ tài sản phòng sẽ bị xóa.")
                .setPositiveButton("Xóa phòng") { _, _ ->
                    ApiClient.deleteRoom(
                        context = this,
                        roomId = room.id,
                        onSuccess = {
                            Toast.makeText(this, "Đã xóa ${room.roomName}", Toast.LENGTH_SHORT).show()
                            finish()
                        },
                        onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
                    )
                }
                .setNegativeButton("Hủy", null)
                .show()
        }

        binding.btnAssignOccupant.setOnClickListener { showAssignOccupantDialog() }

        binding.tvToggleBrokenOnly.setOnClickListener {
            showBrokenOnly = !showBrokenOnly
            binding.tvToggleBrokenOnly.text = if (showBrokenOnly) "Xem tất cả" else "Lọc đồ hỏng"
            refreshDeviceList()
        }

        binding.cardRoomRentStatus.setOnClickListener {
            val intent = Intent(this, RentChecklistActivity::class.java).apply {
                putExtra("ROOM_ID", roomId)
            }
            startActivity(intent)
        }

        binding.btnRoomInspectionChecklist.setOnClickListener {
            val intent = Intent(this, DeviceInspectionActivity::class.java).apply {
                putExtra("ROOM_ID", roomId)
                putExtra("ROOM_NAME", currentRoom?.roomName.orEmpty())
            }
            startActivity(intent)
        }
    }

    private fun loadRoomDetail() {
        ApiClient.getRoomDetail(
            context = this,
            roomId = roomId,
            onSuccess = { detail ->
                if (isFinishing || isDestroyed) return@getRoomDetail
                currentRoom = detail.room
                roomDevices.clear()
                roomDevices.addAll(detail.devices)
                bindRoom(detail.room)
                refreshDeviceList()
                setupMqttSync(detail.room.esp32Id)
                loadRoomRentSummary()
            },
            onError = { err ->
                Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                if (err.statusCode == 404) finish()
            }
        )
    }

    private fun loadRoomRentSummary() {
        ApiClient.getRentChecklists(
            context = this,
            roomId = roomId,
            onSuccess = { monthKey, _, items, _ ->
                if (isFinishing || isDestroyed) return@getRentChecklists
                val rent = items.firstOrNull()
                if (rent == null) {
                    binding.tvRoomRentSummary.text = "Chưa tạo kỳ $monthKey (chạm để tạo/quản lý)"
                    binding.tvRoomRentBadge.text = "Chưa tạo"
                    binding.tvRoomRentBadge.setBackgroundResource(R.drawable.bg_badge_category)
                    binding.tvRoomRentBadge.setTextColor(Color.parseColor("#64748B"))
                } else {
                    binding.tvRoomRentSummary.text =
                        "${rent.getMonthDisplay()}: ${rent.getFormattedAmount()} · Hạn ${rent.getDueDateDisplay()}"
                    binding.tvRoomRentBadge.text = rent.getStatusLabel()
                    when {
                        rent.isPaid -> {
                            binding.tvRoomRentBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
                            binding.tvRoomRentBadge.setTextColor(Color.parseColor("#16A34A"))
                        }
                        rent.isOverdue -> {
                            binding.tvRoomRentBadge.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                            binding.tvRoomRentBadge.setTextColor(Color.parseColor("#DC2626"))
                        }
                        else -> {
                            binding.tvRoomRentBadge.setBackgroundResource(R.drawable.bg_badge_category)
                            binding.tvRoomRentBadge.setTextColor(Color.parseColor("#2563EB"))
                        }
                    }
                }
            },
            onError = {}
        )
    }

    private fun bindRoom(room: RoomModel) {
        binding.tvHeaderRoomTitle.text = room.roomName
        binding.tvRoomDetailName.text = room.roomName
        val floorText = if (room.floor.isNotBlank()) "${room.floor} · " else ""
        binding.tvRoomDetailMeta.text =
            "${floorText}${room.getFormattedPrice()} · Mã mời: ${room.roomCode}"

        val espLabel = if (room.esp32Id.isNotBlank()) room.esp32Id else "Chưa gắn"
        binding.tvRoomDetailEsp32.text =
            "ESP32: $espLabel · ${room.getStatusDisplay()} (${room.occupantCount}/${room.capacity} người)"

        binding.tvOccupantsHeader.text = "Cư dân trong phòng (${room.occupantCount}/${room.capacity})"
        renderOccupants(room.occupants)

        val total = roomDevices.size
        val active = roomDevices.count { it.isActive() }
        val broken = roomDevices.count { it.isBroken() }
        binding.tvDetailTotalDevices.text = total.toString()
        binding.tvDetailActiveDevices.text = active.toString()
        binding.tvDetailBrokenDevices.text = broken.toString()

        SmartRoomCardHelper.bind(this, binding.smartRoomCard, room) { updatedSmart ->
            if (updatedSmart != null) {
                currentRoom = room.copy(smartStatus = updatedSmart)
                bindRoom(currentRoom!!)
            }
        }
    }

    private fun renderOccupants(occupants: List<UserModel>) {
        binding.layoutOccupantsContainer.removeAllViews()
        if (occupants.isEmpty()) {
            val tvEmpty = TextView(this).apply {
                text = "Phòng hiện chưa có người thuê nào"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 13f
                setPadding(8, 12, 8, 12)
            }
            binding.layoutOccupantsContainer.addView(tvEmpty)
            return
        }

        val dp = resources.displayMetrics.density
        for (user in occupants) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundResource(R.drawable.bg_card_white)
                val pad = (12 * dp).toInt()
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                gravity = android.view.Gravity.CENTER_VERTICAL
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvName = TextView(this).apply {
                text = "${user.fullName} (${user.userCode})"
                setTextColor(Color.parseColor("#17243B"))
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            val phonePart = if (user.phone.isNotBlank()) " · ${user.phone}" else ""
            val tvSub = TextView(this).apply {
                text = "${user.email}$phonePart"
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
            }
            info.addView(tvName)
            info.addView(tvSub)

            val btnChat = TextView(this).apply {
                text = "Nhắn"
                setTextColor(Color.parseColor("#2563EB"))
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                val pH = (10 * dp).toInt()
                val pV = (6 * dp).toInt()
                setPadding(pH, pV, pH, pV)
                setOnClickListener {
                    openDirectChatWithTenant(user)
                }
            }

            val btnRemove = TextView(this).apply {
                text = "Gỡ"
                setTextColor(Color.parseColor("#DC2626"))
                textSize = 13f
                setTypeface(null, android.graphics.Typeface.BOLD)
                val pH = (12 * dp).toInt()
                val pV = (6 * dp).toInt()
                setPadding(pH, pV, pH, pV)
                setOnClickListener {
                    confirmRemoveOccupant(user)
                }
            }

            row.addView(info)
            row.addView(btnChat)
            row.addView(btnRemove)
            binding.layoutOccupantsContainer.addView(row)
        }
    }

    private fun openDirectChatWithTenant(user: UserModel) {
        ApiClient.openDirectChat(
            context = this,
            peerUid = user.uid,
            onSuccess = { conv ->
                if (!isFinishing && !isDestroyed) {
                    ChatConversationActivity.launch(this, conv)
                }
            },
            onError = { err ->
                Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun confirmRemoveOccupant(user: UserModel) {
        val room = currentRoom ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle("Gỡ ${user.fullName} khỏi ${room.roomName}?")
            .setMessage("Người thuê sẽ chuyển về trạng thái Chờ xếp phòng.")
            .setPositiveButton("Gỡ khỏi phòng") { _, _ ->
                ApiClient.removeUserFromRoom(
                    context = this,
                    roomId = room.id,
                    userId = user.uid,
                    onSuccess = {
                        Toast.makeText(this, "Đã gỡ ${user.fullName} khỏi phòng", Toast.LENGTH_SHORT).show()
                        loadRoomDetail()
                    },
                    onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showAssignOccupantDialog() {
        val room = currentRoom ?: return
        ApiClient.getTenants(
            context = this,
            onSuccess = { tenants ->
                val available = tenants.filter { it.roomId != room.id }
                if (available.isEmpty()) {
                    Toast.makeText(this, "Không có người thuê nào khả dụng để xếp thêm", Toast.LENGTH_SHORT).show()
                    return@getTenants
                }
                AdminPickerHelper.showTenantPickerSheet(
                    context = this,
                    title = "Xếp khách vào ${room.roomName}",
                    subtitle = "Sĩ số hiện tại: ${room.occupantCount}/${room.capacity} người",
                    tenants = available,
                    actionLabel = "Chọn"
                ) { picked ->
                    ApiClient.assignUserToRoom(
                        context = this,
                        roomId = room.id,
                        userId = picked.uid,
                        onSuccess = {
                            Toast.makeText(this, "Đã xếp ${picked.fullName} vào ${room.roomName}", Toast.LENGTH_SHORT).show()
                            loadRoomDetail()
                        },
                        onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
                    )
                }
            },
            onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show() }
        )
    }

    private fun showEditRoomDialog() {
        val room = currentRoom ?: return
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val etName = EditText(this).apply { setText(room.roomName); hint = "Tên phòng *" }
        val etFloor = EditText(this).apply { setText(room.floor); hint = "Tầng" }
        val etPrice = EditText(this).apply {
            setText(room.price.toString())
            hint = "Giá thuê/tháng"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val etCapacity = EditText(this).apply {
            setText(room.capacity.toString())
            hint = "Sức chứa tối đa"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val etEsp32 = EditText(this).apply {
            setText(room.esp32Id)
            hint = "Mã ESP32 (6 ký tự MAC, vd: E2F398)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        val etCode = EditText(this).apply {
            setText(room.roomCode)
            hint = "Mã mời phòng"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }

        listOf(etName, etFloor, etPrice, etCapacity, etEsp32, etCode).forEach { container.addView(it) }

        MaterialAlertDialogBuilder(this)
            .setTitle("Chỉnh sửa ${room.roomName}")
            .setView(container)
            .setPositiveButton("Lưu") { _, _ ->
                val esp = MqttManager.normalizeEsp32Id(etEsp32.text.toString())
                if (etEsp32.text.toString().isNotBlank() && !MqttManager.isValidEsp32Code(esp)) {
                    Toast.makeText(this, "Mã ESP32 phải gồm 6 ký tự hex (vd: E2F398)", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                ApiClient.updateRoom(
                    context = this,
                    roomId = room.id,
                    roomName = etName.text.toString().trim(),
                    floor = etFloor.text.toString().trim(),
                    price = etPrice.text.toString().toLongOrNull() ?: room.price,
                    capacity = etCapacity.text.toString().toIntOrNull() ?: room.capacity,
                    status = room.status,
                    esp32Id = esp,
                    roomCode = etCode.text.toString().trim(),
                    onSuccess = {
                        Toast.makeText(this, "Đã cập nhật thông tin phòng", Toast.LENGTH_SHORT).show()
                        loadRoomDetail()
                    },
                    onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun refreshDeviceList() {
        val list = if (showBrokenOnly) roomDevices.filter { it.isBroken() } else roomDevices
        deviceAdapter.updateData(list)
        if (list.isEmpty()) {
            binding.tvEmptyRoomDevices.visibility = View.VISIBLE
            binding.rvRoomDevices.visibility = View.GONE
            binding.tvEmptyRoomDevices.text = if (showBrokenOnly) {
                "Không có tài sản phòng nào bị hỏng"
            } else {
                "Phòng này chưa có tài sản chung nào"
            }
        } else {
            binding.tvEmptyRoomDevices.visibility = View.GONE
            binding.rvRoomDevices.visibility = View.VISIBLE
        }
    }

    private fun setupMqttSync(esp32Id: String) {
        val targetId = MqttManager.normalizeEsp32Id(esp32Id)
        if (targetId.isBlank() || targetId == activeMqttTargetId) return
        if (activeMqttTargetId.isNotBlank()) {
            MqttManager.unsubscribe(MqttManager.stateWildcardTopic(activeMqttTargetId))
        }
        activeMqttTargetId = targetId
        val adminPrefix = SessionManager.getCurrentUser(this)?.uid ?: "admin"
        MqttManager.connect(clientIdPrefix = adminPrefix)
        MqttManager.subscribe(MqttManager.stateWildcardTopic(targetId)) { topic, payload ->
            val parts = topic.split("/")
            if (parts.size >= 5) {
                val deviceId = parts[3]
                val isOn = MqttManager.parseSwitchState(payload)
                runOnUiThread {
                    val target = roomDevices.find { it.id == deviceId }
                    if (target != null && target.isOn != isOn) {
                        target.isOn = isOn
                        refreshDeviceList()
                        ApiClient.toggleDevice(this, deviceId, isOn, onSuccess = {}, onError = {})
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        RealtimeClient.removeListener(realtimeListener)
        if (activeMqttTargetId.isNotBlank()) {
            MqttManager.unsubscribe(MqttManager.stateWildcardTopic(activeMqttTargetId))
        }
    }
}
