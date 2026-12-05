package com.qrmask.owner

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessaging

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var carIdInput: EditText
    private lateinit var registerButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (16 * resources.displayMetrics.density).toInt()

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 3, pad, pad)
        }

        val title = TextView(this).apply {
            text = "QR Mask — Owner"
            textSize = 22f
            setTextColor(Color.rgb(20, 90, 200))
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "اربط التطبيق بسيارتك عبر معرّف السيارة"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, pad)
        }

        carIdInput = EditText(this).apply {
            hint = "معرّف السيارة، مثال: test-car-1"
            textSize = 16f
            setSingleLine(true)
        }

        registerButton = Button(this).apply {
            text = "تسجيل الربط"
            setOnClickListener { register() }
        }

        statusText = TextView(this).apply {
            textSize = 14f
            setPadding(0, pad, 0, 0)
        }

        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(carIdInput)
        layout.addView(registerButton)
        layout.addView(statusText)
        setContentView(layout)

        val saved = getSharedPreferences("qrmask", Context.MODE_PRIVATE).getString("carId", null)
        if (saved != null) {
            carIdInput.setText(saved)
            statusText.text = "الربط الحالي: $saved\nيمكنك إعادة التسجيل لتحديث الرمز"
        }

        // إذن الإشعارات (أندرويد 13+) — ضروري لظهور شاشة المكالمة الواردة
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 5)
        }
    }

    private fun register() {
        val carId = carIdInput.text.toString().trim()
        if (carId.isEmpty()) {
            Toast.makeText(this, "أدخل معرّف السيارة أولاً", Toast.LENGTH_SHORT).show()
            return
        }

        registerButton.isEnabled = false
        statusText.text = "جارٍ جلب رمز الإشعارات..."

        FirebaseMessaging.getInstance().token
            .addOnCompleteListener { tokenTask ->
                if (!tokenTask.isSuccessful) {
                    registerButton.isEnabled = true
                    statusText.text = "فشل جلب الرمز: ${tokenTask.exception?.message}"
                    return@addOnCompleteListener
                }

                val token = tokenTask.result
                statusText.text = "تم جلب الرمز، جارٍ الحفظ في Firestore..."

                FirebaseFirestore.getInstance()
                    .collection("cars")
                    .document(carId)
                    .update("ownerToken", token)
                    .addOnSuccessListener {
                        registerButton.isEnabled = true
                        getSharedPreferences("qrmask", Context.MODE_PRIVATE)
                            .edit().putString("carId", carId).apply()
                        statusText.text = "تم التسجيل بنجاح\nالسيارة: $carId\nالرمز ينتهي بـ: ...${token.takeLast(12)}"
                    }
                    .addOnFailureListener { e ->
                        registerButton.isEnabled = true
                        statusText.text = "فشل الحفظ: ${e.message}\nتأكد أن معرّف السيارة موجود كمستند في مجموعة cars وأن قواعد Firestore منشورة"
                    }
            }
    }
}
