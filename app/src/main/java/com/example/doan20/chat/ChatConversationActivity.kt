package com.example.doan20.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.doan20.R
import com.example.doan20.auth.LoginActivity
import com.example.doan20.databinding.ActivityChatConversationBinding
import com.example.doan20.model.ChatConversationModel
import com.example.doan20.model.ChatMessageModel
import com.example.doan20.network.ApiClient
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.utils.UiHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject

class ChatConversationActivity : AppCompatActivity() {

    private lateinit var binding: ActivityChatConversationBinding
    private lateinit var adapter: ChatMessageAdapter

    private var conversationId: String = ""
    private var conversationType: String = "direct"
    private var currentUid: String = ""
    private var isAdmin: Boolean = false
    private val messages = mutableListOf<ChatMessageModel>()
    private var selectedImageBase64: String = ""
    private var isSending = false
    private var isNearBottom = true

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        Thread {
            val encoded = UiHelper.encodeUriToResizedDataUrl(this, uri, maxDim = 720)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (encoded.isNullOrBlank()) {
                    Toast.makeText(this, "Không thể đọc ảnh đã chọn", Toast.LENGTH_SHORT).show()
                } else {
                    selectedImageBase64 = encoded
                    updateSelectedImagePreview()
                }
            }
        }.start()
    }

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, payload ->
        when (eventType) {
            "chat_message" -> {
                if (payload.optString("conversationId") == conversationId) {
                    val incoming = ChatMessageModel.fromJson(payload.optJSONObject("message"))
                    if (incoming.id.isNotBlank() && messages.none { it.id == incoming.id }) {
                        messages.add(incoming)
                        adapter.notifyItemInserted(messages.size - 1)
                        updateEmptyState()
                        binding.rvMessages.scrollToPosition(messages.size - 1)
                        if (incoming.senderUid != currentUid) {
                            ApiClient.markChatConversationRead(this, conversationId)
                        }
                    }
                }
            }
            "chat_message_deleted" -> {
                if (payload.optString("conversationId") == conversationId) {
                    val deletedId = payload.optString("messageId")
                    val idx = messages.indexOfFirst { it.id == deletedId }
                    if (idx >= 0) {
                        messages[idx].isDeleted = true
                        messages[idx].text = ""
                        messages[idx].imageBase64 = ""
                        messages[idx].canDelete = false
                        adapter.notifyItemChanged(idx)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val user = SessionManager.getCurrentUser(this)
        if (!SessionManager.isLoggedIn(this) || user == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID).orEmpty()
        if (conversationId.isBlank()) {
            finish()
            return
        }
        conversationType = intent.getStringExtra(EXTRA_TYPE)
            ?: if (conversationId.startsWith("room:")) "room" else "direct"
        currentUid = user.uid
        isAdmin = user.isAdmin()

        enableEdgeToEdge()
        binding = ActivityChatConversationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarAndImePadding(binding.root) { imeVisible ->
            if (imeVisible && isNearBottom && messages.isNotEmpty()) {
                binding.rvMessages.post {
                    binding.rvMessages.scrollToPosition(messages.size - 1)
                }
            }
        }

        binding.tvChatTitle.text = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Trò chuyện" }
        binding.tvChatSubtitle.text = intent.getStringExtra(EXTRA_SUBTITLE).orEmpty()
        binding.tvChatSubtitle.visibility =
            if (binding.tvChatSubtitle.text.isNullOrBlank()) View.GONE else View.VISIBLE

        setupRecyclerView()
        setupComposer()

        RealtimeClient.addListener(realtimeListener)
        RealtimeClient.connect(this)
        loadMessages()
    }

    override fun onResume() {
        super.onResume()
        if (conversationId.isNotBlank()) {
            loadMessages(silent = true)
        }
    }

    private fun setupRecyclerView() {
        adapter = ChatMessageAdapter(
            items = messages,
            currentUid = currentUid,
            isViewerAdmin = isAdmin,
            conversationType = conversationType,
            onImageClick = { imageBase64 ->
                ChatImageViewerDialog.show(this, imageBase64)
            },
            onMessageLongClick = { msg ->
                confirmRecallOrDelete(msg)
            }
        )
        binding.rvMessages.apply {
            val lm = LinearLayoutManager(this@ChatConversationActivity).apply {
                stackFromEnd = true
            }
            layoutManager = lm
            adapter = this@ChatConversationActivity.adapter

            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val lastVisible = lm.findLastVisibleItemPosition()
                    isNearBottom = messages.isEmpty() || lastVisible >= messages.size - 2
                }
            })

            addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
                if (bottom < oldBottom && isNearBottom && messages.isNotEmpty()) {
                    post { scrollToPosition(messages.size - 1) }
                }
            }

            val tapDetector = GestureDetector(
                this@ChatConversationActivity,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onSingleTapUp(e: MotionEvent): Boolean {
                        if (binding.etMessageInput.hasFocus()) {
                            UiHelper.hideKeyboard(binding.etMessageInput)
                        }
                        return false
                    }
                }
            )
            addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    tapDetector.onTouchEvent(e)
                    return false
                }
            })
        }

        binding.tvEmptyMessages.setOnClickListener {
            UiHelper.hideKeyboard(binding.etMessageInput)
        }
    }

    private fun setupComposer() {
        binding.ivBack.setOnClickListener { finish() }
        binding.btnAttachImage.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }
        binding.btnRemoveSelectedImage.setOnClickListener {
            selectedImageBase64 = ""
            updateSelectedImagePreview()
        }
        binding.btnSendMessage.setOnClickListener {
            sendCurrentMessage()
        }
    }

    private fun updateSelectedImagePreview() {
        if (selectedImageBase64.isBlank()) {
            binding.layoutSelectedImagePreview.visibility = View.GONE
        } else {
            binding.layoutSelectedImagePreview.visibility = View.VISIBLE
            UiHelper.loadBase64Image(binding.ivSelectedImagePreview, selectedImageBase64, R.drawable.app_logo)
        }
    }

    private fun loadMessages(silent: Boolean = false) {
        ApiClient.getChatMessages(
            context = this,
            conversationId = conversationId,
            onSuccess = { conv, loaded ->
                if (isFinishing || isDestroyed) return@getChatMessages
                if (conv.title.isNotBlank()) binding.tvChatTitle.text = conv.title
                if (conv.subtitle.isNotBlank()) {
                    binding.tvChatSubtitle.text = conv.subtitle
                    binding.tvChatSubtitle.visibility = View.VISIBLE
                }
                messages.clear()
                messages.addAll(loaded)
                adapter.notifyDataSetChanged()
                updateEmptyState()
                if (messages.isNotEmpty()) {
                    binding.rvMessages.scrollToPosition(messages.size - 1)
                }
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@getChatMessages
                if (!silent) {
                    Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
                }
                if (err.statusCode == 403 || err.statusCode == 404) {
                    finish()
                }
            }
        )
    }

    private fun sendCurrentMessage() {
        if (isSending) return
        val text = binding.etMessageInput.text?.toString()?.trim().orEmpty()
        val image = selectedImageBase64
        if (text.isBlank() && image.isBlank()) return

        isSending = true
        binding.btnSendMessage.isEnabled = false
        ApiClient.sendChatMessage(
            context = this,
            conversationId = conversationId,
            text = text,
            imageBase64 = image,
            onSuccess = { sent ->
                if (isFinishing || isDestroyed) return@sendChatMessage
                isSending = false
                binding.btnSendMessage.isEnabled = true
                binding.etMessageInput.text?.clear()
                selectedImageBase64 = ""
                updateSelectedImagePreview()
                if (messages.none { it.id == sent.id }) {
                    messages.add(sent)
                    adapter.notifyItemInserted(messages.size - 1)
                    updateEmptyState()
                    binding.rvMessages.scrollToPosition(messages.size - 1)
                }
            },
            onError = { err ->
                if (isFinishing || isDestroyed) return@sendChatMessage
                isSending = false
                binding.btnSendMessage.isEnabled = true
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun confirmRecallOrDelete(msg: ChatMessageModel) {
        val isMine = msg.senderUid == currentUid
        val title = if (isMine) "Thu hồi tin nhắn?" else "Xóa tin nhắn của ${msg.senderName}?"
        val body = if (isMine) {
            "Tin nhắn sẽ bị thu hồi với mọi người trong cuộc trò chuyện."
        } else {
            "Với tư cách Chủ nhà, bạn sẽ xóa tin nhắn này khỏi nhóm phòng."
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton(if (isMine) "Thu hồi" else "Xóa") { _, _ ->
                ApiClient.deleteChatMessage(
                    context = this,
                    messageId = msg.id,
                    onSuccess = {
                        if (isFinishing || isDestroyed) return@deleteChatMessage
                        val idx = messages.indexOfFirst { it.id == msg.id }
                        if (idx >= 0) {
                            messages[idx].isDeleted = true
                            messages[idx].text = ""
                            messages[idx].imageBase64 = ""
                            messages[idx].canDelete = false
                            adapter.notifyItemChanged(idx)
                        }
                    },
                    onError = { err ->
                        Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                    }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun updateEmptyState() {
        val empty = messages.isEmpty()
        binding.tvEmptyMessages.visibility = if (empty) View.VISIBLE else View.GONE
        binding.rvMessages.visibility = if (empty) View.GONE else View.VISIBLE
    }

    override fun onDestroy() {
        super.onDestroy()
        RealtimeClient.removeListener(realtimeListener)
    }

    companion object {
        const val EXTRA_CONVERSATION_ID = "EXTRA_CONVERSATION_ID"
        const val EXTRA_TITLE = "EXTRA_TITLE"
        const val EXTRA_SUBTITLE = "EXTRA_SUBTITLE"
        const val EXTRA_TYPE = "EXTRA_TYPE"

        fun launch(context: Context, conv: ChatConversationModel) {
            val intent = Intent(context, ChatConversationActivity::class.java).apply {
                putExtra(EXTRA_CONVERSATION_ID, conv.id)
                putExtra(EXTRA_TITLE, conv.title)
                putExtra(EXTRA_SUBTITLE, conv.subtitle)
                putExtra(EXTRA_TYPE, conv.type)
            }
            context.startActivity(intent)
        }
    }
}
