package com.example.doan20.user

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.doan20.R
import com.example.doan20.checklist.DeviceInspectionActivity
import com.example.doan20.checklist.RentChecklistActivity
import com.example.doan20.databinding.FragmentStatisticsBinding

class StatisticsFragment : Fragment(), MainActivity.DataRefreshable {

    private var _binding: FragmentStatisticsBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentStatisticsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.cardStatRent.setOnClickListener {
            startActivity(Intent(requireContext(), RentChecklistActivity::class.java))
        }
        binding.cardStatInspection.setOnClickListener {
            startActivity(Intent(requireContext(), DeviceInspectionActivity::class.java))
        }
        refreshUI()
    }

    override fun refreshUI() {
        if (_binding == null) return
        val ctx = context ?: return
        val main = activity as? MainActivity
        val user = main?.currentUser
        val items = main?.deviceList ?: emptyList()

        // 1. Rent summary card (read-only)
        val rent = main?.currentRentItem
        if (user != null && user.hasRoom()) {
            binding.cardStatRent.visibility = View.VISIBLE
            if (rent != null) {
                binding.tvStatRentTitle.text = "Tiền trọ ${rent.getMonthDisplay()}: ${rent.getFormattedAmount()}"
                binding.tvStatRentSub.text = if (rent.isPaid) {
                    "Đã thanh toán${if (rent.getPaidDateDisplay().isNotBlank()) " ngày ${rent.getPaidDateDisplay()}" else ""} · Chạm xem lịch sử"
                } else {
                    "Hạn đóng: ${rent.getDueDateDisplay()} · Chạm xem chi tiết"
                }
                binding.tvStatRentBadge.text = rent.getStatusLabel()
                when {
                    rent.isPaid -> {
                        binding.tvStatRentBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
                        binding.tvStatRentBadge.setTextColor(Color.parseColor("#16A34A"))
                    }
                    rent.isOverdue -> {
                        binding.tvStatRentBadge.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                        binding.tvStatRentBadge.setTextColor(Color.parseColor("#DC2626"))
                    }
                    else -> {
                        binding.tvStatRentBadge.setBackgroundResource(R.drawable.bg_badge_category)
                        binding.tvStatRentBadge.setTextColor(Color.parseColor("#2563EB"))
                    }
                }
            } else {
                binding.tvStatRentTitle.text = "Tiền trọ tháng này"
                binding.tvStatRentSub.text = "Chưa có kỳ thu · Chạm xem lịch sử (chỉ xem)"
                binding.tvStatRentBadge.text = "Xem"
                binding.tvStatRentBadge.setBackgroundResource(R.drawable.bg_badge_category)
                binding.tvStatRentBadge.setTextColor(Color.parseColor("#2563EB"))
            }
        } else {
            binding.cardStatRent.visibility = View.GONE
        }

        // 2. Device periodic inspection summary card
        val total = items.size
        val overdueCount = items.count { it.isInspectionOverdue() }
        val dueSoonCount = items.count { it.isInspectionDueSoon() }
        val okCount = (total - overdueCount - dueSoonCount).coerceAtLeast(0)
        val okPercent = if (total > 0) (okCount * 100) / total else 100

        binding.tvStatInspectionSub.text = when {
            overdueCount > 0 -> "$overdueCount quá hạn · $dueSoonCount sắp đến hạn · Chạm để kiểm tra"
            dueSoonCount > 0 -> "$dueSoonCount sắp đến hạn · $okCount còn hạn (3T/6T)"
            total > 0 -> "$total/$total đồ vật còn hạn (3T điện tử · 6T đồ thường)"
            else -> "Điện tử 3 tháng · Đồ thường 6 tháng"
        }
        binding.tvStatInspectionBadge.text = when {
            overdueCount > 0 -> "$overdueCount quá hạn"
            dueSoonCount > 0 -> "$dueSoonCount sắp hạn"
            else -> "Mở checklist"
        }
        when {
            overdueCount > 0 -> {
                binding.tvStatInspectionBadge.setBackgroundResource(R.drawable.bg_admin_badge_broken)
                binding.tvStatInspectionBadge.setTextColor(Color.parseColor("#DC2626"))
            }
            dueSoonCount > 0 -> {
                binding.tvStatInspectionBadge.setBackgroundResource(R.drawable.bg_badge_category)
                binding.tvStatInspectionBadge.setTextColor(Color.parseColor("#D97706"))
            }
            else -> {
                binding.tvStatInspectionBadge.setBackgroundResource(R.drawable.bg_admin_badge_active)
                binding.tvStatInspectionBadge.setTextColor(Color.parseColor("#16A34A"))
            }
        }
        binding.progressInspectionOk.setProgressCompat(okPercent, true)

        val broken = items.count { it.isBroken() }
        val active = total - broken

        val activeRate = if (total > 0) (active * 100) / total else 0
        val brokenRate = if (total > 0) (broken * 100) / total else 0

        binding.tvTotalCountLarge.text = total.toString()

        val trackColor = when {
            total == 0 -> ContextCompat.getColor(ctx, R.color.surface_variant)
            broken > 0 -> ContextCompat.getColor(ctx, R.color.status_broken)
            else -> ContextCompat.getColor(ctx, R.color.surface_variant)
        }
        binding.donutProgress.trackColor = trackColor
        binding.donutProgress.setProgressCompat(if (total > 0) activeRate else 0, true)
        binding.tvDonutCenterCount.text = total.toString()

        binding.tvActiveCountStat.text = active.toString()
        binding.tvActivePercentStat.text = "$activeRate%"

        binding.tvBrokenCountStat.text = broken.toString()
        binding.tvBrokenPercentStat.text = "$brokenRate%"

        val furnitureCount = items.count { it.getCategoryDisplayName().equals("Nội thất", ignoreCase = true) }
        val electronicsCount = items.count { it.isElectronic() }
        val personalCount = items.count {
            val cat = it.getCategoryDisplayName()
            cat.contains("cá nhân", ignoreCase = true) || cat.contains("học tập", ignoreCase = true)
        }
        val otherCount = (total - furnitureCount - electronicsCount - personalCount).coerceAtLeast(0)

        val furniturePercent = if (total > 0) (furnitureCount * 100) / total else 0
        val electronicsPercent = if (total > 0) (electronicsCount * 100) / total else 0
        val personalPercent = if (total > 0) (personalCount * 100) / total else 0
        val otherPercent = if (total > 0) (otherCount * 100) / total else 0

        binding.tvFurnitureLabel.text = "$furnitureCount · $furniturePercent%"
        binding.progressFurniture.setProgressCompat(furniturePercent, true)

        binding.tvElectronicsLabel.text = "$electronicsCount · $electronicsPercent%"
        binding.progressElectronics.setProgressCompat(electronicsPercent, true)

        binding.tvStudyLabel.text = "$personalCount · $personalPercent%"
        binding.progressStudy.setProgressCompat(personalPercent, true)

        binding.tvOtherLabel.text = "$otherCount · $otherPercent%"
        binding.progressOther.setProgressCompat(otherPercent, true)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
