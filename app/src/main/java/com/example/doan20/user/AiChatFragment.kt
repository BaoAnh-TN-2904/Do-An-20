package com.example.doan20.user

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.doan20.databinding.FragmentAiChatBinding
import com.example.doan20.model.DeviceModel
import com.example.doan20.network.ApiClient
import com.example.doan20.network.ApiClient.AiChatMessage
import com.example.doan20.network.ApiClient.ProposedAction
import com.example.doan20.network.ApiClient.ProposedDevice
import com.example.doan20.utils.MqttManager
import java.util.UUID

class AiChatFragment : Fragment(), MainActivity.DataRefreshable {

    private var _binding: FragmentAiChatBinding? = null
    private val binding get() = _binding!!

    private val messages = mutableListOf<AiChatMessage>()
    private lateinit var adapter: AiChatAdapter
    private var isSending = false
    private var pendingProposedPosition: Int = -1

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
            val savedId = data.getStringExtra("SAVED_DEVICE_ID").orEmpty()
            val savedName = data.getStringExtra("SAVED_NAME").orEmpty()
            if (savedName.isNotBlank()) {
                val updatedDev = ProposedDevice(
                    name = savedName,
                    category = data.getStringExtra("SAVED_CATEGORY").orEmpty().ifBlank { "other" },
                    categoryDisplay = data.getStringExtra("SAVED_CATEGORY_DISPLAY").orEmpty().ifBlank { "Khác" },
                    purchasePrice = data.getStringExtra("SAVED_PRICE").orEmpty().ifBlank { "0" },
                    gpioPin = data.getLongExtra("SAVED_GPIO", 0L),
                    status = data.getStringExtra("SAVED_STATUS").orEmpty().ifBlank { "active" },
                    note = data.getStringExtra("SAVED_NOTE").orEmpty()
                )
                msg.proposedAction = msg.proposedAction?.copy(
                    targetDeviceId = savedId.ifBlank { msg.proposedAction?.targetDeviceId.orEmpty() },
                    device = updatedDev
                ) ?: ProposedAction(
                    type = "CREATE_DEVICE",
                    targetDeviceId = savedId,
                    device = updatedDev
                )
            }
            msg.isSaving = false
            msg.isCompleted = true
            if (savedId.isNotBlank()) {
                msg.savedDeviceId = savedId
            }
            if (_binding != null) {
                adapter.notifyItemChanged(pos)
            }
        }
        (activity as? MainActivity)?.refreshUserAndDevices()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAiChatBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRecyclerView()
        setupListeners()
        if (messages.isEmpty()) {
            addWelcomeMessage()
        }
        refreshUI()
    }

    private fun setupRecyclerView() {
        adapter = AiChatAdapter(
            messages = messages,
            onConfirmAction = { position, msg -> executeProposedAction(position, msg) },
            onOpenEditForm = { position, msg -> openFormForAction(position, msg) }
        )
        binding.rvAiMessages.apply {
            layoutManager = LinearLayoutManager(requireContext()).apply {
                stackFromEnd = true
            }
            adapter = this@AiChatFragment.adapter
        }
    }

    private fun setupListeners() {
        binding.btnSendAi.setOnClickListener {
            sendMessage(binding.etAiMessage.text?.toString().orEmpty())
        }

        binding.etAiMessage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage(binding.etAiMessage.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        binding.btnClearAiChat.setOnClickListener {
            messages.clear()
            addWelcomeMessage()
            adapter.notifyDataSetChanged()
        }

        binding.chipAskPowerOn.setOnClickListener {
            sendMessage("Thiết bị điện nào trong phòng đang bật?")
        }
        binding.chipAskBroken.setOnClickListener {
            sendMessage("Có đồ dùng hoặc thiết bị nào đang hỏng không?")
        }
        binding.chipAskTotalValue.setOnClickListener {
            sendMessage("Tổng giá trị đồ dùng của tôi là bao nhiêu?")
        }
        binding.chipAskSummary.setOnClickListener {
            sendMessage("Liệt kê giúp tôi tài sản chung của phòng và đồ cá nhân.")
        }
        binding.chipAskAddItem.setOnClickListener {
            sendMessage("Thêm giúp mình quạt bàn giá 350k")
        }
    }

    private fun addWelcomeMessage() {
        messages.add(
            AiChatMessage(
                role = "assistant",
                text = "Mình là Trợ lý ảo Gọn Phòng. Bạn có thể hỏi thông tin phòng, hoặc nhắn \"Thêm...\", \"Sửa...\", \"Xóa...\" vật dụng cá nhân để thực hiện nhanh."
            )
        )
    }

    private fun sendMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank() || isSending) return

        val historySnapshot = messages.drop(1).toList()
        messages.add(AiChatMessage(role = "user", text = text))
        adapter.notifyItemInserted(messages.size - 1)
        binding.rvAiMessages.scrollToPosition(messages.size - 1)
        binding.etAiMessage.text?.clear()

        setSendingState(true)

        ApiClient.chatWithAi(
            context = requireContext(),
            message = text,
            history = historySnapshot,
            onSuccess = { res ->
                if (_binding == null || !isAdded) return@chatWithAi
                setSendingState(false)
                messages.add(
                    AiChatMessage(
                        role = "assistant",
                        text = res.reply,
                        modelTag = "Trợ lý ảo Gọn Phòng",
                        proposedAction = res.proposedAction
                    )
                )
                adapter.notifyItemInserted(messages.size - 1)
                binding.rvAiMessages.scrollToPosition(messages.size - 1)
            },
            onError = { err ->
                if (_binding == null || !isAdded) return@chatWithAi
                setSendingState(false)
                messages.add(
                    AiChatMessage(
                        role = "assistant",
                        text = "Không thể kết nối AI: ${err.message}"
                    )
                )
                adapter.notifyItemInserted(messages.size - 1)
                binding.rvAiMessages.scrollToPosition(messages.size - 1)
                Toast.makeText(requireContext(), err.message, Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun executeProposedAction(position: Int, msg: AiChatMessage) {
        val action = msg.proposedAction ?: return
        if (msg.isSaving || msg.isCompleted) return

        when (action.type) {
            "CREATE_DEVICE" -> executeCreate(position, msg, action)
            "UPDATE_DEVICE" -> executeUpdate(position, msg, action)
            "UPDATE_STATUS" -> executeStatusUpdate(position, msg, action)
            "DELETE_DEVICE" -> executeDelete(position, msg, action)
        }
    }

    private fun executeCreate(position: Int, msg: AiChatMessage, action: ProposedAction) {
        val main = activity as? MainActivity ?: return
        val user = main.currentUser ?: return
        val proposed = action.device
        val docId = UUID.randomUUID().toString()
        val isElectronic = proposed.category == "electronics"
        val provStatus = if (isElectronic && proposed.gpioPin > 0L) "PENDING" else "NONE"

        val device = DeviceModel(
            id = docId,
            devicedId = docId,
            roomId = user.roomId,
            userId = user.uid,
            ownerType = "personal",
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
            context = requireContext(),
            device = device,
            onSuccess = { saved ->
                if (_binding == null || !isAdded) return@createDevice
                msg.isSaving = false
                msg.isCompleted = true
                msg.savedDeviceId = saved.id
                adapter.notifyItemChanged(position)
                main.refreshUserAndDevices()

                val esp32Id = MqttManager.normalizeEsp32Id(user.esp32Id)
                if (saved.isElectronic() && saved.gpioPin > 0L && esp32Id.isNotBlank()) {
                    MqttManager.publish(
                        MqttManager.provisionTopic(esp32Id, saved.id),
                        MqttManager.buildProvisionPayload(saved.id, saved.name, saved.gpioPin.toInt()),
                        retain = true
                    )
                    Toast.makeText(
                        requireContext(),
                        "Đã thêm ${saved.name} và gửi cấu hình GPIO ${saved.gpioPin} tới ESP32!",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(requireContext(), "Đã thêm ${saved.name}!", Toast.LENGTH_SHORT).show()
                }
            },
            onError = { err ->
                if (_binding == null || !isAdded) return@createDevice
                msg.isSaving = false
                adapter.notifyItemChanged(position)
                Toast.makeText(requireContext(), err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun executeUpdate(position: Int, msg: AiChatMessage, action: ProposedAction) {
        val main = activity as? MainActivity ?: return
        val user = main.currentUser ?: return
        val targetId = action.targetDeviceId
        if (targetId.isBlank()) {
            Toast.makeText(requireContext(), "Thiếu mã vật dụng để cập nhật", Toast.LENGTH_SHORT).show()
            return
        }

        val existing = main.deviceList.find { it.id == targetId }
        val proposed = action.device
        val isElectronic = proposed.category == "electronics"
        val provStatus = if (isElectronic && proposed.gpioPin > 0L) "PENDING" else "NONE"

        val updatedModel = DeviceModel(
            id = targetId,
            devicedId = existing?.devicedId?.ifBlank { targetId } ?: targetId,
            roomId = existing?.roomId ?: user.roomId,
            userId = existing?.userId?.ifBlank { user.uid } ?: user.uid,
            ownerType = existing?.ownerType ?: action.ownerType,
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
            context = requireContext(),
            device = updatedModel,
            onSuccess = { saved ->
                if (_binding == null || !isAdded) return@updateDevice
                msg.isSaving = false
                msg.isCompleted = true
                msg.savedDeviceId = saved.id
                adapter.notifyItemChanged(position)
                main.refreshUserAndDevices()

                val esp32Id = MqttManager.normalizeEsp32Id(user.esp32Id)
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
                Toast.makeText(requireContext(), "Đã cập nhật ${saved.name}!", Toast.LENGTH_SHORT).show()
            },
            onError = { err ->
                if (_binding == null || !isAdded) return@updateDevice
                msg.isSaving = false
                adapter.notifyItemChanged(position)
                Toast.makeText(requireContext(), err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun executeStatusUpdate(position: Int, msg: AiChatMessage, action: ProposedAction) {
        val main = activity as? MainActivity ?: return
        val targetId = action.targetDeviceId
        if (targetId.isBlank()) return

        msg.isSaving = true
        adapter.notifyItemChanged(position)

        ApiClient.updateDeviceStatus(
            context = requireContext(),
            deviceId = targetId,
            status = action.device.status,
            note = action.device.note,
            onSuccess = { saved ->
                if (_binding == null || !isAdded) return@updateDeviceStatus
                msg.isSaving = false
                msg.isCompleted = true
                adapter.notifyItemChanged(position)
                main.refreshUserAndDevices()
                Toast.makeText(
                    requireContext(),
                    "Đã cập nhật trạng thái ${saved.name}!",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onError = { err ->
                if (_binding == null || !isAdded) return@updateDeviceStatus
                msg.isSaving = false
                adapter.notifyItemChanged(position)
                Toast.makeText(requireContext(), err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun executeDelete(position: Int, msg: AiChatMessage, action: ProposedAction) {
        val main = activity as? MainActivity ?: return
        val user = main.currentUser ?: return
        val targetId = action.targetDeviceId
        if (targetId.isBlank()) return

        val existing = main.deviceList.find { it.id == targetId }
        val esp32Id = MqttManager.normalizeEsp32Id(user.esp32Id)

        msg.isSaving = true
        adapter.notifyItemChanged(position)

        ApiClient.deleteDevice(
            context = requireContext(),
            deviceId = targetId,
            onSuccess = {
                if (_binding == null || !isAdded) return@deleteDevice
                msg.isSaving = false
                msg.isCompleted = true
                adapter.notifyItemChanged(position)
                main.refreshUserAndDevices()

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
                Toast.makeText(requireContext(), "Đã xóa ${action.device.name}!", Toast.LENGTH_SHORT).show()
            },
            onError = { err ->
                if (_binding == null || !isAdded) return@deleteDevice
                msg.isSaving = false
                adapter.notifyItemChanged(position)
                Toast.makeText(requireContext(), err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun openFormForAction(position: Int, msg: AiChatMessage) {
        val action = msg.proposedAction ?: return
        if (action.type == "DELETE_DEVICE" || action.type == "UPDATE_STATUS") return

        val main = activity as? MainActivity ?: return
        val user = main.currentUser
        pendingProposedPosition = position

        val existingId = when {
            msg.isCompleted && msg.savedDeviceId.isNotBlank() -> msg.savedDeviceId
            action.type == "UPDATE_DEVICE" && action.targetDeviceId.isNotBlank() -> action.targetDeviceId
            else -> ""
        }

        val intent = Intent(requireContext(), AddItemActivity::class.java).apply {
            putExtra("USER_ID", user?.uid.orEmpty())
            putExtra("ROOM_ID", user?.roomId.orEmpty())
            putExtra("ESP32_ID", user?.esp32Id.orEmpty())
            putExtra("OWNER_TYPE", "personal")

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

    private fun setSendingState(sending: Boolean) {
        isSending = sending
        binding.btnSendAi.isEnabled = !sending
        binding.layoutAiTyping.visibility = if (sending) View.VISIBLE else View.GONE
    }

    override fun refreshUI() {
        if (_binding == null) return
        val main = activity as? MainActivity ?: return
        val user = main.currentUser
        binding.tvAiRoomScope.text = if (user != null && user.hasRoom()) {
            "Ngữ cảnh: ${user.roomName} · ${main.deviceList.size} đồ dùng/thiết bị"
        } else {
            "Ngữ cảnh: Chưa xếp phòng · ${main.deviceList.size} đồ cá nhân"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
