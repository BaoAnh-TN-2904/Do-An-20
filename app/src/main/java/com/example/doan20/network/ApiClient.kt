package com.example.doan20.network

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.doan20.model.ChatContactModel
import com.example.doan20.model.ChatConversationModel
import com.example.doan20.model.ChatMessageModel
import com.example.doan20.model.DeviceInspectionModel
import com.example.doan20.model.DeviceModel
import com.example.doan20.model.InspectionSummary
import com.example.doan20.model.NotificationModel
import com.example.doan20.model.RentChecklistModel
import com.example.doan20.model.RentSummary
import com.example.doan20.model.RoomModel
import com.example.doan20.model.SmartRoomStatus
import com.example.doan20.model.UserModel
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object ApiClient {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    data class ApiError(
        val statusCode: Int,
        val code: String = "",
        val message: String
    )

    data class AuthResult(
        val token: String,
        val user: UserModel,
        val room: RoomModel?
    )

    data class RoomsOverview(
        val rooms: List<RoomModel>,
        val unassignedUsers: List<UserModel>
    )

    data class RoomDetailResult(
        val room: RoomModel,
        val devices: List<DeviceModel>
    )

    data class AiAnalysisResult(
        val providerId: String,
        val providerName: String,
        val model: String,
        val name: String,
        val category: String,
        val note: String,
        val isElectronic: Boolean
    )

    data class ProposedDevice(
        val name: String = "",
        val category: String = "other",
        val categoryDisplay: String = "Khác",
        val purchasePrice: String = "0",
        val gpioPin: Long = 0L,
        val status: String = "active",
        val note: String = ""
    )

    data class ProposedNotification(
        var targetScope: String = "all", // "all" | "room" | "user"
        var targetRoomId: String = "",
        var targetRoomName: String = "",
        var targetUserId: String = "",
        var targetUserName: String = "",
        var targetLabel: String = "Toàn khu trọ",
        var category: String = "general", // "rent" | "maintenance" | "general"
        var title: String = "",
        var message: String = ""
    )

    data class ProposedAction(
        val type: String, // "CREATE_DEVICE" | "UPDATE_DEVICE" | "UPDATE_STATUS" | "DELETE_DEVICE" | "SEND_NOTIFICATION"
        val targetDeviceId: String = "",
        val previousName: String = "",
        val ownerType: String = "personal",
        var roomId: String = "",
        var roomName: String = "",
        var esp32Id: String = "",
        var device: ProposedDevice = ProposedDevice(),
        var notification: ProposedNotification? = null
    )

    data class AiChatMessage(
        val role: String, // "user" | "assistant"
        val text: String,
        val modelTag: String = "",
        var proposedAction: ProposedAction? = null,
        var isSaving: Boolean = false,
        var isCompleted: Boolean = false,
        var savedDeviceId: String = ""
    )

    data class AiChatResult(
        val providerId: String,
        val providerName: String,
        val model: String,
        val reply: String,
        val proposedAction: ProposedAction? = null
    )

    private fun postMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun request(
        context: Context,
        method: String,
        path: String,
        body: JSONObject? = null,
        requireAuth: Boolean = true,
        onSuccess: (JSONObject) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val baseUrl = SessionManager.getServerBaseUrl(context)
        val url = "$baseUrl$path"
        val parsedUrl = url.toHttpUrlOrNull()
        if (parsedUrl == null) {
            postMain {
                onError(
                    ApiError(
                        statusCode = 0,
                        code = "INVALID_URL",
                        message = "Địa chỉ server không hợp lệ ($baseUrl). Vui lòng cấu hình lại Server."
                    )
                )
            }
            return
        }

        val builder = Request.Builder().url(parsedUrl)
        if (requireAuth) {
            val token = SessionManager.getToken(context)
            if (token.isNotBlank()) {
                builder.header("Authorization", "Bearer $token")
            }
        }

        val reqBody = when (method) {
            "GET", "DELETE" -> if (body != null) body.toString().toRequestBody(JSON_MEDIA) else null
            else -> (body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA)
        }

        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(reqBody!!)
            "PUT" -> builder.put(reqBody!!)
            "PATCH" -> builder.patch(reqBody!!)
            "DELETE" -> if (reqBody != null) builder.delete(reqBody) else builder.delete()
        }

        httpClient.newCall(builder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                postMain {
                    onError(
                        ApiError(
                            statusCode = 0,
                            code = "NETWORK_ERROR",
                            message = "Không kết nối được tới máy chủ ($baseUrl): ${e.localizedMessage ?: "Lỗi mạng"}"
                        )
                    )
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val rawBody = response.body?.string().orEmpty()
                val json = try {
                    if (rawBody.isNotBlank()) JSONObject(rawBody) else JSONObject()
                } catch (_: Exception) {
                    JSONObject()
                }

                if (response.isSuccessful) {
                    postMain { onSuccess(json) }
                } else {
                    val msg = json.optString("error")
                        .ifBlank { "Yêu cầu thất bại (HTTP ${response.code})" }
                    val code = json.optString("code", "")
                    postMain {
                        onError(ApiError(statusCode = response.code, code = code, message = msg))
                    }
                }
            }
        })
    }

    // ==================== AUTH ====================

    fun login(
        context: Context,
        email: String,
        password: String,
        onSuccess: (AuthResult) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("email", email)
            put("password", password)
        }
        request(context, "POST", "/api/auth/login", body, requireAuth = false,
            onSuccess = { json ->
                val token = json.optString("token", "")
                val user = UserModel.fromJson(json.optJSONObject("user"))
                val roomObj = json.optJSONObject("room")
                val room = if (roomObj != null) RoomModel.fromJson(roomObj) else null
                SessionManager.saveSession(context, token, user)
                onSuccess(AuthResult(token, user, room))
            },
            onError = onError
        )
    }

    fun register(
        context: Context,
        fullName: String,
        email: String,
        password: String,
        phone: String = "",
        onSuccess: (UserModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("fullName", fullName)
            put("email", email)
            put("password", password)
            put("phone", phone)
        }
        request(context, "POST", "/api/auth/register", body, requireAuth = false,
            onSuccess = { json ->
                onSuccess(UserModel.fromJson(json.optJSONObject("user")))
            },
            onError = onError
        )
    }

    fun getMe(
        context: Context,
        onSuccess: (UserModel, RoomModel?) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/auth/me", null,
            onSuccess = { json ->
                val user = UserModel.fromJson(json.optJSONObject("user"))
                val roomObj = json.optJSONObject("room")
                val room = if (roomObj != null) RoomModel.fromJson(roomObj) else null
                SessionManager.updateCachedUser(context, user)
                onSuccess(user, room)
            },
            onError = onError
        )
    }

    fun updateProfile(
        context: Context,
        fullName: String,
        phone: String,
        onSuccess: (UserModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("fullName", fullName)
            put("phone", phone)
        }
        request(context, "PATCH", "/api/auth/me", body,
            onSuccess = { json ->
                val user = UserModel.fromJson(json.optJSONObject("user"))
                SessionManager.updateCachedUser(context, user)
                onSuccess(user)
            },
            onError = onError
        )
    }

    fun joinRoomByCode(
        context: Context,
        roomCode: String,
        onSuccess: (UserModel, RoomModel?) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply { put("roomCode", roomCode) }
        request(context, "POST", "/api/auth/join-room", body,
            onSuccess = { json ->
                val user = UserModel.fromJson(json.optJSONObject("user"))
                val roomObj = json.optJSONObject("room")
                val room = if (roomObj != null) RoomModel.fromJson(roomObj) else null
                SessionManager.updateCachedUser(context, user)
                onSuccess(user, room)
            },
            onError = onError
        )
    }

    // ==================== ROOMS & TENANTS (ADMIN) ====================

    fun getRoomsOverview(
        context: Context,
        onSuccess: (RoomsOverview) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/rooms", null,
            onSuccess = { json ->
                val roomsArr = json.optJSONArray("rooms")
                val rooms = mutableListOf<RoomModel>()
                if (roomsArr != null) {
                    for (i in 0 until roomsArr.length()) {
                        roomsArr.optJSONObject(i)?.let { rooms.add(RoomModel.fromJson(it)) }
                    }
                }
                val unassignedArr = json.optJSONArray("unassignedUsers")
                val unassigned = mutableListOf<UserModel>()
                if (unassignedArr != null) {
                    for (i in 0 until unassignedArr.length()) {
                        unassignedArr.optJSONObject(i)?.let { unassigned.add(UserModel.fromJson(it)) }
                    }
                }
                onSuccess(RoomsOverview(rooms, unassigned))
            },
            onError = onError
        )
    }

    fun getRoomDetail(
        context: Context,
        roomId: String,
        onSuccess: (RoomDetailResult) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/rooms/$roomId", null,
            onSuccess = { json ->
                val room = RoomModel.fromJson(json.optJSONObject("room"))
                val devArr = json.optJSONArray("devices")
                val devices = mutableListOf<DeviceModel>()
                if (devArr != null) {
                    for (i in 0 until devArr.length()) {
                        devArr.optJSONObject(i)?.let { devices.add(DeviceModel.fromJson(it)) }
                    }
                }
                onSuccess(RoomDetailResult(room, devices))
            },
            onError = onError
        )
    }

    fun createRoom(
        context: Context,
        roomName: String,
        floor: String,
        price: Long,
        capacity: Int,
        esp32Id: String,
        roomCode: String = "",
        onSuccess: (RoomModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("roomName", roomName)
            put("floor", floor)
            put("price", price)
            put("capacity", capacity)
            put("esp32Id", esp32Id)
            if (roomCode.isNotBlank()) put("roomCode", roomCode)
        }
        request(context, "POST", "/api/rooms", body,
            onSuccess = { json -> onSuccess(RoomModel.fromJson(json.optJSONObject("room"))) },
            onError = onError
        )
    }

    fun updateRoom(
        context: Context,
        roomId: String,
        roomName: String,
        floor: String,
        price: Long,
        capacity: Int,
        status: String,
        esp32Id: String,
        roomCode: String,
        onSuccess: (RoomModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("roomName", roomName)
            put("floor", floor)
            put("price", price)
            put("capacity", capacity)
            put("status", status)
            put("esp32Id", esp32Id)
            put("roomCode", roomCode)
        }
        request(context, "PUT", "/api/rooms/$roomId", body,
            onSuccess = { json -> onSuccess(RoomModel.fromJson(json.optJSONObject("room"))) },
            onError = onError
        )
    }

    fun deleteRoom(
        context: Context,
        roomId: String,
        onSuccess: () -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "DELETE", "/api/rooms/$roomId", null,
            onSuccess = { onSuccess() },
            onError = onError
        )
    }

    fun assignUserToRoom(
        context: Context,
        roomId: String,
        userId: String,
        onSuccess: (RoomModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply { put("userId", userId) }
        request(context, "POST", "/api/rooms/$roomId/assign-user", body,
            onSuccess = { json -> onSuccess(RoomModel.fromJson(json.optJSONObject("room"))) },
            onError = onError
        )
    }

    fun removeUserFromRoom(
        context: Context,
        roomId: String,
        userId: String,
        onSuccess: (RoomModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply { put("userId", userId) }
        request(context, "POST", "/api/rooms/$roomId/remove-user", body,
            onSuccess = { json -> onSuccess(RoomModel.fromJson(json.optJSONObject("room"))) },
            onError = onError
        )
    }

    fun sendSmartRoomCommand(
        context: Context,
        roomId: String,
        mode: String? = null,
        brightness: Int? = null,
        targetLightPercent: Int? = null,
        noPresenceOffSeconds: Int? = null,
        noPresenceOffEnabled: Boolean? = null,
        nightAutoEnabled: Boolean? = null,
        power: Boolean? = null,
        onSuccess: (SmartRoomStatus?) -> Unit = {},
        onError: (ApiError) -> Unit = {}
    ) {
        val body = JSONObject().apply {
            if (mode != null) put("mode", mode)
            if (brightness != null) put("brightness", brightness)
            if (targetLightPercent != null) put("targetLightPercent", targetLightPercent)
            if (noPresenceOffSeconds != null) put("noPresenceOffSeconds", noPresenceOffSeconds)
            if (noPresenceOffEnabled != null) put("noPresenceOffEnabled", noPresenceOffEnabled)
            if (nightAutoEnabled != null) put("nightAutoEnabled", nightAutoEnabled)
            if (power != null) put("power", power)
        }
        request(context, "POST", "/api/rooms/$roomId/smart-cmd", body,
            onSuccess = { json ->
                onSuccess(SmartRoomStatus.fromJson(json.optJSONObject("smartStatus")))
            },
            onError = onError
        )
    }

    fun getTenants(
        context: Context,
        onSuccess: (List<UserModel>) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/users", null,
            onSuccess = { json ->
                val arr = json.optJSONArray("users")
                val list = mutableListOf<UserModel>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { list.add(UserModel.fromJson(it)) }
                    }
                }
                onSuccess(list)
            },
            onError = onError
        )
    }

    fun createTenant(
        context: Context,
        fullName: String,
        email: String,
        password: String,
        phone: String,
        roomId: String,
        onSuccess: (UserModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("fullName", fullName)
            put("email", email)
            put("password", password)
            put("phone", phone)
            put("roomId", roomId)
        }
        request(context, "POST", "/api/users", body,
            onSuccess = { json -> onSuccess(UserModel.fromJson(json.optJSONObject("user"))) },
            onError = onError
        )
    }

    // ==================== DEVICES ====================

    fun getDevices(
        context: Context,
        roomId: String? = null,
        onSuccess: (List<DeviceModel>) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val query = if (!roomId.isNullOrBlank()) "?roomId=$roomId" else ""
        request(context, "GET", "/api/devices$query", null,
            onSuccess = { json ->
                val arr = json.optJSONArray("devices")
                val list = mutableListOf<DeviceModel>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { list.add(DeviceModel.fromJson(it)) }
                    }
                }
                onSuccess(list)
            },
            onError = onError
        )
    }

    fun getDevice(
        context: Context,
        deviceId: String,
        onSuccess: (DeviceModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/devices/$deviceId", null,
            onSuccess = { json -> onSuccess(DeviceModel.fromJson(json.optJSONObject("device")!!)) },
            onError = onError
        )
    }

    fun createDevice(
        context: Context,
        device: DeviceModel,
        onSuccess: (DeviceModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "POST", "/api/devices", device.toJson(),
            onSuccess = { json -> onSuccess(DeviceModel.fromJson(json.optJSONObject("device")!!)) },
            onError = onError
        )
    }

    fun updateDevice(
        context: Context,
        device: DeviceModel,
        onSuccess: (DeviceModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "PUT", "/api/devices/${device.id}", device.toJson(),
            onSuccess = { json -> onSuccess(DeviceModel.fromJson(json.optJSONObject("device")!!)) },
            onError = onError
        )
    }

    fun toggleDevice(
        context: Context,
        deviceId: String,
        isOn: Boolean,
        onSuccess: (DeviceModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply { put("isOn", isOn) }
        request(context, "PATCH", "/api/devices/$deviceId/toggle", body,
            onSuccess = { json -> onSuccess(DeviceModel.fromJson(json.optJSONObject("device")!!)) },
            onError = onError
        )
    }

    fun updateDeviceStatus(
        context: Context,
        deviceId: String,
        status: String,
        note: String? = null,
        onSuccess: (DeviceModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("status", status)
            if (note != null) put("note", note)
        }
        request(context, "PATCH", "/api/devices/$deviceId/status", body,
            onSuccess = { json -> onSuccess(DeviceModel.fromJson(json.optJSONObject("device")!!)) },
            onError = onError
        )
    }

    fun updateDeviceProvision(
        context: Context,
        deviceId: String,
        provisionStatus: String,
        provisionMessage: String,
        onSuccess: (DeviceModel) -> Unit = {},
        onError: (ApiError) -> Unit = {}
    ) {
        val body = JSONObject().apply {
            put("provisionStatus", provisionStatus)
            put("provisionMessage", provisionMessage)
        }
        request(context, "PATCH", "/api/devices/$deviceId/provision", body,
            onSuccess = { json -> onSuccess(DeviceModel.fromJson(json.optJSONObject("device")!!)) },
            onError = onError
        )
    }

    fun deleteDevice(
        context: Context,
        deviceId: String,
        onSuccess: () -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "DELETE", "/api/devices/$deviceId", null,
            onSuccess = { onSuccess() },
            onError = onError
        )
    }

    // ==================== AI GATEWAY (.env.ai) ====================

    fun getAiStatus(
        context: Context,
        onSuccess: (JSONObject) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/ai/status", null,
            onSuccess = onSuccess,
            onError = onError
        )
    }

    fun analyzeItemImage(
        context: Context,
        imageBase64: String,
        onSuccess: (AiAnalysisResult) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply { put("imageBase64", imageBase64) }
        request(context, "POST", "/api/ai/analyze-item", body,
            onSuccess = { json ->
                val result = json.optJSONObject("result") ?: JSONObject()
                onSuccess(
                    AiAnalysisResult(
                        providerId = json.optString("providerId", ""),
                        providerName = json.optString("providerName", ""),
                        model = json.optString("model", ""),
                        name = result.optString("name", ""),
                        category = result.optString("category", "Khác"),
                        note = result.optString("note", ""),
                        isElectronic = result.optBoolean("isElectronic", false)
                    )
                )
            },
            onError = onError
        )
    }

    fun chatWithAi(
        context: Context,
        message: String,
        history: List<AiChatMessage>,
        roomId: String = "",
        onSuccess: (AiChatResult) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val historyArr = org.json.JSONArray()
        history.takeLast(6).forEach { msg ->
            historyArr.put(
                JSONObject().apply {
                    put("role", msg.role)
                    put("text", msg.text)
                }
            )
        }
        val body = JSONObject().apply {
            put("message", message)
            put("history", historyArr)
            if (roomId.isNotBlank()) put("roomId", roomId)
        }
        request(context, "POST", "/api/ai/chat", body,
            onSuccess = { json ->
                val actionObj = json.optJSONObject("proposedAction")
                val action = if (actionObj != null) {
                    val actionType = actionObj.optString("type", "CREATE_DEVICE")
                    if (actionType == "SEND_NOTIFICATION") {
                        val notif = parseProposedNotification(actionObj.optJSONObject("notification"))
                        if (notif != null) {
                            ProposedAction(
                                type = "SEND_NOTIFICATION",
                                ownerType = "room",
                                roomId = actionObj.optString("roomId", notif.targetRoomId),
                                roomName = actionObj.optString("roomName", notif.targetRoomName),
                                notification = notif
                            )
                        } else null
                    } else {
                        val devObj = actionObj.optJSONObject("device")
                        val dev = parseProposedDevice(devObj)
                        if (dev != null) {
                            ProposedAction(
                                type = actionType,
                                targetDeviceId = actionObj.optString("targetDeviceId", ""),
                                previousName = actionObj.optString("previousName", ""),
                                ownerType = actionObj.optString("ownerType", "personal"),
                                roomId = actionObj.optString("roomId", ""),
                                roomName = actionObj.optString("roomName", ""),
                                esp32Id = actionObj.optString("esp32Id", ""),
                                device = dev
                            )
                        } else null
                    }
                } else {
                    val fallbackNotif = parseProposedNotification(json.optJSONObject("proposedNotification"))
                    if (fallbackNotif != null) {
                        ProposedAction(
                            type = "SEND_NOTIFICATION",
                            ownerType = "room",
                            roomId = fallbackNotif.targetRoomId,
                            roomName = fallbackNotif.targetRoomName,
                            notification = fallbackNotif
                        )
                    } else {
                        val fallbackDev = parseProposedDevice(json.optJSONObject("proposedDevice"))
                        if (fallbackDev != null) {
                            ProposedAction(type = "CREATE_DEVICE", device = fallbackDev)
                        } else null
                    }
                }
                onSuccess(
                    AiChatResult(
                        providerId = json.optString("providerId", ""),
                        providerName = json.optString("providerName", ""),
                        model = json.optString("model", ""),
                        reply = json.optString("reply", ""),
                        proposedAction = action
                    )
                )
            },
            onError = onError
        )
    }

    private fun parseProposedNotification(obj: JSONObject?): ProposedNotification? {
        if (obj == null) return null
        val title = obj.optString("title", "").trim()
        val message = obj.optString("message", "").trim()
        if (title.isBlank() || message.isBlank()) return null
        return ProposedNotification(
            targetScope = obj.optString("targetScope", "all"),
            targetRoomId = obj.optString("targetRoomId", ""),
            targetRoomName = obj.optString("targetRoomName", ""),
            targetUserId = obj.optString("targetUserId", ""),
            targetUserName = obj.optString("targetUserName", ""),
            targetLabel = obj.optString("targetLabel", "Toàn khu trọ"),
            category = obj.optString("category", "general"),
            title = title,
            message = message
        )
    }

    // ==================== NOTIFICATIONS ====================

    fun getNotifications(
        context: Context,
        onSuccess: (List<NotificationModel>, unreadCount: Int) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/notifications", null,
            onSuccess = { json ->
                val arr = json.optJSONArray("notifications")
                val list = mutableListOf<NotificationModel>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { list.add(NotificationModel.fromJson(it)) }
                    }
                }
                val unreadCount = json.optInt("unreadCount", list.count { !it.isRead })
                onSuccess(list, unreadCount)
            },
            onError = onError
        )
    }

    fun sendNotification(
        context: Context,
        targetScope: String,
        targetRoomId: String,
        targetUserId: String,
        category: String,
        title: String,
        message: String,
        onSuccess: (NotificationModel) -> Unit,
        onError: (ApiError) -> Unit,
        imageBase64: String = ""
    ) {
        val body = JSONObject().apply {
            put("targetScope", targetScope)
            put("targetRoomId", targetRoomId)
            put("targetUserId", targetUserId)
            put("category", category)
            put("title", title)
            put("message", message)
            if (imageBase64.isNotBlank()) put("imageBase64", imageBase64)
        }
        request(context, "POST", "/api/notifications", body,
            onSuccess = { json ->
                onSuccess(NotificationModel.fromJson(json.optJSONObject("notification")))
            },
            onError = onError
        )
    }

    fun markNotificationRead(
        context: Context,
        notificationId: String,
        onSuccess: () -> Unit = {},
        onError: (ApiError) -> Unit = {}
    ) {
        request(context, "PATCH", "/api/notifications/$notificationId/read", JSONObject(),
            onSuccess = { onSuccess() },
            onError = onError
        )
    }

    fun markAllNotificationsRead(
        context: Context,
        onSuccess: () -> Unit = {},
        onError: (ApiError) -> Unit = {}
    ) {
        request(context, "POST", "/api/notifications/read-all", JSONObject(),
            onSuccess = { onSuccess() },
            onError = onError
        )
    }

    fun deleteNotification(
        context: Context,
        notificationId: String,
        onSuccess: () -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "DELETE", "/api/notifications/$notificationId", null,
            onSuccess = { onSuccess() },
            onError = onError
        )
    }

    // ==================== CHAT ====================

    fun getChatUnreadSummary(
        context: Context,
        onSuccess: (unreadMessages: Int, unreadNotifications: Int, totalUnread: Int) -> Unit,
        onError: (ApiError) -> Unit = {}
    ) {
        request(context, "GET", "/api/chat/unread-summary", null,
            onSuccess = { json ->
                onSuccess(
                    json.optInt("unreadMessages", 0),
                    json.optInt("unreadNotifications", 0),
                    json.optInt("totalUnread", 0)
                )
            },
            onError = onError
        )
    }

    fun getChatContacts(
        context: Context,
        onSuccess: (List<ChatContactModel>) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/chat/contacts", null,
            onSuccess = { json ->
                val arr = json.optJSONArray("contacts")
                val list = mutableListOf<ChatContactModel>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { list.add(ChatContactModel.fromJson(it)) }
                    }
                }
                onSuccess(list)
            },
            onError = onError
        )
    }

    fun getChatConversations(
        context: Context,
        onSuccess: (List<ChatConversationModel>, totalUnreadMessages: Int) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/chat/conversations", null,
            onSuccess = { json ->
                val arr = json.optJSONArray("conversations")
                val list = mutableListOf<ChatConversationModel>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { list.add(ChatConversationModel.fromJson(it)) }
                    }
                }
                val totalUnread = json.optInt("totalUnreadMessages", list.sumOf { it.unreadCount })
                onSuccess(list, totalUnread)
            },
            onError = onError
        )
    }

    fun openDirectChat(
        context: Context,
        peerUid: String,
        onSuccess: (ChatConversationModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply { put("peerUid", peerUid) }
        request(context, "POST", "/api/chat/conversations/direct", body,
            onSuccess = { json ->
                onSuccess(ChatConversationModel.fromJson(json.optJSONObject("conversation")))
            },
            onError = onError
        )
    }

    fun getChatMessages(
        context: Context,
        conversationId: String,
        onSuccess: (ChatConversationModel, List<ChatMessageModel>) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val encodedId = java.net.URLEncoder.encode(conversationId, "UTF-8")
        request(context, "GET", "/api/chat/conversations/$encodedId/messages?limit=100", null,
            onSuccess = { json ->
                val conv = ChatConversationModel.fromJson(json.optJSONObject("conversation"))
                val arr = json.optJSONArray("messages")
                val list = mutableListOf<ChatMessageModel>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { list.add(ChatMessageModel.fromJson(it)) }
                    }
                }
                onSuccess(conv, list)
            },
            onError = onError
        )
    }

    fun sendChatMessage(
        context: Context,
        conversationId: String,
        text: String,
        imageBase64: String = "",
        onSuccess: (ChatMessageModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val encodedId = java.net.URLEncoder.encode(conversationId, "UTF-8")
        val body = JSONObject().apply {
            put("text", text)
            if (imageBase64.isNotBlank()) put("imageBase64", imageBase64)
        }
        request(context, "POST", "/api/chat/conversations/$encodedId/messages", body,
            onSuccess = { json ->
                onSuccess(ChatMessageModel.fromJson(json.optJSONObject("message")))
            },
            onError = onError
        )
    }

    fun markChatConversationRead(
        context: Context,
        conversationId: String,
        onSuccess: () -> Unit = {},
        onError: (ApiError) -> Unit = {}
    ) {
        val encodedId = java.net.URLEncoder.encode(conversationId, "UTF-8")
        request(context, "POST", "/api/chat/conversations/$encodedId/read", JSONObject(),
            onSuccess = { onSuccess() },
            onError = onError
        )
    }

    fun deleteChatMessage(
        context: Context,
        messageId: String,
        onSuccess: () -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val encodedId = java.net.URLEncoder.encode(messageId, "UTF-8")
        request(context, "DELETE", "/api/chat/messages/$encodedId", null,
            onSuccess = { onSuccess() },
            onError = onError
        )
    }

    // ---- Rent Checklist ----

    fun getRentChecklists(
        context: Context,
        monthKey: String? = null,
        roomId: String? = null,
        onSuccess: (monthKey: String, currentMonthKey: String, items: List<RentChecklistModel>, summary: RentSummary) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val params = mutableListOf<String>()
        if (!monthKey.isNullOrBlank()) {
            params.add("month=${java.net.URLEncoder.encode(monthKey, "UTF-8")}")
        }
        if (!roomId.isNullOrBlank()) {
            params.add("roomId=${java.net.URLEncoder.encode(roomId, "UTF-8")}")
        }
        val path = if (params.isEmpty()) "/api/rent" else "/api/rent?${params.joinToString("&")}"
        request(context, "GET", path, null,
            onSuccess = { json ->
                val arr = json.optJSONArray("items") ?: JSONArray()
                val items = mutableListOf<RentChecklistModel>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { items.add(RentChecklistModel.fromJson(it)) }
                }
                val summary = RentSummary.fromJson(json.optJSONObject("summary"))
                onSuccess(
                    json.optString("monthKey", ""),
                    json.optString("currentMonthKey", ""),
                    items,
                    summary
                )
            },
            onError = onError
        )
    }

    fun generateRentChecklists(
        context: Context,
        monthKey: String,
        includeEmpty: Boolean = false,
        dueDay: Int = 5,
        onSuccess: (createdCount: Int) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("monthKey", monthKey)
            put("includeEmpty", includeEmpty)
            put("dueDay", dueDay)
        }
        request(context, "POST", "/api/rent/generate", body,
            onSuccess = { json -> onSuccess(json.optInt("createdCount", 0)) },
            onError = onError
        )
    }

    fun updateRentChecklist(
        context: Context,
        rentId: String,
        amount: Long? = null,
        dueDate: Long? = null,
        isPaid: Boolean? = null,
        note: String? = null,
        onSuccess: (RentChecklistModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            if (amount != null) put("amount", amount)
            if (dueDate != null) put("dueDate", dueDate)
            if (isPaid != null) put("isPaid", isPaid)
            if (note != null) put("note", note)
        }
        request(context, "PUT", "/api/rent/$rentId", body,
            onSuccess = { json ->
                val obj = json.optJSONObject("item") ?: JSONObject()
                onSuccess(RentChecklistModel.fromJson(obj))
            },
            onError = onError
        )
    }

    fun sendRentReminder(
        context: Context,
        rentId: String,
        onSuccess: () -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "POST", "/api/rent/$rentId/remind", JSONObject(),
            onSuccess = { onSuccess() },
            onError = onError
        )
    }

    // ---- Device Periodic Inspection ----

    fun getInspectionChecklist(
        context: Context,
        roomId: String? = null,
        state: String? = null,
        onSuccess: (items: List<DeviceModel>, summary: InspectionSummary) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val params = mutableListOf<String>()
        if (!roomId.isNullOrBlank()) {
            params.add("roomId=${java.net.URLEncoder.encode(roomId, "UTF-8")}")
        }
        if (!state.isNullOrBlank()) {
            params.add("state=${java.net.URLEncoder.encode(state, "UTF-8")}")
        }
        val path = if (params.isEmpty()) {
            "/api/devices/inspections/checklist"
        } else {
            "/api/devices/inspections/checklist?${params.joinToString("&")}"
        }
        request(context, "GET", path, null,
            onSuccess = { json ->
                val arr = json.optJSONArray("items") ?: JSONArray()
                val items = mutableListOf<DeviceModel>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { items.add(DeviceModel.fromJson(it)) }
                }
                val summary = InspectionSummary.fromJson(json.optJSONObject("summary"))
                onSuccess(items, summary)
            },
            onError = onError
        )
    }

    fun getDeviceInspections(
        context: Context,
        deviceId: String,
        onSuccess: (device: DeviceModel, history: List<DeviceInspectionModel>) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "GET", "/api/devices/$deviceId/inspections", null,
            onSuccess = { json ->
                val dev = DeviceModel.fromJson(json.optJSONObject("device") ?: JSONObject())
                val arr = json.optJSONArray("history") ?: JSONArray()
                val history = mutableListOf<DeviceInspectionModel>()
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { history.add(DeviceInspectionModel.fromJson(it)) }
                }
                onSuccess(dev, history)
            },
            onError = onError
        )
    }

    fun inspectDevice(
        context: Context,
        deviceId: String,
        resultStatus: String,
        note: String,
        inspectionCycleMonths: Int? = null,
        nextCheckAt: Long? = null,
        onSuccess: (DeviceModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            put("resultStatus", resultStatus)
            put("note", note)
            if (inspectionCycleMonths != null) put("inspectionCycleMonths", inspectionCycleMonths)
            if (nextCheckAt != null && nextCheckAt > 0L) put("nextCheckAt", nextCheckAt)
        }
        request(context, "POST", "/api/devices/$deviceId/inspect", body,
            onSuccess = { json ->
                onSuccess(DeviceModel.fromJson(json.optJSONObject("device") ?: JSONObject()))
            },
            onError = onError
        )
    }

    fun updateDeviceInspectionSchedule(
        context: Context,
        deviceId: String,
        inspectionCycleMonths: Int? = null,
        nextCheckAt: Long? = null,
        onSuccess: (DeviceModel) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        val body = JSONObject().apply {
            if (inspectionCycleMonths != null) put("inspectionCycleMonths", inspectionCycleMonths)
            if (nextCheckAt != null && nextCheckAt > 0L) put("nextCheckAt", nextCheckAt)
        }
        request(context, "PATCH", "/api/devices/$deviceId/inspection-schedule", body,
            onSuccess = { json ->
                onSuccess(DeviceModel.fromJson(json.optJSONObject("device") ?: JSONObject()))
            },
            onError = onError
        )
    }

    private fun parseProposedDevice(propObj: JSONObject?): ProposedDevice? {
        if (propObj == null) return null
        val name = propObj.optString("name", "")
        if (name.isBlank()) return null
        return ProposedDevice(
            name = name,
            category = propObj.optString("category", "other"),
            categoryDisplay = propObj.optString("categoryDisplay", "Khác"),
            purchasePrice = propObj.optString("purchasePrice", "0"),
            gpioPin = propObj.optLong("gpioPin", 0L),
            status = propObj.optString("status", "active"),
            note = propObj.optString("note", "")
        )
    }
}
