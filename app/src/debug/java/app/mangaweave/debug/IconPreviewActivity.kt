package app.mangaweave.debug

import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.mangaweave.R
import app.mangaweave.ui.theme.MangaWeaveTheme

/** 调试用：真实渲染 adaptive-icon 在多种尺寸与遮罩下的效果。 */
class IconPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MangaWeaveTheme(darkTheme = false) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    IconPreview()
                }
            }
        }
    }
}

private enum class Mask { Circle, Squircle, Square }

@Composable
private fun IconPreview() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Text("图标预览", style = MaterialTheme.typography.headlineMedium)
        Text(
            "同一份 adaptive-icon 资源在圆 / 方圆 / 方遮罩下的实际渲染，含 48dp 桌面尺寸。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        MaskSection("圆形遮罩", Mask.Circle)
        MaskSection("方圆遮罩（squircle）", Mask.Squircle)
        MaskSection("方形遮罩", Mask.Square)
        Spacer(Modifier.height(6.dp))
        Text("Android 13 单色主题（模拟系统着色）", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            IconSample(48, Mask.Circle, monochrome = true, darkBackdrop = false)
            IconSample(72, Mask.Circle, monochrome = true, darkBackdrop = false)
            IconSample(96, Mask.Circle, monochrome = true, darkBackdrop = false)
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .background(Color(0xFF1B1A22), RoundedCornerShape(16.dp))
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            IconSample(48, Mask.Circle, monochrome = true, darkBackdrop = true)
            IconSample(72, Mask.Circle, monochrome = true, darkBackdrop = true)
            IconSample(96, Mask.Circle, monochrome = true, darkBackdrop = true)
        }
        Spacer(Modifier.height(20.dp))
        Text("安全区检查（108dp，虚线为 66dp 安全圆）", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            SafeZoneSample()
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MaskSection(title: String, mask: Mask) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
        IconSample(48, mask, monochrome = false, darkBackdrop = false)
        IconSample(72, mask, monochrome = false, darkBackdrop = false)
        IconSample(96, mask, monochrome = false, darkBackdrop = false)
    }
    Spacer(Modifier.height(18.dp))
}

@Composable
private fun IconSample(
    sizeDp: Int,
    mask: Mask,
    monochrome: Boolean,
    darkBackdrop: Boolean,
) {
    val context = LocalContext.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .drawBehind {
                    val w = this.size.width
                    val h = this.size.height
                    val canvas = drawContext.canvas.nativeCanvas
                    canvas.save()
                    val clip = Path()
                    when (mask) {
                        Mask.Circle -> clip.addOval(0f, 0f, w, h, Path.Direction.CW)
                        Mask.Squircle -> clip.addRoundRect(0f, 0f, w, h, w * 0.24f, w * 0.24f, Path.Direction.CW)
                        Mask.Square -> Unit
                    }
                    if (mask != Mask.Square) canvas.clipPath(clip)
                    if (monochrome) {
                        val backdrop = Paint().apply {
                            color = if (darkBackdrop) 0xFF2A2733.toInt() else 0xFFE8E3FF.toInt()
                        }
                        canvas.drawRect(0f, 0f, w, h, backdrop)
                    }
                    val drawable = context.getDrawable(
                        if (monochrome) R.drawable.ic_launcher_monochrome else R.mipmap.ic_launcher,
                    )?.mutate()
                    if (drawable != null) {
                        if (monochrome) {
                            drawable.setTint(
                                if (darkBackdrop) 0xFFD8D2FF.toInt() else 0xFF2B2350.toInt(),
                            )
                        }
                        drawable.setBounds(0, 0, w.toInt(), h.toInt())
                        drawable.draw(canvas)
                    }
                    canvas.restore()
                },
        )
        Spacer(Modifier.height(4.dp))
        Text("${sizeDp}dp", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SafeZoneSample() {
    val context = LocalContext.current
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .size(108.dp)
            .drawBehind {
                val w = this.size.width
                val canvas = drawContext.canvas.nativeCanvas
                val drawable = context.getDrawable(R.mipmap.ic_launcher)?.mutate()
                drawable?.setBounds(0, 0, w.toInt(), w.toInt())
                drawable?.draw(canvas)
                val paint = Paint().apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f
                    color = 0xFFFFFFFF.toInt()
                    pathEffect = android.graphics.DashPathEffect(floatArrayOf(6f, 5f), 0f)
                }
                canvas.drawCircle(w / 2f, w / 2f, w * (66f / 108f) / 2f, paint)
            },
    )
    Text(
        "前景书体全部落在\n66dp 安全圆内",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
