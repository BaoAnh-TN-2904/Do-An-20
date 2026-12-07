package com.example.doan20.checklist

import android.app.DatePickerDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.doan20.R
import com.example.doan20.databinding.ActivityRentChecklistBinding
import com.example.doan20.model.RentChecklistModel
import com.example.doan20.model.RentSummary
import com.example.doan20.network.ApiClient
import com.example.doan20.network.RealtimeClient
import com.example.doan20.network.SessionManager
import com.example.doan20.utils.UiHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class RentChecklistActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRentChecklistBinding
    private lateinit var adapter: RentChecklistAdapter

    private var isAdmin: Boolean = false
    private var selectedRoomId: String = ""
    private var selectedMonthKey: String = SimpleDateFormat("yyyy-MM", Locale.getDefault()).format(Date())
    private var activeFilter: String = "all" // all | unpaid | paid | overdue

    private val allItems = mutableListOf<RentChecklistModel>()
    private var latestSummary = RentSummary()

    private val realtimeListener: (String, JSONObject) -> Unit = { eventType, _ ->
        if (eventType == "rent_changed" || eventType == "rooms_changed") {
            loadRentData()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityRentChecklistBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarPadding(binding.root)

        val currentUser = SessionManager.getCurrentUser(this)
        isAdmin = currentUser?.isAdmin() == true
        selectedRoomId = intent.getStringExtra("ROOM_ID").orEmpty()
        intent.getStringExtra("MONTH_KEY")?.takeIf { it.isNotBlank() }?.let {
            selectedMonthKey = it
        }

        setupUI()
        setupListeners()
        RealtimeClient.addListener(realtimeListener)
        loadRentData()
    }

    private fun setupUI() {
        adapter = RentChecklistAdapter(
            items = emptyList(),
            isAdmin = isAdmin,
            onTogglePaid = { item, isPaid ->
                ApiClient.updateRentChecklist(
                    context = this,
                    rentId = item.id,
                    isPaid = isPaid,
                    onSuccess = {
                        val msg = if (isPaid) "Đã đánh dấu ${item.roomName} đã đóng tiền" else "Đã bỏ tích đóng tiền ${item.roomName}"
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                        loadRentData()
                    },
                    onError = { err ->
                        Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
                        loadRentData()
                    }
                )
            },
            onEditClick = { item -> showEditRentDialog(item) },
            onRemindClick = { item -> sendReminder(item) }
        )

        binding.rvRentChecklist.apply {
            layoutManager = LinearLayoutManager(this@RentChecklistActivity)
            adapter = this@RentChecklistActivity.adapter
        }

        if (isAdmin) {
            binding.tvRentScreenTitle.text = if (selectedRoomId.isNotBlank()) "Tiền trọ phòng" else "Checklist Tiền trọ"
            binding.tvRentScreenSubtitle.text = "Chủ nhà có thể xem, sửa số tiền, hạn đóng và gửi nhắc"
            binding.btnGenerateMonth.visibility = View.VISIBLE
            binding.layoutMonthSelector.visibility = View.VISIBLE
            binding.scrollRentFilters.visibility = View.VISIBLE
        } else {
            binding.tvRentScreenTitle.text = "Tiền trọ phòng của bạn"
            binding.tvRentScreenSubtitle.text = "Chế độ chỉ xem — Lịch sử các kỳ tiền phòng hàng tháng"
            binding.btnGenerateMonth.visibility = View.GONE
            binding.layoutMonthSelector.visibility = View.GONE
            binding.scrollRentFilters.visibility = View.GONE
        }
        updateMonthHeader()
    }

    private fun setupListeners() {
        binding.ivBackRent.setOnClickListener { finish() }

        binding.btnPrevMonth.setOnClickListener {
            shiftMonth(-1)
        }

        binding.btnNextMonth.setOnClickListener {
            shiftMonth(1)
        }

        binding.btnGenerateMonth.setOnClickListener {
            if (!isAdmin) return@setOnClickListener
            ApiClient.generateRentChecklists(
                context = this,
                monthKey = selectedMonthKey,
                onSuccess = { count ->
                    Toast.makeText(
                        this,
                        if (count > 0) "Đã tạo $count mục tiền trọ cho ${formatMonthLabel(selectedMonthKey)}"
                        else "Các phòng đang ở đều đã có checklist kỳ này",
                        Toast.LENGTH_SHORT
                    ).show()
                    loadRentData()
                },
                onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
            )
        }

        binding.chipGroupRentFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: R.id.chipRentAll
            activeFilter = when (id) {
                R.id.chipRentUnpaid -> "unpaid"
                R.id.chipRentPaid -> "paid"
                R.id.chipRentOverdue -> "overdue"
                else -> "all"
            }
            applyFiltersAndRender()
        }
    }

    private fun shiftMonth(delta: Int) {
        val parts = selectedMonthKey.split("-")
        val cal = Calendar.getInstance()
        if (parts.size == 2) {
            cal.set(Calendar.YEAR, parts[0].toIntOrNull() ?: cal.get(Calendar.YEAR))
            cal.set(Calendar.MONTH, (parts[1].toIntOrNull() ?: (cal.get(Calendar.MONTH) + 1)) - 1)
        }
        cal.add(Calendar.MONTH, delta)
        selectedMonthKey = SimpleDateFormat("yyyy-MM", Locale.getDefault()).format(cal.time)
        updateMonthHeader()
        loadRentData()
    }

    private fun updateMonthHeader() {
        binding.tvSelectedMonth.text = formatMonthLabel(selectedMonthKey)
    }

    private fun formatMonthLabel(monthKey: String): String {
        val parts = monthKey.split("-")
        return if (parts.size == 2) "Tháng ${parts[1]}/${parts[0]}" else monthKey
    }

    private fun loadRentData() {
        ApiClient.getRentChecklists(
            context = this,
            monthKey = if (isAdmin) selectedMonthKey else null,
            roomId = if (isAdmin && selectedRoomId.isNotBlank()) selectedRoomId else null,
            onSuccess = { _, _, items, summary ->
                if (isFinishing || isDestroyed) return@getRentChecklists
                allItems.clear()
                allItems.addAll(items)
                latestSummary = summary
                applyFiltersAndRender()
            },
            onError = { err ->
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, err.message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private fun applyFiltersAndRender() {
        if (isAdmin) {
            binding.tvRentSummaryTitle.text = "Tổng quan ${formatMonthLabel(selectedMonthKey)}"
            binding.tvRentSummaryMain.text =
                "${latestSummary.paidCount}/${latestSummary.totalRooms} phòng đã đóng · ${latestSummary.overdueCount} quá hạn"
            binding.tvRentSummarySub.text =
                "Đã thu: ${UiHelper.formatNumber(latestSummary.paidAmount)}đ / ${UiHelper.formatNumber(latestSummary.totalAmount)}đ"
        } else {
            val latest = allItems.firstOrNull()
            val paidMonths = allItems.count { it.isPaid }
            val unpaidMonths = allItems.count { !it.isPaid }
            binding.tvRentSummaryTitle.text = latest?.roomName?.ifBlank { "Phòng của bạn" } ?: "Phòng của bạn"
            binding.tvRentSummaryMain.text = if (latest != null) {
                "${latest.getMonthDisplay()}: ${latest.getStatusLabel()}"
            } else {
                "Chưa có kỳ tiền trọ nào"
            }
            binding.tvRentSummarySub.text = if (latest != null) {
                "Số tiền kỳ mới nhất: ${latest.getFormattedAmount()} · Tổng $paidMonths đã đóng / $unpaidMonths chưa đóng"
            } else {
                "Chủ nhà chưa tạo kỳ thu cho phòng của bạn"
            }
        }

        val filtered = if (!isAdmin) {
            allItems
        } else {
            when (activeFilter) {
                "unpaid" -> allItems.filter { !it.isPaid }
                "paid" -> allItems.filter { it.isPaid }
                "overdue" -> allItems.filter { it.isOverdue }
                else -> allItems
            }
        }

        adapter.updateData(filtered)
        binding.tvEmptyRent.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showEditRentDialog(item: RentChecklistModel) {
        val dp = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * dp).toInt()
            setPadding(pad, (12 * dp).toInt(), pad, 0)
        }

        val etAmount = EditText(this).apply {
            hint = "Số tiền (VNĐ)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(item.amount.toString())
        }
        val etNote = EditText(this).apply {
            hint = "Ghi chú (VD: Đã chuyển khoản, tiền điện...)"
            setText(item.note)
        }

        var selectedDueMillis = item.dueDate
        val tvDue = TextView(this).apply {
            textSize = 14f
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        }
        fun refreshDueText() {
            val str = UiHelper.parseDateToDisplay(selectedDueMillis) ?: "Chưa đặt"
            tvDue.text = "Ngày đến hạn: $str (Chạm để đổi)"
        }
        refreshDueText()

        tvDue.setOnClickListener {
            val cal = Calendar.getInstance()
            if (selectedDueMillis > 0L) cal.timeInMillis = selectedDueMillis
            DatePickerDialog(
                this,
                { _, y, m, d ->
                    val picked = Calendar.getInstance().apply {
                        set(y, m, d, 9, 0, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    selectedDueMillis = picked.timeInMillis
                    refreshDueText()
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }

        container.addView(etAmount)
        container.addView(tvDue)
        container.addView(etNote)

        MaterialAlertDialogBuilder(this)
            .setTitle("Sửa tiền trọ - ${item.roomName}")
            .setView(container)
            .setPositiveButton("Lưu") { _, _ ->
                val newAmount = etAmount.text?.toString()?.trim()?.toLongOrNull() ?: item.amount
                val newNote = etNote.text?.toString()?.trim().orEmpty()
                ApiClient.updateRentChecklist(
                    context = this,
                    rentId = item.id,
                    amount = newAmount,
                    dueDate = selectedDueMillis,
                    note = newNote,
                    onSuccess = {
                        Toast.makeText(this, "Đã cập nhật tiền trọ ${item.roomName}", Toast.LENGTH_SHORT).show()
                        loadRentData()
                    },
                    onError = { err -> Toast.makeText(this, err.message, Toast.LENGTH_LONG).show() }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun sendReminder(item: RentChecklistModel) {
        ApiClient.sendRentReminder(
            context = this,
            rentId = item.id,
            onSuccess = {
                Toast.makeText(this, "Đã gửi thông báo nhắc tiền trọ tới ${item.roomName}", Toast.LENGTH_SHORT).show()
            },
            onError = { err ->
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        RealtimeClient.removeListener(realtimeListener)
    }
}
