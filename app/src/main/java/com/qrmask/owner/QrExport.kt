package com.qrmask.owner

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File

/** توليد صورة QR جاهزة للطباعة (A5 تقريباً 1240×1754 بكسل) وحفظها/مشاركتها */
object QrExport {

    private const val W = 1240
    private const val H = 1754

    fun render(link: String, code: String, type: ItemTypes.T = ItemTypes.of(null)): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)

        fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; textAlign = Paint.Align.CENTER
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        // إطار خارجي مناسب للقص
        val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 8f; color = 0xFF16A34A.toInt()
        }
        c.drawRoundRect(RectF(40f, 40f, W - 40f, H - 40f), 48f, 48f, frame)

        c.drawText("QR Call", W / 2f, 200f, paint(120f, 0xFF16A34A.toInt(), true))
        c.drawText("امسح الكود للتواصل مع المالك", W / 2f, 320f, paint(58f, Color.BLACK, true))
        c.drawText("اتصال صوتي مجاني بدون كشف الأرقام", W / 2f, 395f, paint(42f, 0xFF444444.toInt()))
        c.drawText("${type.emoji} ${type.label}", W / 2f, 450f, paint(44f, 0xFF16A34A.toInt(), true))

        // QR بحجم كبير + هامش أبيض (quiet zone) + تصحيح أخطاء عالي
        val size = 900
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.Q,
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val m = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, size, size, hints)
        val px = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) px[y * size + x] = if (m[x, y]) Color.BLACK else Color.WHITE
        val qr = Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
        c.drawBitmap(qr, (W - size) / 2f, 500f, null)

        c.drawText(code, W / 2f, 1500f, paint(76f, Color.BLACK, true).apply { letterSpacing = 0.12f })
        c.drawText("qrmask.web.app", W / 2f, 1610f, paint(40f, 0xFF666666.toInt()))
        return bmp
    }

    /** يحفظ الصورة (معرض الصور على أندرويد 10+) ويرجّع ملف داخلي للمشاركة/الطباعة */
    fun save(ctx: Context, bmp: Bitmap, code: String): Pair<File, Boolean> {
        val dir = File(ctx.filesDir, "qr").apply { mkdirs() }
        val f = File(dir, "QRCall-$code.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        var inGallery = false
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "QRCall-$code.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/QRCall")
                }
                val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                if (uri != null) {
                    ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    inGallery = true
                }
            } catch (_: Exception) {}
        }
        return f to inGallery
    }

    /** شاشة المشاركة (منها: طباعة / حفظ / واتساب ...) */
    fun share(ctx: Context, f: File) {
        val uri = FileProvider.getUriForFile(ctx, "com.qrmask.owner.fileprovider", f)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, "طباعة / مشاركة QR"))
    }
}
