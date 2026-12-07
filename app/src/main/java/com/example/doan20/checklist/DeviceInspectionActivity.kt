package com.example.doan20.checklist

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.doan20.R
import com.example.doan20.databinding.ActivityDeviceInspectionBinding
import com.example.doan20.model.DeviceModel
import com.example.doan20.model.InspectionSummary
import com.example.doan20.network.ApiClient
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.user.ItemDetailActivity
import com.example.doan20.utils.InspectionDialogHelper
import com.example.doan20.utils.UiHelper
import org.json.JSONObject

class DeviceInspectionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDeviceInspectionBinding
    private lateinit var adapter: DeviceInspectionAdapter

    private var isAdmin: Boolean = false
    private var roomIdFilter: String = ""
    private var roomNameFilter: String = ""
    private var activeFilter: String = "all" // all | need_check | overdue | electronic | normal

    private val allDevices = mutableListOf<DeviceModel>()
    private var summary = InspectionSummary()

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, _ ->
        if (eventType == "devices_changed") {
            loadChecklist()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityDeviceInspectionBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarPadding(binding.root)

        val currentUser = SessionManager.getCurrentUser(this)
        isAdmin = currentUser?.isAdmin() == true
        roomIdFilter = intent.getStringExtra("ROOM_ID").orEmpty()
        roomNameFilter = intent.getStringExtra("ROOM_NAME").orEmpty()

        setupUI()
        setupListeners()
        RealtimeClient.addListener(realtimeListener)
        loadChecklist()
    }

    override fun onResume() {
        super.onResume()
        loadChecklist()
    }

    private fun setupUI() {
        if (roomNameFilter.isNotBlank()) {
            binding.tvInspectionTitle.text = "Kiểm tra đồ - $roomNameFilter"
        } else if (isAdmin) {
            binding.tvInspectionTitle.text = "Checklist kiểm tra đồ (Toàn khu)"
        } else {
            binding.tvInspectionTitle.text = "Kiểm tra đồ phòng của bạn"
        }

        adapter = DeviceInspectionAdapter(
            devices = emptyList(),
            onItemClick = { device ->
                val intent = Intent(this, ItemDetailActivity::class.java).apply {
                    putExtra("DEVICE_ID", device.id)
                    putExtra("USER_ID", device.userId)
                    putExtra("IS_ADMIN", isAdmin)
                    putExtra("OWNER_NAME", device.roomName.ifBlank { "Tài sản phòng" })
                }
                startActivity(intent)
            },
            onInspectClick = { device ->
                InspectionDialogHelper.showInspectDialog(this, device) {
                    loadChecklist()
                }
            },
            onScheduleClick = { device ->
                InspectionDialogHelper.showScheduleDialog(this, device) {
                    loadChecklist()
                }
            }
        )

        binding.rvInspectionChecklist.apply {
            layoutManager = LinearLayoutManager(this@DeviceInspectionActivity)
            adapter = this@DeviceInspectionActivity.adapter
        }
    }

    private fun setupListeners() {
        binding.ivBackInspection.setOnClickListener { finish() }

        binding.etSearchInspection.doAfterTextChanged {
            applyFilters()
        }

        binding.chipGroupInspectionFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.chipInspAll
            activeFilter = when (id) {
                R.id.chipInspNeedCheck -> "need_check"
                R.id.chipInspOverdue -> "overdue"
                R.id.chipInspElectronic -> "electronic"
                R.id.chipInspNormal -> "normal"
                else -> "all"
            }
            applyFilters()
        }
    }

    private fun loadChecklist() {
        ApiClient.getInspectionChecklist(
            context = this,
            roomId = if (isAdmin && roomIdFilter.isNotBlank()) roomIdFilter else null,
            onSuccess = { items, inspSummary ->
                if (isFinishing || isDestroyed) return@getInspectionChecklist
                allDevices.clear()
                allDevices.addAll(items)
                summary = inspSummary
                binding.tvInspTotal.text = summary.total.toString()
                binding.tvInspOverdue.text = summary.overdueCount.toString()
                binding.tvInspDueSoon.text = summary.dueSoonCount.toString()
                applyFilters()
            },
            onError = { err ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private fun applyFilters() {
        val query = binding.etSearchInspection.text?.toString()?.trim()?.lowercase().orEmpty()
        val filtered = allDevices.filter { dev ->
            val matchesFilter = when (activeFilter) {
                "need_check" -> dev.isInspectionOverdue() || dev.isInspectionDueSoon()
                "overdue" -> dev.isInspectionOverdue()
                "electronic" -> dev.isElectronic()
                "normal" -> !dev.isElectronic()
                else -> true
            }
            val matchesQuery = query.isBlank() ||
                dev.name.lowercase().contains(query) ||
                dev.roomName.lowercase().contains(query) ||
                dev.getCategoryDisplayName().lowercase().contains(query)
            matchesFilter && matchesQuery
        }

        adapter.updateData(filtered)
        binding.tvEmptyInspection.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        super.onDestroy()
        RealtimeClient.removeListener(realtimeListener)
    }
}
