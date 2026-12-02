package com.example.doan20.network

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.example.doan20.model.DeviceModel
import com.example.doan20.model.RoomModel
import com.example.doan20.model.UserModel
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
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
        val name: String,
        val category: String,
        val categoryDisplay: String,
        val purchasePrice: String,
        val gpioPin: Long,
        val status: String,
        val note: String
    )

    data class AiChatMessage(
        val role: String, // "user" | "assistant"
        val text: String,
        val modelTag: String = "",
        var proposedDevice: ProposedDevice? = null,
        var isSaving: Boolean = false,
        var isAdded: Boolean = false,
        var savedDeviceId: String = ""
    )

    data class AiChatResult(
        val providerId: String,
        val providerName: String,
        val model: String,
        val reply: String,
        val proposedDevice: ProposedDevice? = null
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

        val builder = Request.Builder().url(url)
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

    fun turnOffAllRoomDevices(
        context: Context,
        roomId: String,
        onSuccess: (turnedOffCount: Int, mqttSent: Int) -> Unit,
        onError: (ApiError) -> Unit
    ) {
        request(context, "POST", "/api/rooms/$roomId/turn-off-all", JSONObject(),
            onSuccess = { json ->
                onSuccess(json.optInt("turnedOffCount", 0), json.optInt("mqttSent", 0))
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
        }
        request(context, "POST", "/api/ai/chat", body,
            onSuccess = { json ->
                val propObj = json.optJSONObject("proposedDevice")
                val proposed = if (propObj != null) {
                    ProposedDevice(
                        name = propObj.optString("name", ""),
                        category = propObj.optString("category", "other"),
                        categoryDisplay = propObj.optString("categoryDisplay", "Khác"),
                        purchasePrice = propObj.optString("purchasePrice", "0"),
                        gpioPin = propObj.optLong("gpioPin", 0L),
                        status = propObj.optString("status", "active"),
                        note = propObj.optString("note", "")
                    ).takeIf { it.name.isNotBlank() }
                } else {
                    null
                }
                onSuccess(
                    AiChatResult(
                        providerId = json.optString("providerId", ""),
                        providerName = json.optString("providerName", ""),
                        model = json.optString("model", ""),
                        reply = json.optString("reply", ""),
                        proposedDevice = proposed
                    )
                )
            },
            onError = onError
        )
    }
}
