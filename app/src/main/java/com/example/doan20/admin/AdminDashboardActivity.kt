package com.example.doan20.admin

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.doan20.R
import com.example.doan20.auth.LoginActivity
import com.example.doan20.databinding.ActivityAdminDashboardBinding
import com.example.doan20.model.RoomModel
import com.example.doan20.model.UserModel
import com.example.doan20.network.ApiClient
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.utils.MqttManager
import com.example.doan20.utils.UiHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

class AdminDashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminDashboardBinding
    private lateinit var roomAdapter: AdminRoomAdapter

    private val allRooms = mutableListOf<RoomModel>()
    private val unassignedUsers = mutableListOf<UserModel>()
    private var filteredRooms = mutableListOf<RoomModel>()
    private var activeFilter: String = "all" // all | occupied | empty | power_on | broken

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, _ ->
        when (eventType) {
            "rooms_changed", "devices_changed", "users_changed" -> loadRoomsOverview()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val currentUser = SessionManager.getCurrentUser(this)
        if (!SessionManager.isLoggedIn(this) || currentUser == null || !currentUser.isAdmin()) {
            redirectToLogin()
            return
        }

        enableEdgeToEdge()
        binding = ActivityAdminDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarPadding(binding.root)

        setupRecyclerView()
        setupSearchAndFilters()
        setupActions()

        RealtimeClient.addListener(realtimeListener)
        RealtimeClient.connect(this)
        loadRoomsOverview()
    }

    override fun onResume() {
        super.onResume()
        loadRoomsOverview()
    }

    private fun setupRecyclerView() {
        roomAdapter = AdminRoomAdapter(filteredRooms) { room ->
            val intent = Intent(this, AdminRoomDetailActivity::class.java).apply {
                putExtra("ROOM_ID", room.id)
                putExtra("ROOM_NAME", room.roomName)
            }
            startActivity(intent)
        }

        binding.rvRooms.apply {
            layoutManager = LinearLayoutManager(this@AdminDashboardActivity)
            adapter = roomAdapter
        }
    }

    private fun setupSearchAndFilters() {
        binding.etSearchRoom.doAfterTextChanged {
            applyFilters()
        }

        binding.chipGroupRoomFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.chipFilterAll
            activeFilter = when (id) {
                R.id.chipFilterOccupied -> "occupied"
                R.id.chipFilterEmpty -> "empty"
                R.id.chipFilterPowerOn -> "power_on"
                R.id.chipFilterBroken -> "broken"
                else -> "all"
            }
            applyFilters()
        }
    }

    private fun setupActions() {
        binding.btnAddRoom.setOnClickListener { showCreateRoomDialog() }
        binding.btnCreateTenant.setOnClickListener { showCreateTenantDialog() }
        binding.btnPendingTenants.setOnClickListener { showPendingTenantsDialog() }
        binding.btnAdminAiStatus.setOnClickListener { showAiStatusDialog() }
        binding.btnAdminLogout.setOnClickListener { confirmLogout() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                confirmLogout()
            }
        })
    }

    private fun loadRoomsOverview() {
        ApiClient.getRoomsOverview(
            context = this,
            onSuccess = { overview ->
                if (isFinishing || isDestroyed) return@getRoomsOverview
                allRooms.clear()
                allRooms.addAll(overview.rooms)
                unassignedUsers.clear()
                unassignedUsers.addAll(overview.unassignedUsers)
                updateStatsAndList()
            },
            onError = { err ->
                if (err.statusCode == 401 || err.statusCode == 403) {
                    redirectToLogin()
                } else {
                    Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private fun updateStatsAndList() {
        val totalRooms = allRooms.size
        val occupiedRooms = allRooms.count { !it.isEmptyRoom() }
        val emptyRooms = totalRooms - occupiedRooms

        val totalRoomDevices = allRooms.sumOf { it.totalDevices }
        val totalOnDevices = allRooms.sumOf { it.onDevices }
        val totalBrokenDevices = allRooms.sumOf { it.brokenDevices }

        binding.tvTotalRooms.text = totalRooms.toString()
        binding.tvRoomSubtext.text = "$occupiedRooms đang ở · $emptyRooms trống"
        binding.tvTotalDevices.text = totalRoomDevices.toString()
        binding.tvDeviceSubtext.text = "$totalOnDevices đang bật · $totalBrokenDevices hỏng"
        binding.btnPendingTenants.text = "Chờ xếp (${unassignedUsers.size})"

        applyFilters()
    }

    private fun applyFilters() {
        val query = binding.etSearchRoom.text?.toString()?.trim()?.lowercase().orEmpty()

        filteredRooms = allRooms.filter { room ->
            val matchesFilter = when (activeFilter) {
                "occupied" -> !room.isEmptyRoom()
                "empty" -> room.isEmptyRoom()
                "power_on" -> room.hasPowerOn()
                "broken" -> room.hasBrokenDevice()
                else -> true
            }

            val matchesQuery = query.isBlank() ||
                room.roomName.lowercase().contains(query) ||
                room.roomCode.lowercase().contains(query) ||
                room.floor.lowercase().contains(query) ||
                room.esp32Id.lowercase().contains(query) ||
                room.occupants.any { it.fullName.lowercase().contains(query) }

            matchesFilter && matchesQuery
        }.toMutableList()

        roomAdapter.updateData(filteredRooms)
        binding.tvRoomCountBadge.text = "${filteredRooms.size} phòng"

        if (filteredRooms.isEmpty()) {
            binding.layoutEmptyRooms.visibility = View.VISIBLE
            binding.rvRooms.visibility = View.GONE
            binding.tvEmptyRooms.text = if (allRooms.isEmpty()) {
                "Chưa có phòng nào. Bấm '+ Phòng' để tạo mới."
            } else {
                "Không tìm thấy phòng phù hợp"
            }
        } else {
            binding.layoutEmptyRooms.visibility = View.GONE
            binding.rvRooms.visibility = View.VISIBLE
        }
    }

    private fun showCreateRoomDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val etName = EditText(this).apply { hint = "Tên phòng (vd: Phòng 201) *" }
        val etFloor = EditText(this).apply { hint = "Tầng (vd: Tầng 2)" }
        val etPrice = EditText(this).apply {
            hint = "Giá thuê/tháng (vd: 3000000)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val etCapacity = EditText(this).apply {
            hint = "Sức chứa tối đa (mặc định 2)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("2")
        }
        val etEsp32 = EditText(this).apply {
            hint = "Mã ESP32 phòng (6 ký tự MAC, vd: E2F398)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        val etCode = EditText(this).apply {
            hint = "Mã mời phòng (để trống sẽ tự tạo)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }

        listOf(etName, etFloor, etPrice, etCapacity, etEsp32, etCode).forEach { container.addView(it) }

        MaterialAlertDialogBuilder(this)
            .setTitle("Thêm phòng mới")
            .setView(container)
            .setPositiveButton("Tạo phòng") { _, _ ->
                val name = etName.text.toString().trim()
                if (name.isBlank()) {
                    Toast.makeText(this, "Vui lòng nhập tên phòng", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val esp = MqttManager.normalizeEsp32Id(etEsp32.text.toString())
                if (etEsp32.text.toString().isNotBlank() && !MqttManager.isValidEsp32Code(esp)) {
                    Toast.makeText(this, "Mã ESP32 phải gồm 6 ký tự hex (vd: E2F398)", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                ApiClient.createRoom(
                    context = this,
                    roomName = name,
                    floor = etFloor.text.toString().trim(),
                    price = etPrice.text.toString().toLongOrNull() ?: 0L,
                    capacity = etCapacity.text.toString().toIntOrNull() ?: 2,
                    esp32Id = esp,
                    roomCode = etCode.text.toString().trim(),
                    onSuccess = { created ->
                        Toast.makeText(this, "Đã tạo ${created.roomName} (Mã: ${created.roomCode})", Toast.LENGTH_SHORT).show()
                        loadRoomsOverview()
                    },
                    onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showCreateTenantDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val etName = EditText(this).apply { hint = "Họ và tên khách thuê *" }
        val etEmail = EditText(this).apply {
            hint = "Email đăng nhập *"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val etPass = EditText(this).apply {
            hint = "Mật khẩu (>= 6 ký tự) *"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val etPhone = EditText(this).apply {
            hint = "Số điện thoại"
            inputType = InputType.TYPE_CLASS_PHONE
        }

        val tvRoomLabel = TextView(this).apply {
            text = "Xếp ngay vào phòng (tùy chọn):"
            setPadding(4, 16, 4, 4)
        }
        val roomOptions = mutableListOf("Chưa xếp phòng" to "")
        allRooms.forEach { room ->
            roomOptions.add("${room.roomName} (${room.occupantCount}/${room.capacity})" to room.id)
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@AdminDashboardActivity,
                android.R.layout.simple_spinner_dropdown_item,
                roomOptions.map { it.first }
            )
        }

        container.addView(etName)
        container.addView(etEmail)
        container.addView(etPass)
        container.addView(etPhone)
        container.addView(tvRoomLabel)
        container.addView(spinner)

        MaterialAlertDialogBuilder(this)
            .setTitle("Tạo tài khoản Người thuê")
            .setMessage("Tài khoản tạo mới luôn mang quyền user (Người thuê) và không làm đăng xuất phiên Chủ nhà.")
            .setView(container)
            .setPositiveButton("Tạo tài khoản") { _, _ ->
                val selectedRoomId = roomOptions.getOrNull(spinner.selectedItemPosition)?.second.orEmpty()
                ApiClient.createTenant(
                    context = this,
                    fullName = etName.text.toString().trim(),
                    email = etEmail.text.toString().trim(),
                    password = etPass.text.toString(),
                    phone = etPhone.text.toString().trim(),
                    roomId = selectedRoomId,
                    onSuccess = { created ->
                        Toast.makeText(this, "Đã tạo tài khoản ${created.fullName}", Toast.LENGTH_SHORT).show()
                        loadRoomsOverview()
                    },
                    onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showPendingTenantsDialog() {
        if (unassignedUsers.isEmpty()) {
            Toast.makeText(this, "Hiện không có người thuê nào chờ xếp phòng", Toast.LENGTH_SHORT).show()
            return
        }
        if (allRooms.isEmpty()) {
            Toast.makeText(this, "Hãy tạo phòng trước khi xếp người thuê", Toast.LENGTH_SHORT).show()
            return
        }

        val labels = unassignedUsers.map { "${it.fullName} (${it.email})" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Người thuê chờ xếp phòng (${unassignedUsers.size})")
            .setItems(labels) { _, which ->
                val selectedUser = unassignedUsers[which]
                showPickRoomForUserDialog(selectedUser)
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun showPickRoomForUserDialog(user: UserModel) {
        val roomLabels = allRooms.map {
            "${it.roomName} (${it.occupantCount}/${it.capacity} người)"
        }.toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle("Xếp phòng cho ${user.fullName}")
            .setItems(roomLabels) { _, idx ->
                val room = allRooms[idx]
                ApiClient.assignUserToRoom(
                    context = this,
                    roomId = room.id,
                    userId = user.uid,
                    onSuccess = {
                        Toast.makeText(this, "Đã xếp ${user.fullName} vào ${room.roomName}", Toast.LENGTH_SHORT).show()
                        loadRoomsOverview()
                    },
                    onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun showAiStatusDialog() {
        ApiClient.getAiStatus(
            context = this,
            onSuccess = { json ->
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

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Đăng xuất Chủ nhà")
            .setMessage("Bạn có chắc chắn muốn đăng xuất khỏi tài khoản Chủ nhà không?")
            .setPositiveButton("Đăng xuất") { _, _ ->
                redirectToLogin(clearSession = true)
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun redirectToLogin(clearSession: Boolean = false) {
        if (clearSession) {
            RealtimeClient.removeListener(realtimeListener)
            RealtimeClient.disconnect()
            SessionManager.clear(this)
            MqttManager.disconnect()
        }
        val intent = Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        RealtimeClient.removeListener(realtimeListener)
        if (isFinishing) {
            RealtimeClient.disconnect()
        }
    }
}
