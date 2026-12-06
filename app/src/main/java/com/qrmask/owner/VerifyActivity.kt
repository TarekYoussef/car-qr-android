package com.qrmask.owner

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth

class VerifyActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var checkButton: Button
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF0B1220.toInt()
        window.navigationBarColor = 0xFF0B1220.toInt()

        val email = intent.getStringExtra("email") ?: ""
        buildUi(email)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun box(bg: Int, radius: Int, stroke: Int? = null, strokeW: Int = 1): GradientDrawable =
        GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(radius).toFloat()
            if (stroke != null) setStroke(dp(strokeW), stroke)
        }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun addCol(parent: LinearLayout, view: View, top: Int) {
        parent.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(top) }
        )
    }

    private fun bigButton(text: String, bg: Int, fg: Int): Button =
        Button(this).apply {
            this.text = text
            setTextColor(fg)
            textSize = 15f
            transformationMethod = null
            stateListAnimator = null
            background = box(bg, 16)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

    private fun buildUi(email: String) {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(0xFF0B1220.toInt())
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(24), dp(24), dp(24), dp(24))
        scroll.addView(
            col,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        setContentView(scroll)

        addCol(col, label("تأكيد البريد الإلكتروني", 26f, 0xFFF1F5F9.toInt(), true), 24)
        addCol(col, label(email, 15f, 0xFF38BDF8.toInt()), 8)
        addCol(
            col,
            label(
                "أرسلنا رسالة تأكيد إلى بريدك الإلكتروني. افتح بريدك واضغط على رابط التأكيد ثم عد هنا واضغط \"تحقق الآن\". إن لم تجد الرسالة افحص مجلد الرسائل غير المرغوبة (Spam).",
                14f,
                0xFF94A3B8.toInt()
            ),
            16
        )

        statusText = label("", 14f, 0xFF94A3B8.toInt())
        statusText.gravity = Gravity.CENTER
        addCol(col, statusText, 20)

        checkButton = bigButton("تحقق الآن", 0xFF38BDF8.toInt(), 0xFF05243A.toInt())
        checkButton.setOnClickListener { checkVerified() }
        addCol(col, checkButton, 8)

        val resend = bigButton("إعادة إرسال رسالة التأكيد", 0xFF1C2A42.toInt(), 0xFFF1F5F9.toInt())
        resend.setOnClickListener { resendEmail() }
        addCol(col, resend, 12)

        val logout = bigButton("تسجيل الخروج", 0xFF1C2A42.toInt(), 0xFFEF4444.toInt())
        logout.setOnClickListener {
            FirebaseAuth.getInstance().signOut()
            startActivity(
                Intent(this, AuthActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
        }
        addCol(col, logout, 12)
    }

    private fun checkVerified() {
        if (busy) return
        busy = true
        checkButton.isEnabled = false
        statusText.text = "جارٍ التحقق..."
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            busy = false
            checkButton.isEnabled = true
            statusText.text = "انتهت الجلسة — سجّل الدخول من جديد"
            return
        }
        user.reload().addOnCompleteListener {
            val fresh = FirebaseAuth.getInstance().currentUser
            busy = false
            checkButton.isEnabled = true
            if (fresh != null && fresh.isEmailVerified) {
                statusText.text = "تم التأكيد بنجاح"
                goMain()
            } else {
                statusText.text = "لم يتم التأكيد بعد — اضغط رابط التأكيد في الرسالة ثم أعد المحاولة"
            }
        }
    }

    private fun resendEmail() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        user.sendEmailVerification()
            .addOnCompleteListener {
                Toast.makeText(this, "تم إرسال الرسالة — افحص بريدك ومجلد Spam", Toast.LENGTH_LONG).show()
            }
    }

    private fun goMain() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }
}
