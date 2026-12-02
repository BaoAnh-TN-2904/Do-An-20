package com.example.doan20.auth

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.util.Patterns
import android.widget.EditText
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.example.doan20.R
import com.example.doan20.admin.AdminDashboardActivity
import com.example.doan20.databinding.ActivityLoginBinding
import com.example.doan20.network.ApiClient
import com.example.doan20.network.SessionManager
import com.example.doan20.user.MainActivity
import com.example.doan20.utils.UiHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private var isPasswordVisible = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Nếu đã có phiên đăng nhập hợp lệ, điều hướng thẳng theo đúng role trong session
        val existingUser = SessionManager.getCurrentUser(this)
        if (SessionManager.isLoggedIn(this) && existingUser != null) {
            navigateAfterLogin(existingUser.isAdmin(), showToast = false)
            return
        }

        enableEdgeToEdge()
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        UiHelper.applySystemBarPadding(binding.root)

        binding.tvRegister.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }

        binding.tvServerConfig.setOnClickListener {
            showServerUrlDialog()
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

        binding.btnLogin.setOnClickListener {
            val email = binding.etEmail.text.toString().trim()
            val password = binding.etPass.text.toString()

            if (email.isBlank() || password.isBlank()) {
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

            loginUser(email, password)
        }
    }

    private fun loginUser(email: String, password: String) {
        binding.btnLogin.isEnabled = false
        binding.btnLogin.text = "Đang xử lý..."

        ApiClient.login(
            context = this,
            email = email,
            password = password,
            onSuccess = { authResult ->
                // Chỉ tin tưởng role từ backend DB (2 role: admin / user), bỏ kiểm tra email
                navigateAfterLogin(authResult.user.isAdmin(), showToast = true)
            },
            onError = { err ->
                resetLoginButton()
                Toast.makeText(this, err.message, Toast.LENGTH_LONG).show()
            }
        )
    }

    private fun showServerUrlDialog() {
        val input = EditText(this).apply {
            setText(SessionManager.getServerBaseUrl(this@LoginActivity))
            hint = "http://10.0.2.2:3000"
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Địa chỉ Server Node.js")
            .setMessage("Emulator dùng http://10.0.2.2:3000. Điện thoại thật dùng IP LAN máy tính (vd: http://192.168.1.10:3000).")
            .setView(input)
            .setPositiveButton("Lưu") { _, _ ->
                SessionManager.setServerBaseUrl(this, input.text.toString())
                Toast.makeText(
                    this,
                    "Server: ${SessionManager.getServerBaseUrl(this)}",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNeutralButton("Mặc định (.env)") { _, _ ->
                SessionManager.setServerBaseUrl(this, "")
                Toast.makeText(
                    this,
                    "Đã đặt lại: ${SessionManager.getServerBaseUrl(this)}",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun navigateAfterLogin(isAdmin: Boolean, showToast: Boolean) {
        val targetClass = if (isAdmin) {
            if (showToast) {
                Toast.makeText(this, "Đăng nhập quyền Chủ nhà (Admin) thành công!", Toast.LENGTH_SHORT).show()
            }
            AdminDashboardActivity::class.java
        } else {
            if (showToast) {
                Toast.makeText(this, "Đăng nhập Người thuê thành công!", Toast.LENGTH_SHORT).show()
            }
            MainActivity::class.java
        }
        val intent = Intent(this, targetClass).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }

    private fun resetLoginButton() {
        binding.btnLogin.isEnabled = true
        binding.btnLogin.text = "Đăng nhập"
    }
}
