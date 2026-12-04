package com.example.doan20.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.caverock.androidsvg.SVG
import com.example.doan20.R
import com.example.doan20.model.DeviceModel
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object UiHelper {
    private val base64BitmapCache = object : LruCache<String, Bitmap>(32) {}

    fun applySystemBarPadding(view: View) {
        val initialLeft = view.paddingLeft
        val initialTop = view.paddingTop
        val initialRight = view.paddingRight
        val initialBottom = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                initialLeft,
                initialTop + systemBars.top,
                initialRight,
                initialBottom + systemBars.bottom
            )
            insets
        }
    }

    /**
     * Applies system bar insets plus soft keyboard (IME) bottom inset so bottom input composers
     * stay visible above the keyboard on edge-to-edge / Android 15 (targetSdk 35).
     */
    fun applySystemBarAndImePadding(
        view: View,
        onImeVisibilityChanged: ((Boolean) -> Unit)? = null
    ) {
        val initialLeft = view.paddingLeft
        val initialTop = view.paddingTop
        val initialRight = view.paddingRight
        val initialBottom = view.paddingBottom
        var lastImeVisible = false
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            v.setPadding(
                initialLeft + systemBars.left,
                initialTop + systemBars.top,
                initialRight + systemBars.right,
                initialBottom + maxOf(systemBars.bottom, ime.bottom)
            )
            if (imeVisible != lastImeVisible) {
                lastImeVisible = imeVisible
                onImeVisibilityChanged?.invoke(imeVisible)
            }
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }

    /**
     * Ensures BottomSheetDialog expands cleanly and shifts its content above the soft keyboard.
     */
    fun configureKeyboardFriendlyBottomSheet(dialog: BottomSheetDialog, contentView: View) {
        @Suppress("DEPRECATION")
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        val initialLeft = contentView.paddingLeft
        val initialTop = contentView.paddingTop
        val initialRight = contentView.paddingRight
        val initialBottom = contentView.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(contentView) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(
                initialLeft,
                initialTop,
                initialRight,
                initialBottom + maxOf(systemBars.bottom, ime.bottom)
            )
            insets
        }
    }

    fun hideKeyboard(view: View) {
        val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
        view.clearFocus()
    }

    fun formatNumber(value: Long): String {
        val symbols = DecimalFormatSymbols(Locale("vi", "VN")).apply {
            groupingSeparator = '.'
        }
        return DecimalFormat("#,###", symbols).format(value)
    }

    fun parseDateToDisplay(rawDate: Any?): String? {
        return when (rawDate) {
            is Number -> {
                val millis = rawDate.toLong()
                if (millis > 0L) SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(millis)) else null
            }
            is String -> {
                val trimmed = rawDate.trim()
                when {
                    trimmed.isBlank() -> null
                    trimmed.all { it.isDigit() } -> {
                        val millis = trimmed.toLongOrNull() ?: 0L
                        if (millis > 0L) SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(millis)) else null
                    }
                    else -> trimmed
                }
            }
            else -> null
        }
    }

    fun parseDisplayDateToMillis(dateStr: String?): Long {
        val trimmed = dateStr?.trim().orEmpty()
        if (trimmed.isBlank()) return 0L
        if (trimmed.all { it.isDigit() }) {
            return trimmed.toLongOrNull() ?: 0L
        }
        return try {
            val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).apply {
                isLenient = false
            }
            sdf.parse(trimmed)?.time ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    fun loadBase64Image(
        imageView: ImageView,
        raw: String?,
        @DrawableRes fallbackRes: Int = R.drawable.app_logo
    ) {
        imageView.imageTintList = null
        val value = raw?.trim().orEmpty()
        if (value.isBlank() || value.startsWith("http", ignoreCase = true)) {
            imageView.setImageResource(fallbackRes)
            return
        }

        val cacheKey = "${value.length}_${value.hashCode()}"
        base64BitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) {
                imageView.setImageBitmap(cached)
                return
            }
        }

        val cleanBase64 = value.substringAfter("base64,", value).trim()
        val decodedBytes = try {
            Base64.decode(cleanBase64, Base64.DEFAULT)
        } catch (_: Exception) {
            null
        }

        if (decodedBytes == null || decodedBytes.isEmpty()) {
            imageView.setImageResource(fallbackRes)
            return
        }

        val isSvg = value.startsWith("data:image/svg+xml", ignoreCase = true) ||
            String(decodedBytes.take(64).toByteArray(), StandardCharsets.UTF_8)
                .trimStart()
                .startsWith("<svg", ignoreCase = true)

        val bitmap = if (isSvg) {
            renderSvgBytesToBitmap(decodedBytes)
        } else {
            try {
                BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.size)
            } catch (_: Exception) {
                null
            }
        }

        if (bitmap != null) {
            base64BitmapCache.put(cacheKey, bitmap)
            imageView.setImageBitmap(bitmap)
        } else {
            imageView.setImageResource(fallbackRes)
        }
    }

    private fun renderSvgBytesToBitmap(svgBytes: ByteArray): Bitmap? {
        return try {
            val svgText = String(svgBytes, StandardCharsets.UTF_8)
            val svg = SVG.getFromString(svgText)
            val size = 256
            val pad = 28f
            val drawSize = size - pad * 2
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.translate(pad, pad)
            svg.setDocumentWidth(drawSize)
            svg.setDocumentHeight(drawSize)
            svg.renderToCanvas(canvas)
            bitmap
        } catch (_: Exception) {
            null
        }
    }

    fun formatChatTime(millis: Long): String {
        if (millis <= 0L) return ""
        val nowCal = Calendar.getInstance()
        val msgCal = Calendar.getInstance().apply { timeInMillis = millis }
        val sameDay = nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
        val pattern = if (sameDay) "HH:mm" else "dd/MM HH:mm"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
    }

    fun encodeUriToResizedDataUrl(context: Context, uri: Uri, maxDim: Int = 720): String? {
        return try {
            val resolver = context.contentResolver
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }

            var sampleSize = 1
            while (boundsOpts.outWidth / sampleSize > maxDim * 2 || boundsOpts.outHeight / sampleSize > maxDim * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val rawBitmap = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val orientation = resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL

            val rotated = applyExifOrientation(rawBitmap, orientation)
            val scaled = scaleBitmapDown(rotated, maxDim)

            val output = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 75, output)
            if (scaled !== rotated) scaled.recycle()
            if (rotated !== rawBitmap) rotated.recycle()
            rawBitmap.recycle()

            val base64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
            "data:image/jpeg;base64,$base64"
        } catch (_: Exception) {
            null
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleBitmapDown(bitmap: Bitmap, maxDimension: Int): Bitmap {
        if (bitmap.width <= maxDimension && bitmap.height <= maxDimension) return bitmap
        val ratio = minOf(maxDimension.toFloat() / bitmap.width, maxDimension.toFloat() / bitmap.height)
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }
}

fun TextView.applyDeviceStatusBadge(device: DeviceModel) {
    val context = this.context
    if (device.isBroken()) {
        text = "● Hỏng"
        setBackgroundResource(R.drawable.bg_badge_broken_pill)
        setTextColor(ContextCompat.getColor(context, R.color.status_broken))
    } else {
        text = "● Hoạt động"
        setBackgroundResource(R.drawable.bg_badge_active_pill)
        setTextColor(ContextCompat.getColor(context, R.color.status_active))
    }
}
