package com.example.doan20.auth

import android.os.Bundle
import android.text.InputType
import android.util.Patterns
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.example.doan20.R
import com.example.doan20.databinding.ActivityRegisterBinding
import com.example.doan20.network.ApiClient
import com.example.doan20.utils.UiHelper

class RegisterActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRegisterBinding
    private var isPasswordVisible = false
    private var isConfirmPasswordVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityRegisterBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarPadding(binding.root)

        binding.tvLogin.setOnClickListener {
            finish()
        }

        binding.ivTogglePass.setOnClickListener {
            isPasswordVisible = !isPasswordVisible
            if (isPasswordVisible) {
                binding.etPass.inputType =
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                binding.ivTogglePass.setImageResource(R.drawable.ic_eye_off)
            } else {
                binding.etPass.inputType =
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                binding.ivTogglePass.setImageResource(R.drawable.ic_eye_open)
            }
            binding.etPass.setSelection(binding.etPass.text.length)
        }

        binding.ivToggleConfirmPass.setOnClickListener {
            isConfirmPasswordVisible = !isConfirmPasswordVisible
            if (isConfirmPasswordVisible) {
                binding.etConfirmPass.inputType =
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                binding.ivToggleConfirmPass.setImageResource(R.drawable.ic_eye_off)
            } else {
                binding.etConfirmPass.inputType =
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                binding.ivToggleConfirmPass.setImageResource(R.drawable.ic_eye_open)
            }
            binding.etConfirmPass.setSelection(binding.etConfirmPass.text.length)
        }

        binding.btnRegister.setOnClickListener {
            val fullName = binding.etFullName.text.toString().trim()
            val email = binding.etEmail.text.toString().trim()
            val password = binding.etPass.text.toString()
            val confirmPass = binding.etConfirmPass.text.toString()

            if (fullName.isBlank() || email.isBlank() || password.isBlank() || confirmPass.isBlank()) {
                Toast.makeText(this, "Vui lòng điền đầy đủ thông tin", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                binding.etEmail.error = "Email không đúng định dạng"
                binding.etEmail.requestFocus()
                return@setOnClickListener
            }

            if (password.length < 6) {
                binding.etPass.error = "Mật khẩu phải có ít nhất 6 ký tự"
                binding.etPass.requestFocus()
                return@setOnClickListener
            }

            if (password != confirmPass) {
                binding.etConfirmPass.error = "Mật khẩu xác nhận không khớp"
                binding.etConfirmPass.requestFocus()
                return@setOnClickListener
            }

            registerUser(fullName, email, password)
        }
    }

    private fun registerUser(fullName: String, email: String, password: String) {
        binding.btnRegister.isEnabled = false
        binding.btnRegister.text = "Đang xử lý..."

        ApiClient.register(
            context = this,
            fullName = fullName,
            email = email,
            password = password,
            onSuccess = {
                Toast.makeText(
                    this,
                    "Đăng ký thành công! Vui lòng đăng nhập và chờ chủ nhà xếp phòng hoặc nhập mã phòng.",
                    Toast.LENGTH_LONG
                ).show()
                finish()
            },
            onError = { err ->
                resetRegisterButton()
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun resetRegisterButton() {
        binding.btnRegister.isEnabled = true
        binding.btnRegister.text = "Đăng ký"
    }
}
