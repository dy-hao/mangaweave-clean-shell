package app.mangaweave.ui.scan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory

/** 扫码页只回传字符串；分享码、分享链接都按原样交给导入逻辑判断。 */
class QrScanContract : ActivityResultContract<Unit, String?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(context, QrScanActivity::class.java)

    override fun parseResult(resultCode: Int, intent: Intent?): String? =
        if (resultCode == Activity.RESULT_OK) intent?.getStringExtra(QrScanActivity.EXTRA_RESULT) else null
}

/**
 * 微信式竖屏扫码：全屏实时预览 + 中央取景框 + 首帧识别即返回。
 * 使用 zxing-android-embedded 的 BarcodeView（纯离线，不依赖 GMS）。
 */
class QrScanActivity : Activity() {

    private var barcodeView: BarcodeView? = null
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val density = resources.displayMetrics.density
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val hasCamera = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) &&
            checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        if (hasCamera) {
            val view = BarcodeView(this).apply {
                setDecoderFactory(DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE)))
            }
            root.addView(
                view,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
            )
            root.addView(
                ScanFrameOverlayView(this),
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
            )
            barcodeView = view
        } else {
            root.addView(
                TextView(this).apply {
                    text = if (packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
                        "相机权限未授予\n请返回后允许相机权限，或用「选二维码图片」导入"
                    } else {
                        "当前设备没有可用相机\n请返回后用「选二维码图片」导入"
                    }
                    setTextColor(Color.WHITE)
                    textSize = 16f
                    gravity = Gravity.CENTER
                    setLineSpacing(0f, 1.3f)
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ).apply { gravity = Gravity.CENTER },
            )
        }

        val closeSize = (48 * density).toInt()
        root.addView(
            TextView(this).apply {
                text = "✕"
                setTextColor(Color.WHITE)
                textSize = 24f
                gravity = Gravity.CENTER
                setOnClickListener { finish() }
            },
            FrameLayout.LayoutParams(closeSize, closeSize).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = (12 * density).toInt()
                topMargin = (32 * density).toInt()
            },
        )

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        handled = false
        barcodeView?.let {
            it.resume()
            it.decodeContinuous(callback)
        }
    }

    override fun onPause() {
        barcodeView?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        barcodeView?.stopDecoding()
        barcodeView = null
        super.onDestroy()
    }

    private val callback = object : BarcodeCallback {
        override fun barcodeResult(result: BarcodeResult) {
            if (handled) return
            val text = result.text
            if (text.isNullOrBlank()) return
            handled = true
            barcodeView?.pause()
            setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT, text))
            finish()
        }
    }

    companion object {
        const val EXTRA_RESULT = "app.mangaweave.scan.RESULT"
    }
}

/** 取景框 + 暗角 + 提示文案，纯 Canvas 绘制，不依赖 XML。 */
private class ScanFrameOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val dimPaint = Paint().apply { color = 0xB3000000.toInt() }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFFFFF.toInt()
        textSize = 13f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }
    private val frame = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val side = minOf(w * 0.72f, h * 0.52f)
        val left = (w - side) / 2f
        val top = (h - side) / 2f - h * 0.04f
        frame.set(left, top, left + side, top + side)

        canvas.drawRect(0f, 0f, w, frame.top, dimPaint)
        canvas.drawRect(0f, frame.bottom, w, h, dimPaint)
        canvas.drawRect(0f, frame.top, frame.left, frame.bottom, dimPaint)
        canvas.drawRect(frame.right, frame.top, w, frame.bottom, dimPaint)

        canvas.drawRoundRect(frame, 18f * density, 18f * density, framePaint)

        val len = 26f * density
        val rad = 18f * density
        // 左上
        canvas.drawLine(frame.left, frame.top + rad, frame.left, frame.top + len, cornerPaint)
        canvas.drawLine(frame.left + rad, frame.top, frame.left + len, frame.top, cornerPaint)
        // 右上
        canvas.drawLine(frame.right, frame.top + rad, frame.right, frame.top + len, cornerPaint)
        canvas.drawLine(frame.right - rad, frame.top, frame.right - len, frame.top, cornerPaint)
        // 左下
        canvas.drawLine(frame.left, frame.bottom - rad, frame.left, frame.bottom - len, cornerPaint)
        canvas.drawLine(frame.left + rad, frame.bottom, frame.left + len, frame.bottom, cornerPaint)
        // 右下
        canvas.drawLine(frame.right, frame.bottom - rad, frame.right, frame.bottom - len, cornerPaint)
        canvas.drawLine(frame.right - rad, frame.bottom, frame.right - len, frame.bottom, cornerPaint)

        canvas.drawText("将二维码放入框内", w / 2f, frame.bottom + 34f * density, titlePaint)
        canvas.drawText("识别成功会自动返回", w / 2f, frame.bottom + 56f * density, hintPaint)
        canvas.drawText("支持站点规则分享码 / 分享链接", w / 2f, frame.top - 20f * density, hintPaint)
    }
}
