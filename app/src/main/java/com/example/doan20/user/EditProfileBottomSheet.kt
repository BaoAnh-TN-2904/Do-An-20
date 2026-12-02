package com.example.doan20.user

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import com.example.doan20.databinding.BottomSheetEditProfileBinding
import com.example.doan20.network.ApiClient
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

class EditProfileBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetEditProfileBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetEditProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val main = activity as? MainActivity
        val user = main?.currentUser
        binding.tvSheetAvatarInitials.text = user?.getInitials() ?: "ND"
        binding.etEditUsername.setText(user?.email.orEmpty())
        binding.etEditName.setText(user?.fullName.orEmpty())

        // Khóa quyền tự sửa phòng & ESP32 ở phía người thuê
        val roomDisplay = when {
            user?.roomName?.isNotBlank() == true && user.esp32Id.isNotBlank() ->
                "${user.roomName} · ESP32: ${user.esp32Id}"
            user?.roomName?.isNotBlank() == true -> user.roomName
            else -> "Chưa xếp phòng"
        }
        binding.etEditRoom.setText(roomDisplay)
        binding.etEditEsp32Id.setText(user?.phone.orEmpty())

        binding.etEditName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val inputName = s?.toString().orEmpty()
                binding.tvSheetAvatarInitials.text = getInitials(inputName)
                if (inputName.isNotBlank()) binding.tilEditName.error = null
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnCloseEditProfile.setOnClickListener { dismiss() }

        binding.btnSaveProfile.setOnClickListener {
            val name = binding.etEditName.text?.toString().orEmpty().trim()
            val phone = binding.etEditEsp32Id.text?.toString().orEmpty().trim()

            if (name.isBlank()) {
                binding.tilEditName.error = "Vui lòng nhập họ và tên!"
                return@setOnClickListener
            }

            binding.progressBarEditProfile.visibility = View.VISIBLE
            binding.btnSaveProfile.isEnabled = false

            ApiClient.updateProfile(
                context = requireContext(),
                fullName = name,
                phone = phone,
                onSuccess = { updatedUser ->
                    if (!isAdded) return@updateProfile
                    binding.progressBarEditProfile.visibility = View.GONE
                    binding.btnSaveProfile.isEnabled = true
                    main?.currentUser = updatedUser
                    main?.notifyAllTabsUpdated()
                    Toast.makeText(requireContext(), "Cập nhật thông tin thành công!", Toast.LENGTH_SHORT).show()
                    dismiss()
                },
                onError = { err ->
                    if (!isAdded) return@updateProfile
                    binding.progressBarEditProfile.visibility = View.GONE
                    binding.btnSaveProfile.isEnabled = true
                    Toast.makeText(requireContext(), err.message, Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    private fun getInitials(name: String): String {
        val parts = name.trim().split("\\s+".toRegex()).filter { it.isNotBlank() }
        return when {
            parts.isEmpty() -> "ND"
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> "${parts.first().first().uppercase()}${parts.last().first().uppercase()}"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "EditProfileBottomSheet"
    }
}
