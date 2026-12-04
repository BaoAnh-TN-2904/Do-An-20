package com.example.doan20.user

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.doan20.chat.ChatHubActivity
import com.example.doan20.databinding.FragmentHomeBinding
import com.example.doan20.utils.SmartRoomCardHelper

class HomeFragment : Fragment(), MainActivity.DataRefreshable {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!
    private lateinit var recentAdapter: ItemAdapter

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRecyclerView()
        setupListeners()
        refreshUI()
    }

    private fun setupRecyclerView() {
        recentAdapter = ItemAdapter(
            deviceList = emptyList(),
            onItemClick = { device ->
                val main = activity as? MainActivity ?: return@ItemAdapter
                val intent = Intent(requireContext(), ItemDetailActivity::class.java).apply {
                    putExtra("DEVICE_ID", device.id)
                    putExtra("USER_ID", main.currentUser?.uid.orEmpty())
                    putExtra("ESP32_ID", main.currentUser?.esp32Id.orEmpty())
                    putExtra("IS_ADMIN", false)
                }
                startActivity(intent)
            },
            onStatusClick = { device ->
                (activity as? MainActivity)?.toggleDeviceStatus(device)
            },
            onSwitchToggle = { device, isChecked ->
                (activity as? MainActivity)?.toggleDeviceSwitch(device, isChecked)
            }
        )

        binding.rvRecentItems.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = recentAdapter
            isNestedScrollingEnabled = false
        }
    }

    private fun setupListeners() {
        binding.btnUserAvatar.setOnClickListener {
            (activity as? MainActivity)?.switchTab(4)
        }

        binding.btnChat.setOnClickListener {
            val main = activity as? MainActivity
            val initialTab = if ((main?.unreadChatCount ?: 0) > 0 && (main?.unreadNotificationCount ?: 0) == 0) {
                ChatHubActivity.TAB_PRIVATE_CHAT
            } else if ((main?.unreadNotificationCount ?: 0) > 0) {
                ChatHubActivity.TAB_ANNOUNCEMENTS
            } else {
                ChatHubActivity.TAB_PRIVATE_CHAT
            }
            val intent = Intent(requireContext(), ChatHubActivity::class.java).apply {
                putExtra(ChatHubActivity.EXTRA_INITIAL_TAB, initialTab)
            }
            startActivity(intent)
        }

        binding.btnNotification.setOnClickListener {
            NotificationsBottomSheet().show(childFragmentManager, NotificationsBottomSheet.TAG)
        }

        binding.btnJoinRoom.setOnClickListener {
            val main = activity as? MainActivity ?: return@setOnClickListener
            val code = binding.etJoinRoomCode.text?.toString()?.trim().orEmpty()
            if (code.isBlank()) {
                Toast.makeText(requireContext(), "Vui lòng nhập mã phòng", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            binding.btnJoinRoom.isEnabled = false
            main.joinRoomByCode(
                roomCode = code,
                onDone = {
                    if (_binding == null) return@joinRoomByCode
                    binding.btnJoinRoom.isEnabled = true
                    binding.etJoinRoomCode.text?.clear()
                    Toast.makeText(requireContext(), "Đã tham gia phòng thành công!", Toast.LENGTH_SHORT).show()
                },
                onFail = { msg ->
                    if (_binding == null) return@joinRoomByCode
                    binding.btnJoinRoom.isEnabled = true
                    Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                }
            )
        }

        binding.cardStatTotal.setOnClickListener {
            (activity as? MainActivity)?.switchTab(2)
        }

        binding.cardStatActive.setOnClickListener {
            val main = activity as? MainActivity ?: return@setOnClickListener
            main.filterStatus = "active"
            main.switchTab(1)
        }

        binding.cardStatBroken.setOnClickListener {
            val main = activity as? MainActivity ?: return@setOnClickListener
            main.filterStatus = "broken"
            main.switchTab(1)
        }

        binding.tvSeeAll.setOnClickListener {
            val main = activity as? MainActivity ?: return@setOnClickListener
            main.filterStatus = null
            main.switchTab(1)
        }

        binding.btnAddItemHome.setOnClickListener {
            val main = activity as? MainActivity ?: return@setOnClickListener
            val intent = Intent(requireContext(), AddItemActivity::class.java).apply {
                putExtra("USER_ID", main.currentUser?.uid.orEmpty())
                putExtra("ESP32_ID", main.currentUser?.esp32Id.orEmpty())
                putExtra("ROOM_ID", main.currentUser?.roomId.orEmpty())
                putExtra("OWNER_TYPE", "personal")
            }
            startActivity(intent)
        }
    }

    override fun refreshUI() {
        if (_binding == null) return
        val main = activity as? MainActivity ?: return
        val user = main.currentUser
        val items = main.deviceList

        val name = user?.fullName.orEmpty()
        binding.tvGreetingTitle.text = if (name.isNotBlank()) "Chào $name!" else "Xin chào!"
        binding.tvHomeAvatarInitials.text = user?.getInitials() ?: "ND"

        if (user != null && user.hasRoom()) {
            binding.cardPendingRoom.visibility = View.GONE
            val espSuffix = if (user.esp32Id.isNotBlank()) " · ESP32: ${user.esp32Id}" else ""
            binding.tvGreetingSubtitle.text = "${user.roomName}$espSuffix"
        } else {
            binding.cardPendingRoom.visibility = View.VISIBLE
            binding.tvGreetingSubtitle.text = "Chưa được xếp phòng · Hãy nhập mã phòng hoặc chờ chủ nhà"
        }

        val total = items.size
        val active = items.count { !it.isBroken() }
        val broken = items.count { it.isBroken() }
        val provisionFailed = items.count { it.isElectronic() && it.isProvisionFailed() }

        binding.tvStatTotalCount.text = total.toString()
        binding.tvStatActiveCount.text = active.toString()
        binding.tvStatBrokenCount.text = broken.toString()

        recentAdapter.updateData(items.take(4))
        SmartRoomCardHelper.bind(requireContext(), binding.smartRoomCard, main.currentRoom) { updatedSmart ->
            if (updatedSmart != null && main.currentRoom != null) {
                main.currentRoom = main.currentRoom?.copy(smartStatus = updatedSmart)
                SmartRoomCardHelper.bind(requireContext(), binding.smartRoomCard, main.currentRoom)
            }
        }
        binding.viewNotifBadge.visibility =
            if (main.unreadNotificationCount > 0 || (items.isNotEmpty() && (broken > 0 || provisionFailed > 0))) {
                View.VISIBLE
            } else {
                View.GONE
            }
        binding.viewChatBadge.visibility =
            if (main.unreadChatCount > 0 || main.unreadNotificationCount > 0) View.VISIBLE else View.GONE
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
