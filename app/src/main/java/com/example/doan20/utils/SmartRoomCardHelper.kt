package com.example.doan20.utils

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.doan20.R
import com.example.doan20.databinding.LayoutSmartRoomCardBinding
import com.example.doan20.model.RoomModel
import com.example.doan20.model.SmartRoomStatus
import com.example.doan20.network.ApiClient
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object SmartRoomCardHelper {

    private val NO_PRESENCE_SECONDS_OPTIONS = intArrayOf(10, 30, 60, 180, 300)

    fun bind(
        context: Context,
        binding: LayoutSmartRoomCardBinding,
        room: RoomModel?,
        onStatusUpdated: (SmartRoomStatus?) -> Unit = {}
    ) {
        val status = room?.smartStatus
        if (room == null || status == null) {
            binding.cardSmartRoom.visibility = View.GONE
            return
        }

        binding.cardSmartRoom.visibility = View.VISIBLE

        if (status.online) {
            binding.tvSmartOnlineBadge.text = "● Online"
            binding.tvSmartOnlineBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
            binding.tvSmartOnlineBadge.setTextColor(Color.parseColor("#16A34A"))
        } else {
            binding.tvSmartOnlineBadge.text = "○ Offline"
            binding.tvSmartOnlineBadge.setBackgroundResource(R.drawable.bg_admin_badge_broken)
            binding.tvSmartOnlineBadge.setTextColor(Color.parseColor("#DC2626"))
        }

        if (status.presenceDetected) {
            binding.tvSmartPresenceBadge.text = "Có người · ${status.presenceSeconds}s"
            binding.tvSmartPresenceBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
            binding.tvSmartPresenceBadge.setTextColor(Color.parseColor("#16A34A"))
        } else {
            binding.tvSmartPresenceBadge.text = "Vắng người · ${status.presenceSeconds}s"
            binding.tvSmartPresenceBadge.setBackgroundResource(R.drawable.bg_badge_category)
            binding.tvSmartPresenceBadge.setTextColor(Color.parseColor("#64748B"))
        }

        binding.tvSmartSensors.text =
            "Trong phòng: ${status.ldrInDoorPercent}% · Ngoài trời: ${status.ldrOutDoorPercent}%"

        val modeKey = status.mode.trim().lowercase()
        styleModeButton(context, binding.btnSmartModeManual, modeKey == "manual")
        styleModeButton(context, binding.btnSmartModeAuto, modeKey == "auto")
        styleModeButton(context, binding.btnSmartModeAuto2, modeKey == "auto2")

        val isManual = modeKey == "manual"
        val activeValue = if (isManual) status.brightness else status.targetLightPercent
        binding.tvSmartSliderLabel.text = if (isManual) "Độ sáng đèn" else "Ngưỡng sáng mục tiêu"
        binding.tvSmartSliderValue.text = "$activeValue%"

        binding.seekSmartLevel.setOnSeekBarChangeListener(null)
        binding.seekSmartLevel.progress = activeValue.coerceIn(0, 100)
        binding.seekSmartLevel.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.tvSmartSliderValue.text = "$progress%"
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val value = seekBar?.progress ?: return
                if (isManual) {
                    sendCommand(context, room.id, mode = "manual", brightness = value, onUpdated = onStatusUpdated)
                } else {
                    sendCommand(context, room.id, mode = modeKey, targetLightPercent = value, onUpdated = onStatusUpdated)
                }
            }
        })

        binding.btnSmartModeManual.setOnClickListener {
            val targetPct = if (status.brightness > 0) status.brightness else 80
            sendCommand(context, room.id, mode = "manual", brightness = targetPct, onUpdated = onStatusUpdated)
        }
        binding.btnSmartModeAuto.setOnClickListener {
            sendCommand(context, room.id, mode = "auto", targetLightPercent = status.targetLightPercent, onUpdated = onStatusUpdated)
        }
        binding.btnSmartModeAuto2.setOnClickListener {
            sendCommand(context, room.id, mode = "auto2", targetLightPercent = status.targetLightPercent, onUpdated = onStatusUpdated)
        }

        binding.tvSmartNoPresenceSec.text = "${status.noPresenceOffSeconds}s"
        binding.tvSmartNoPresenceSec.setOnClickListener {
            val labels = NO_PRESENCE_SECONDS_OPTIONS.map { "${it} giây" }.toTypedArray()
            MaterialAlertDialogBuilder(context)
                .setTitle("Tự tắt đèn khi không có người sau")
                .setItems(labels) { _, idx ->
                    val sec = NO_PRESENCE_SECONDS_OPTIONS[idx]
                    binding.tvSmartNoPresenceSec.text = "${sec}s"
                    sendCommand(context, room.id, noPresenceOffSeconds = sec, onUpdated = onStatusUpdated)
                }
                .setNegativeButton("Hủy", null)
                .show()
        }

        binding.switchSmartNoPresence.setOnCheckedChangeListener(null)
        binding.switchSmartNoPresence.isChecked = status.noPresenceOffEnabled
        binding.switchSmartNoPresence.setOnCheckedChangeListener { _, isChecked ->
            sendCommand(context, room.id, noPresenceOffEnabled = isChecked, onUpdated = onStatusUpdated)
        }

        binding.switchSmartNightAuto.setOnCheckedChangeListener(null)
        binding.switchSmartNightAuto.isChecked = status.nightAutoEnabled
        binding.switchSmartNightAuto.setOnCheckedChangeListener { _, isChecked ->
            sendCommand(context, room.id, nightAutoEnabled = isChecked, onUpdated = onStatusUpdated)
        }
    }

    private fun styleModeButton(context: Context, btn: MaterialButton, selected: Boolean) {
        if (selected) {
            btn.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.primary_blue))
            btn.setTextColor(Color.WHITE)
            btn.strokeWidth = 0
        } else {
            btn.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.surface))
            btn.setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            btn.strokeWidth = (1 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
            btn.strokeColor = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.border))
        }
    }

    private fun sendCommand(
        context: Context,
        roomId: String,
        mode: String? = null,
        brightness: Int? = null,
        targetLightPercent: Int? = null,
        noPresenceOffSeconds: Int? = null,
        noPresenceOffEnabled: Boolean? = null,
        nightAutoEnabled: Boolean? = null,
        onUpdated: (SmartRoomStatus?) -> Unit
    ) {
        ApiClient.sendSmartRoomCommand(
            context = context,
            roomId = roomId,
            mode = mode,
            brightness = brightness,
            targetLightPercent = targetLightPercent,
            noPresenceOffSeconds = noPresenceOffSeconds,
            noPresenceOffEnabled = noPresenceOffEnabled,
            nightAutoEnabled = nightAutoEnabled,
            onSuccess = { updated -> onUpdated(updated) },
            onError = { err -> Toast.makeText(context, err.message, Toast.LENGTH_SHORT).show() }
        )
    }
}
