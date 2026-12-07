package com.example.doan20.user

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.example.doan20.R
import com.example.doan20.databinding.ActivityItemDetailBinding
import com.example.doan20.model.DeviceInspectionModel
import com.example.doan20.model.DeviceModel
import com.example.doan20.network.ApiClient
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.utils.InspectionDialogHelper
import com.example.doan20.utils.MqttManager
import com.example.doan20.utils.UiHelper
import com.example.doan20.utils.applyDeviceStatusBadge
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

class ItemDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityItemDetailBinding

    private var deviceId: String = ""
    private var userId: String = ""
    private var esp32Id: String = ""
    private var isAdmin: Boolean = false
    private var ownerName: String = ""
    private var ownerEmail: String = ""

    private var currentDevice: DeviceModel? = null

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, _ ->
        if (eventType == "devices_changed") {
            loadDevice()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityItemDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarPadding(binding.root)

        val sessionUser = SessionManager.getCurrentUser(this)
        deviceId = intent.getStringExtra("DEVICE_ID").orEmpty()
        userId = intent.getStringExtra("USER_ID").orEmpty().ifBlank { sessionUser?.uid.orEmpty() }
        esp32Id = MqttManager.normalizeEsp32Id(
            intent.getStringExtra("ESP32_ID").orEmpty().ifBlank { sessionUser?.esp32Id.orEmpty() }
        )
        isAdmin = sessionUser?.isAdmin() ?: intent.getBooleanExtra("IS_ADMIN", false)
        ownerName = intent.getStringExtra("OWNER_NAME").orEmpty()
        ownerEmail = intent.getStringExtra("OWNER_EMAIL").orEmpty()

        if (deviceId.isBlank()) {
            finish()
            return
        }

        setupOwnerUI()
        setupListeners()
        RealtimeClient.addListener(realtimeListener)
        loadDevice()
    }

    override fun onResume() {
        super.onResume()
        loadDevice()
    }

    private fun setupOwnerUI() {
        if (isAdmin) {
            binding.tvDetailTitle.text = "Chi tiết tài sản phòng"
            binding.layoutOwnerSection.visibility = View.VISIBLE
            binding.tvOwnerName.text = ownerName.ifBlank { "Tài sản phòng" }
            binding.tvOwnerEmail.text = ownerEmail
            binding.tvOwnerInitials.text = getInitials(ownerName)
            binding.tvOwnerLoginDate.visibility = View.GONE
        } else {
            binding.tvDetailTitle.text = "Chi tiết vật dụng"
            binding.layoutOwnerSection.visibility = View.GONE
        }
    }

    private fun setupListeners() {
        binding.btnBack.setOnClickListener { finish() }

        binding.btnEdit.setOnClickListener {
            val dev = currentDevice ?: return@setOnClickListener
            val intent = Intent(this, AddItemActivity::class.java).apply {
                putExtra("DEVICE_ID", dev.id)
                putExtra("USER_ID", dev.userId.ifBlank { userId })
                putExtra("ROOM_ID", dev.roomId)
                putExtra("OWNER_TYPE", dev.ownerType)
                putExtra("ESP32_ID", esp32Id)
            }
            startActivity(intent)
        }

        binding.btnDelete.setOnClickListener {
            showDeleteConfirmDialog()
        }

        binding.btnReportBroken.setOnClickListener {
            val device = currentDevice ?: return@setOnClickListener
            if (device.isBroken()) {
                ApiClient.updateDeviceStatus(
                    context = this,
                    deviceId = device.id,
                    status = "active",
                    onSuccess = {
                        currentDevice = it
                        bindDevice(it)
                        Toast.makeText(this, "Đã cập nhật trạng thái Hoạt động", Toast.LENGTH_SHORT).show()
                    },
                    onError = { Toast.makeText(this, it.message, Toast.LENGTH_SHORT).show() }
                )
            } else {
                showReportBrokenDialog(device)
            }
        }

        binding.tvDetailStatus.setOnClickListener {
            val device = currentDevice ?: return@setOnClickListener
            val nextStatus = if (device.isBroken()) "active" else "broken"
            ApiClient.updateDeviceStatus(
                context = this,
                deviceId = device.id,
                status = nextStatus,
                onSuccess = { updated ->
                    currentDevice = updated
                    bindDevice(updated)
                },
                onError = { err ->
                    Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                }
            )
        }

        binding.btnInspectDevice.setOnClickListener {
            val device = currentDevice ?: return@setOnClickListener
            InspectionDialogHelper.showInspectDialog(this, device) { updated ->
                currentDevice = updated
                bindDevice(updated)
                loadInspectionHistory(updated.id)
            }
        }

        binding.btnScheduleInspection.setOnClickListener {
            val device = currentDevice ?: return@setOnClickListener
            InspectionDialogHelper.showScheduleDialog(this, device) { updated ->
                currentDevice = updated
                bindDevice(updated)
            }
        }
    }

    private fun showReportBrokenDialog(device: DeviceModel) {
        val input = EditText(this).apply {
            setText(device.note)
            hint = "Mô tả tình trạng hư hỏng..."
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Báo hỏng: ${device.name}")
            .setMessage("Chủ nhà sẽ thấy cảnh báo hỏng trên thiết bị này.")
            .setView(input)
            .setPositiveButton("Gửi báo hỏng") { _, _ ->
                ApiClient.updateDeviceStatus(
                    context = this,
                    deviceId = device.id,
                    status = "broken",
                    note = input.text.toString().trim(),
                    onSuccess = { updated ->
                        currentDevice = updated
                        bindDevice(updated)
                        Toast.makeText(this, "Đã gửi báo hỏng tới Chủ nhà", Toast.LENGTH_SHORT).show()
                    },
                    onError = { err ->
                        Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                    }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun loadDevice() {
        ApiClient.getDevice(
            context = this,
            deviceId = deviceId,
            onSuccess = { device ->
                if (isFinishing || isDestroyed) return@getDevice
                currentDevice = device
                bindDevice(device)
                loadInspectionHistory(device.id)
            },
            onError = {
                if (!isFinishing && !isDestroyed) finish()
            }
        )
    }

    private fun bindDevice(device: DeviceModel) {
        binding.tvDetailName.text = device.name
        val gpioSuffix = if (device.isElectronic() && device.gpioPin > 0) " · GPIO ${device.gpioPin}" else ""
        binding.tvDetailCategory.text = "${device.getCategoryDisplayName()} · ${device.getOwnerTypeDisplay()}$gpioSuffix"
        binding.tvDetailStatus.applyDeviceStatusBadge(device)

        val isEmptyImage = device.imageBase64.isBlank()
        val pad = if (isEmptyImage) (24 * resources.displayMetrics.density).toInt() else 0
        binding.ivDetailImage.setPadding(pad, pad, pad, pad)
        binding.ivDetailImage.scaleType = if (isEmptyImage) {
            ImageView.ScaleType.FIT_CENTER
        } else {
            ImageView.ScaleType.CENTER_CROP
        }
        UiHelper.loadBase64Image(binding.ivDetailImage, device.imageBase64, R.drawable.app_logo)
        binding.tvDetailPrice.text = device.getFormattedPrice()
        binding.tvDetailDate.text = device.getFormattedDate()
        binding.tvDetailNotes.text = device.note.trim().ifBlank { "Không có ghi chú" }

        // RBAC UI: Người thuê không được sửa/xóa tài sản chung của phòng, chỉ được báo hỏng
        val canMutate = if (isAdmin) device.isRoomAsset() else device.isPersonal()
        binding.layoutActionButtons.visibility = if (canMutate) View.VISIBLE else View.GONE
        binding.btnReportBroken.visibility = if (!isAdmin && device.isRoomAsset()) View.VISIBLE else View.GONE
        binding.btnReportBroken.text = if (device.isBroken()) {
            "Đánh dấu tài sản phòng đã sửa xong"
        } else {
            "Báo hỏng tài sản phòng tới Chủ nhà"
        }

        binding.tvDetailInspectionCycle.text = device.getInspectionCycleLabel()
        binding.tvDetailInspectionDates.text =
            "Hạn tiếp theo: ${device.getNextCheckDisplay()} · Gần nhất: ${device.getLastCheckedDisplay()}"
        binding.tvDetailInspectionBadge.text = device.getInspectionStatusLabel()
        when {
            device.isInspectionOverdue() -> {
                binding.tvDetailInspectionBadge.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                binding.tvDetailInspectionBadge.setTextColor(Color.parseColor("#DC2626"))
            }
            device.isInspectionDueSoon() -> {
                binding.tvDetailInspectionBadge.setBackgroundResource(R.drawable.bg_badge_category)
                binding.tvDetailInspectionBadge.setTextColor(Color.parseColor("#D97706"))
            }
            else -> {
                binding.tvDetailInspectionBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
                binding.tvDetailInspectionBadge.setTextColor(Color.parseColor("#16A34A"))
            }
        }
    }

    private fun loadInspectionHistory(id: String) {
        ApiClient.getDeviceInspections(
            context = this,
            deviceId = id,
            onSuccess = { _, history ->
                if (isFinishing || isDestroyed) return@getDeviceInspections
                renderInspectionHistory(history)
            },
            onError = {}
        )
    }

    private fun renderInspectionHistory(history: List<DeviceInspectionModel>) {
        if (history.isEmpty()) {
            binding.tvDetailInspectionHistory.visibility = View.GONE
            return
        }
        val lines = history.take(5).map { h ->
            val statusStr = if (h.isBrokenResult()) "Hỏng" else "Tốt"
            val notePart = if (h.note.isNotBlank()) " - ${h.note}" else ""
            val byPart = if (h.checkedByName.isNotBlank()) " (${h.checkedByName})" else ""
            "• ${h.getCheckedAtDisplay()}: $statusStr$byPart$notePart"
        }
        binding.tvDetailInspectionHistory.visibility = View.VISIBLE
        binding.tvDetailInspectionHistory.text = "Lịch sử kiểm tra:\n" + lines.joinToString("\n")
    }

    private fun showDeleteConfirmDialog() {
        val device = currentDevice ?: return
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_delete_confirm)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.90).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val tvMessage = dialog.findViewById<TextView>(R.id.tvDeleteDialogMessage)
        val btnCancel = dialog.findViewById<MaterialButton>(R.id.btnDialogCancel)
        val btnConfirm = dialog.findViewById<MaterialButton>(R.id.btnDialogConfirm)

        tvMessage.text = getString(R.string.dialog_delete_message, device.name)
        btnCancel.setOnClickListener { dialog.dismiss() }
        btnConfirm.setOnClickListener {
            dialog.dismiss()
            val ownerId = device.userId.ifBlank { userId }
            val mqttTargetId = MqttManager.resolveTargetId(esp32Id, ownerId)
            ApiClient.deleteDevice(
                context = this,
                deviceId = device.id,
                onSuccess = {
                    if (device.isElectronic() && device.gpioPin > 0L && mqttTargetId.isNotBlank()) {
                        MqttManager.publish(MqttManager.provisionTopic(mqttTargetId, device.id), "", retain = true)
                        MqttManager.publish(MqttManager.ackTopic(mqttTargetId, device.id), "", retain = true)
                        MqttManager.publish(
                            MqttManager.removeTopic(mqttTargetId, device.id),
                            MqttManager.buildRemovePayload(device.id, device.gpioPin.toInt())
                        )
                    }
                    Toast.makeText(this, R.string.msg_item_deleted, Toast.LENGTH_SHORT).show()
                    finish()
                },
                onError = { err ->
                    Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
                }
            )
        }
        dialog.show()
    }

    private fun getInitials(name: String): String {
        val parts = name.trim().split("\\s+".toRegex()).filter { it.isNotBlank() }
        return when {
            parts.isEmpty() -> "ND"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "${parts.first().first().uppercase()}${parts.last().first().uppercase()}"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        RealtimeClient.removeListener(realtimeListener)
    }
}
