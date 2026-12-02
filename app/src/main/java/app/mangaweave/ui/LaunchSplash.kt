package app.mangaweave.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.mangaweave.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 系统启动页的第一帧之后接管：同一背景，图标以「圆形弹出」方式出现。
 *
 * 动效参考 Kotatsu 的节奏：圆形 logo 从 0.35 倍带弹簧过冲弹出，
 * 同时一圈主题色光环向外扩散淡出，标题稍后淡入上浮。数据就绪后整体淡出并轻微放大。
 * 系统关闭动画时直接静态显示，不做任何缩放。
 */
@Composable
fun LaunchSplashOverlay(visible: Boolean) {
    val motion = rememberMotionEnabled()
    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = if (motion) {
            fadeOut(tween(200)) + scaleOut(targetScale = 1.06f, animationSpec = tween(220))
        } else {
            ExitTransition.None
        },
    ) {
        SplashContent(motion = motion)
    }
}

@Composable
private fun SplashContent(motion: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val pop = remember { Animatable(if (motion) 0.35f else 1f) }
    val halo = remember { Animatable(if (motion) 0f else 1f) }
    val textAlpha = remember { Animatable(if (motion) 0f else 1f) }
    val textShift = remember { Animatable(if (motion) 10f else 0f) }

    LaunchedEffect(Unit) {
        if (!motion) return@LaunchedEffect
        launch {
            // 阻尼 0.5：明显过冲后回弹，形成「弹出来」的果冻感。
            pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 300f))
        }
        launch {
            halo.snapTo(0f)
            halo.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
        }
        launch {
            delay(120)
            textAlpha.animateTo(1f, tween(280))
            textShift.animateTo(0f, tween(320, easing = FastOutSlowInEasing))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        if (motion) {
            Canvas(modifier = Modifier.size(300.dp)) {
                val maxRadius = size.minDimension / 2f
                val radius = maxRadius * (0.42f + halo.value * 0.58f)
                drawCircle(
                    color = accent.copy(alpha = (1f - halo.value) * 0.22f),
                    radius = radius,
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(R.drawable.ic_splash_mark),
                contentDescription = null,
                modifier = Modifier
                    .size(168.dp)
                    .graphicsLayer {
                        scaleX = pop.value
                        scaleY = pop.value
                    },
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = "喵漫",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .alpha(textAlpha.value)
                    .offset(y = textShift.value.dp),
            )
        }
    }
}
