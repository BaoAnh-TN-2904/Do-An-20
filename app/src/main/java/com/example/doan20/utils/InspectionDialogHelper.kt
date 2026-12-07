package com.example.doan20.utils

import android.app.DatePickerDialog
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import com.example.doan20.model.DeviceModel
import com.example.doan20.network.ApiClient
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object InspectionDialogHelper {

    fun showInspectDialog(
        context: Context,
        device: DeviceModel,
        onUpdated: (DeviceModel) -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (20 * dp).toInt()
            val padV = (12 * dp).toInt()
            setPadding(padH, padV, padH, 0)
        }

        val defaultCycle = if (device.isElectronic()) 3 else 6
        val tvInfo = TextView(context).apply {
            text = "${device.getCategoryDisplayName()} · Mặc định $defaultCycle tháng/lần"
            textSize = 13f
        }
        container.addView(tvInfo)

        val rgResult = RadioGroup(context).apply {
            orientation = RadioGroup.HORIZONTAL
            setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val rbOk = RadioButton(context).apply {
            id = android.view.View.generateViewId()
            text = "Hoạt động tốt"
            isChecked = !device.isBroken()
        }
        val rbBroken = RadioButton(context).apply {
            id = android.view.View.generateViewId()
            text = "Hỏng / Cần sửa"
            isChecked = device.isBroken()
        }
        rgResult.addView(rbOk)
        rgResult.addView(rbBroken)
        container.addView(rgResult)

        val etNote = EditText(context).apply {
            hint = "Ghi chú tình trạng kiểm tra (tùy chọn)"
            setText(device.lastCheckNote)
        }
        container.addView(etNote)

        var selectedCycleMonths: Int = device.inspectionCycleMonths
        var customNextCheckAt: Long = 0L

        val tvNextPreview = TextView(context).apply {
            textSize = 13f
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
        }
        fun updatePreviewText() {
            val cycle = if (selectedCycleMonths > 0) selectedCycleMonths else defaultCycle
            val targetMillis = if (customNextCheckAt > 0L) {
                customNextCheckAt
            } else {
                Calendar.getInstance().apply { add(Calendar.MONTH, cycle) }.timeInMillis
            }
            val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(targetMillis))
            tvNextPreview.text = "Hạn kiểm tra kế tiếp: $dateStr (Chu kỳ $cycle tháng) — Chạm để đổi"
        }
        updatePreviewText()

        tvNextPreview.setOnClickListener {
            val cal = Calendar.getInstance()
            if (customNextCheckAt > 0L) {
                cal.timeInMillis = customNextCheckAt
            } else {
                val cycle = if (selectedCycleMonths > 0) selectedCycleMonths else defaultCycle
                cal.add(Calendar.MONTH, cycle)
            }
            DatePickerDialog(
                context,
                { _, y, m, d ->
                    val picked = Calendar.getInstance().apply {
                        set(y, m, d, 9, 0, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    customNextCheckAt = picked.timeInMillis
                    updatePreviewText()
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }
        container.addView(tvNextPreview)

        MaterialAlertDialogBuilder(context)
            .setTitle("Kiểm tra: ${device.name}")
            .setView(container)
            .setPositiveButton("Lưu kiểm tra") { _, _ ->
                val resultStatus = if (rgResult.checkedRadioButtonId == rbBroken.id) "broken" else "active"
                val note = etNote.text?.toString()?.trim().orEmpty()
                ApiClient.inspectDevice(
                    context = context,
                    deviceId = device.id,
                    resultStatus = resultStatus,
                    note = note,
                    inspectionCycleMonths = selectedCycleMonths,
                    nextCheckAt = if (customNextCheckAt > 0L) customNextCheckAt else null,
                    onSuccess = { updated ->
                        Toast.makeText(context, "Đã ghi nhận kiểm tra ${updated.name}", Toast.LENGTH_SHORT).show()
                        onUpdated(updated)
                    },
                    onError = { err ->
                        Toast.makeText(context, err.message, Toast.LENGTH_LONG).show()
                    }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    fun showScheduleDialog(
        context: Context,
        device: DeviceModel,
        onUpdated: (DeviceModel) -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padH = (20 * dp).toInt()
            val padV = (12 * dp).toInt()
            setPadding(padH, padV, padH, 0)
        }

        val defaultCycle = if (device.isElectronic()) 3 else 6
        val etCycle = EditText(context).apply {
            hint = "Chu kỳ kiểm tra (tháng, 0 = mặc định $defaultCycle tháng)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(if (device.inspectionCycleMonths > 0) device.inspectionCycleMonths.toString() else defaultCycle.toString())
        }
        container.addView(etCycle)

        var selectedNextMillis = device.nextCheckAt
        val tvDue = TextView(context).apply {
            textSize = 14f
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
        }
        fun renderDue() {
            val str = if (selectedNextMillis > 0L) {
                SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(selectedNextMillis))
            } else {
                "Tự động theo chu kỳ"
            }
            tvDue.text = "Ngày kiểm tra tiếp theo: $str (Chạm để chọn)"
        }
        renderDue()

        tvDue.setOnClickListener {
            val cal = Calendar.getInstance()
            if (selectedNextMillis > 0L) cal.timeInMillis = selectedNextMillis
            DatePickerDialog(
                context,
                { _, y, m, d ->
                    val picked = Calendar.getInstance().apply {
                        set(y, m, d, 9, 0, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                    selectedNextMillis = picked.timeInMillis
                    renderDue()
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }
        container.addView(tvDue)

        MaterialAlertDialogBuilder(context)
            .setTitle("Lịch kiểm tra: ${device.name}")
            .setView(container)
            .setPositiveButton("Lưu lịch") { _, _ ->
                val cycleVal = etCycle.text?.toString()?.trim()?.toIntOrNull() ?: 0
                ApiClient.updateDeviceInspectionSchedule(
                    context = context,
                    deviceId = device.id,
                    inspectionCycleMonths = cycleVal,
                    nextCheckAt = if (selectedNextMillis > 0L) selectedNextMillis else null,
                    onSuccess = { updated ->
                        Toast.makeText(context, "Đã cập nhật lịch kiểm tra", Toast.LENGTH_SHORT).show()
                        onUpdated(updated)
                    },
                    onError = { err ->
                        Toast.makeText(context, err.message, Toast.LENGTH_LONG).show()
                    }
                )
            }
            .setNegativeButton("Hủy", null)
            .show()
    }
}
