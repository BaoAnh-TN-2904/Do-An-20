package com.example.doan20.network

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet

object RealtimeClient {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(eventType: String, payload: JSONObject) -> Unit>()

    private var webSocket: WebSocket? = null
    private var appContext: Context? = null
    private var shouldStayConnected = false

    fun addListener(listener: (eventType: String, payload: JSONObject) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (eventType: String, payload: JSONObject) -> Unit) {
        listeners.remove(listener)
    }

    @Synchronized
    fun connect(context: Context) {
        appContext = context.applicationContext
        shouldStayConnected = true
        if (webSocket != null) return
        openSocket()
    }

    @Synchronized
    private fun openSocket() {
        val ctx = appContext ?: return
        if (!shouldStayConnected) return
        val token = SessionManager.getToken(ctx)
        if (token.isBlank()) return

        val httpUrl = SessionManager.getServerBaseUrl(ctx)
        if (httpUrl.toHttpUrlOrNull() == null) return
        val wsUrl = when {
            httpUrl.startsWith("https://", ignoreCase = true) -> "wss://" + httpUrl.substring(8)
            httpUrl.startsWith("http://", ignoreCase = true) -> "ws://" + httpUrl.substring(7)
            else -> "ws://$httpUrl"
        } + "/ws?token=$token"

        val request = try {
            Request.Builder().url(wsUrl).build()
        } catch (_: IllegalArgumentException) {
            return
        }
        webSocket = ApiClient.httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val obj = JSONObject(text)
                    val type = obj.optString("type", "")
                    if (type.isNotBlank() && type != "connected") {
                        mainHandler.post {
                            listeners.forEach { it(type, obj) }
                        }
                    }
                } catch (_: Exception) {
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                clearAndScheduleReconnect()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                clearAndScheduleReconnect()
            }
        })
    }

    @Synchronized
    private fun clearAndScheduleReconnect() {
        webSocket = null
        if (shouldStayConnected) {
            mainHandler.postDelayed({ openSocket() }, 4000)
        }
    }

    @Synchronized
    fun disconnect() {
        shouldStayConnected = false
        mainHandler.removeCallbacksAndMessages(null)
        try {
            webSocket?.close(1000, "logout")
        } catch (_: Exception) {
        }
        webSocket = null
    }
}
