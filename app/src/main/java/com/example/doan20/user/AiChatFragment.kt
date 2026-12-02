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
                msg.proposedDevice = ProposedDevice(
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
            msg.isAdded = true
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
            onConfirmProposed = { position, msg -> confirmCreateProposedDevice(position, msg) },
            onEditProposed = { position, msg -> openPrefilledAddItem(position, msg) }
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
                text = "Mình là Trợ lý ảo Gọn Phòng. Bạn có thể hỏi về đồ dùng trong phòng hoặc nhắn như \"Thêm quạt bàn 350k GPIO 18\" để mình tạo nhanh giúp bạn."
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
                        proposedDevice = res.proposedDevice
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

    private fun confirmCreateProposedDevice(position: Int, msg: AiChatMessage) {
        val proposed = msg.proposedDevice ?: return
        if (msg.isSaving || msg.isAdded) return

        val main = activity as? MainActivity ?: return
        val user = main.currentUser ?: return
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
                msg.isAdded = true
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
                } else if (saved.isElectronic() && saved.gpioPin > 0L && esp32Id.isBlank()) {
                    Toast.makeText(
                        requireContext(),
                        "Đã thêm ${saved.name}. Phòng chưa gắn ESP32 nên chưa gửi cấu hình GPIO.",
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

    private fun openPrefilledAddItem(position: Int, msg: AiChatMessage) {
        val proposed = msg.proposedDevice ?: return
        val main = activity as? MainActivity ?: return
        val user = main.currentUser
        pendingProposedPosition = position

        val intent = Intent(requireContext(), AddItemActivity::class.java).apply {
            putExtra("USER_ID", user?.uid.orEmpty())
            putExtra("ROOM_ID", user?.roomId.orEmpty())
            putExtra("ESP32_ID", user?.esp32Id.orEmpty())
            putExtra("OWNER_TYPE", "personal")

            if (msg.isAdded && msg.savedDeviceId.isNotBlank()) {
                // Đã lưu trước đó -> mở ở chế độ Sửa đúng vật dụng đó, không tạo bản thứ 2
                putExtra("DEVICE_ID", msg.savedDeviceId)
            } else {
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
