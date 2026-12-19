package dev.semanti.scan.ui

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 화면 캡처(지스캔 하단 캡처 버튼): 지금 화면을 사진첩(Pictures/SemantiScan)에 저장하고 보내기 창을 열어요.
 */
object Capture {
    fun shoot(activity: MainActivity, name: String, onDone: (String) -> Unit = {}) {
        val w = activity.window
        val v = w.decorView
        if (v.width <= 0 || v.height <= 0) { onDone("캡처할 화면이 없어요"); return }
        dev.semanti.scan.FieldLog.event("캡처", name)
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        fun save() {
            val file = "${name}_${SimpleDateFormat("yyMMdd_HHmmss", Locale.KOREA).format(Date())}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, file); put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SemantiScan")
            }
            val uri = runCatching { activity.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
            if (uri == null) { onDone("저장하지 못했어요(저장소 권한)"); return }
            activity.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            onDone("사진첩 › SemantiScan 에 저장했어요")
            activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "캡처 보내기"))
        }
        runCatching {
            PixelCopy.request(w, bmp, { r -> if (r == PixelCopy.SUCCESS) save() else { v.draw(Canvas(bmp)); save() } }, Handler(Looper.getMainLooper()))
        }.onFailure { v.draw(Canvas(bmp)); save() }
    }
}
