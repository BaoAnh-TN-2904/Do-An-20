package com.example.doan20.user

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.example.doan20.R
import com.example.doan20.admin.AdminDashboardActivity
import com.example.doan20.auth.LoginActivity
import com.example.doan20.databinding.ActivityMainBinding
import com.example.doan20.model.DeviceModel
import com.example.doan20.model.NotificationModel
import com.example.doan20.model.RentChecklistModel
import com.example.doan20.model.RoomModel
import com.example.doan20.model.UserModel
import com.example.doan20.network.ApiClient
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.utils.MqttManager
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    var currentUser: UserModel? = null
    var currentRoom: RoomModel? = null
    val deviceList = mutableListOf<DeviceModel>()
    val notificationList = mutableListOf<NotificationModel>()
    var currentRentItem: RentChecklistModel? = null
    var unreadNotificationCount: Int = 0
    var unreadChatCount: Int = 0

    var filterStatus: String? = null   // null, "active", "broken"
    var filterCategory: String? = null // null hoặc tên hiển thị

    private var currentTabIndex = 0
    private var activeMqttTargetId: String = ""

    private var homeFragment = HomeFragment()
    private var itemsFragment = ItemsFragment()
    private var statisticsFragment = StatisticsFragment()
    private var aiChatFragment = AiChatFragment()
    private var profileFragment = ProfileFragment()

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, _ ->
        when (eventType) {
            "devices_changed", "rooms_changed", "users_changed", "smart_room_updated" -> {
                refreshUserAndDevices()
            }
            "rent_changed" -> {
                refreshRentStatus()
            }
            "notifications_changed" -> {
                refreshNotifications()
            }
            "chat_message", "chat_message_deleted", "chat_unread_changed" -> {
                refreshChatUnreadSummary()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val cached = SessionManager.getCurrentUser(this)
        if (!SessionManager.isLoggedIn(this) || cached == null) {
            logout()
            return
        }
        if (cached.isAdmin()) {
            startActivity(Intent(this, AdminDashboardActivity::class.java))
            finish()
            return
        }

        currentUser = cached

        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupWindowInsets()
        setupTabs(savedInstanceState)
        setupBackHandler()

        RealtimeClient.addListener(realtimeListener)
        RealtimeClient.connect(this)
        refreshUserAndDevices()
    }

    override fun onResume() {
        super.onResume()
        refreshUserAndDevices()
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.fragmentContainer.setPadding(0, systemBars.top, 0, 0)
            binding.bottomNavigation.setPadding(0, 0, 0, systemBars.bottom)
            insets
        }
    }

    private fun setupTabs(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .add(R.id.fragmentContainer, profileFragment, "tab_4").hide(profileFragment)
                .add(R.id.fragmentContainer, aiChatFragment, "tab_3").hide(aiChatFragment)
                .add(R.id.fragmentContainer, statisticsFragment, "tab_2").hide(statisticsFragment)
                .add(R.id.fragmentContainer, itemsFragment, "tab_1").hide(itemsFragment)
                .add(R.id.fragmentContainer, homeFragment, "tab_0")
                .commit()
        } else {
            homeFragment = (supportFragmentManager.findFragmentByTag("tab_0") as? HomeFragment) ?: HomeFragment()
            itemsFragment = (supportFragmentManager.findFragmentByTag("tab_1") as? ItemsFragment) ?: ItemsFragment()
            statisticsFragment = (supportFragmentManager.findFragmentByTag("tab_2") as? StatisticsFragment) ?: StatisticsFragment()
            aiChatFragment = (supportFragmentManager.findFragmentByTag("tab_3") as? AiChatFragment) ?: AiChatFragment()
            profileFragment = (supportFragmentManager.findFragmentByTag("tab_4") as? ProfileFragment) ?: ProfileFragment()
        }

        binding.bottomNavigation.setOnItemSelectedListener { item ->
            val index = when (item.itemId) {
                R.id.nav_home -> 0
                R.id.nav_items -> 1
                R.id.nav_statistics -> 2
                R.id.nav_ai -> 3
                R.id.nav_profile -> 4
                else -> 0
            }
            if (index != currentTabIndex) {
                switchTab(index, updateBottomNav = false)
            }
            true
        }
    }

    fun switchTab(index: Int, updateBottomNav: Boolean = true) {
        if (index !in 0..4) return
        currentTabIndex = index

        val fragments = listOf(homeFragment, itemsFragment, statisticsFragment, aiChatFragment, profileFragment)
        val transaction = supportFragmentManager.beginTransaction()
        fragments.forEachIndexed { i, fragment ->
            if (i == index) transaction.show(fragment) else transaction.hide(fragment)
        }
        transaction.commitAllowingStateLoss()

        if (updateBottomNav) {
            val menuId = when (index) {
                0 -> R.id.nav_home
                1 -> R.id.nav_items
                2 -> R.id.nav_statistics
                3 -> R.id.nav_ai
                4 -> R.id.nav_profile
                else -> R.id.nav_home
            }
            if (binding.bottomNavigation.selectedItemId != menuId) {
                binding.bottomNavigation.selectedItemId = menuId
            }
        }
        notifyAllTabsUpdated()
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentTabIndex != 0) {
                    switchTab(0)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    fun refreshUserAndDevices() {
        if (!SessionManager.isLoggedIn(this)) {
            logout()
            return
        }

        ApiClient.getMe(
            context = this,
            onSuccess = { user, room ->
                if (isFinishing || isDestroyed) return@getMe
                if (user.isAdmin()) {
                    startActivity(Intent(this, AdminDashboardActivity::class.java))
                    finish()
                    return@getMe
                }
                currentUser = user
                currentRoom = room
                updateMqttSubscription(
                    uid = user.uid,
                    targetId = MqttManager.resolveTargetId(user.esp32Id, user.uid)
                )
                notifyAllTabsUpdated()
            },
            onError = { err ->
                if (err.statusCode == 401) {
                    logout()
                }
            }
        )

        ApiClient.getDevices(
            context = this,
            onSuccess = { devices ->
                if (isFinishing || isDestroyed) return@getDevices
                deviceList.clear()
                deviceList.addAll(devices)
                notifyAllTabsUpdated()
            },
            onError = { err ->
                if (err.statusCode == 401) {
                    logout()
                }
            }
        )

        refreshNotifications()
        refreshChatUnreadSummary()
        refreshRentStatus()
    }

    fun refreshRentStatus() {
        if (!SessionManager.isLoggedIn(this)) return
        ApiClient.getRentChecklists(
            context = this,
            onSuccess = { _, _, items, _ ->
                if (isFinishing || isDestroyed) return@getRentChecklists
                currentRentItem = items.firstOrNull()
                notifyAllTabsUpdated()
            },
            onError = {}
        )
    }

    fun refreshChatUnreadSummary() {
        if (!SessionManager.isLoggedIn(this)) return
        ApiClient.getChatUnreadSummary(
            context = this,
            onSuccess = { unreadMessages, unreadNotifs, _ ->
                if (isFinishing || isDestroyed) return@getChatUnreadSummary
                unreadChatCount = unreadMessages
                unreadNotificationCount = unreadNotifs
                notifyAllTabsUpdated()
            },
            onError = {}
        )
    }

    fun refreshNotifications() {
        if (!SessionManager.isLoggedIn(this)) return
        ApiClient.getNotifications(
            context = this,
            onSuccess = { list, unread ->
                if (isFinishing || isDestroyed) return@getNotifications
                notificationList.clear()
                notificationList.addAll(list)
                unreadNotificationCount = unread
                notifyAllTabsUpdated()
            },
            onError = {}
        )
    }

    fun markNotificationAsRead(notificationId: String) {
        val target = notificationList.find { it.id == notificationId }
        if (target != null && !target.isRead) {
            target.isRead = true
            unreadNotificationCount = notificationList.count { !it.isRead }
            notifyAllTabsUpdated()
        }
        ApiClient.markNotificationRead(this, notificationId)
    }

    fun markAllNotificationsAsRead() {
        notificationList.forEach { it.isRead = true }
        unreadNotificationCount = 0
        notifyAllTabsUpdated()
        ApiClient.markAllNotificationsRead(this)
    }

    fun joinRoomByCode(roomCode: String, onDone: () -> Unit, onFail: (String) -> Unit) {
        ApiClient.joinRoomByCode(
            context = this,
            roomCode = roomCode,
            onSuccess = { user, room ->
                currentUser = user
                currentRoom = room
                refreshUserAndDevices()
                onDone()
            },
            onError = { err ->
                onFail(err.message)
            }
        )
    }

    private fun updateMqttSubscription(uid: String, targetId: String) {
        if (targetId.isBlank() || targetId == activeMqttTargetId) return
        if (activeMqttTargetId.isNotBlank()) {
            MqttManager.unsubscribe(MqttManager.stateWildcardTopic(activeMqttTargetId))
            MqttManager.unsubscribe(MqttManager.ackWildcardTopic(activeMqttTargetId))
        }
        activeMqttTargetId = targetId
        MqttManager.connect(clientIdPrefix = uid)

        MqttManager.subscribe(MqttManager.stateWildcardTopic(targetId)) { topic, payload ->
            if (payload.isBlank()) return@subscribe
            val parts = topic.split("/")
            if (parts.size >= 5) {
                val deviceId = parts[3]
                val isOn = MqttManager.parseSwitchState(payload)
                runOnUiThread {
                    val target = deviceList.find { it.id == deviceId }
                    if (target != null && target.isOn != isOn) {
                        target.isOn = isOn
                        notifyAllTabsUpdated()
                        ApiClient.toggleDevice(this, deviceId, isOn, onSuccess = {}, onError = {})
                    }
                }
            }
        }

        // Lắng nghe ACK từ ESP32 (giữ nguyên IoT)
        MqttManager.subscribe(MqttManager.ackWildcardTopic(targetId)) { topic, payload ->
            val ack = MqttManager.parseProvisionAck(payload) ?: return@subscribe
            if (ack.status.equals("REMOVED", ignoreCase = true)) return@subscribe
            val parts = topic.split("/")
            if (parts.size >= 5) {
                val deviceId = parts[3]
                val newStatus = if (ack.isSuccess) "READY" else "FAILED"
                val newMsg = if (ack.isSuccess) "" else ack.message

                runOnUiThread {
                    val target = deviceList.find { it.id == deviceId }
                    if (target != null) {
                        target.provisionStatus = newStatus
                        target.provisionMessage = newMsg
                        notifyAllTabsUpdated()
                    }
                    ApiClient.updateDeviceProvision(this, deviceId, newStatus, newMsg)
                    MqttManager.publish(MqttManager.provisionTopic(targetId, deviceId), "", retain = true)
                    MqttManager.publish(MqttManager.ackTopic(targetId, deviceId), "", retain = true)

                    if (!ack.isSuccess && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                        val name = target?.name ?: "GPIO ${ack.gpio}"
                        Toast.makeText(
                            this,
                            "ESP32 khởi tạo thất bại ($name): ${ack.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    fun toggleDeviceSwitch(device: DeviceModel, isOn: Boolean) {
        val uid = currentUser?.uid ?: return
        device.isOn = isOn
        notifyAllTabsUpdated()

        ApiClient.toggleDevice(
            context = this,
            deviceId = device.id,
            isOn = isOn,
            onSuccess = {},
            onError = { err ->
                device.isOn = !isOn
                notifyAllTabsUpdated()
                Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
            }
        )

        val targetId = MqttManager.resolveTargetId(currentUser?.esp32Id, uid)
        val payload = MqttManager.buildSwitchPayload(device.id, isOn, device.gpioPin.toInt())
        MqttManager.publish(MqttManager.switchTopic(targetId, device.id), payload)
    }

    fun toggleDeviceStatus(device: DeviceModel) {
        val nextStatus = if (device.isBroken()) "active" else "broken"
        val prevStatus = device.status
        device.status = nextStatus
        notifyAllTabsUpdated()

        ApiClient.updateDeviceStatus(
            context = this,
            deviceId = device.id,
            status = nextStatus,
            onSuccess = {
                if (device.isRoomAsset() && nextStatus == "broken") {
                    Toast.makeText(this, "Đã báo hỏng tài sản phòng tới Chủ nhà", Toast.LENGTH_SHORT).show()
                }
            },
            onError = { err ->
                device.status = prevStatus
                notifyAllTabsUpdated()
                Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
            }
        )
    }

    fun notifyAllTabsUpdated() {
        val tabs: List<Fragment> = listOf(homeFragment, itemsFragment, statisticsFragment, aiChatFragment, profileFragment)
        tabs.forEach { fragment ->
            if (fragment.isAdded && fragment is DataRefreshable) {
                fragment.refreshUI()
            }
        }
    }

    fun logout() {
        RealtimeClient.removeListener(realtimeListener)
        RealtimeClient.disconnect()
        SessionManager.clear(this)
        MqttManager.disconnect()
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

    interface DataRefreshable {
        fun refreshUI()
    }
}
