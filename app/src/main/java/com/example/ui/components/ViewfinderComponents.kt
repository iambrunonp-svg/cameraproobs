package com.example.ui.components

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.model.AspectRatioPreset
import com.example.model.GridOverlayMode
import com.example.model.IspProcessingMode
import com.example.ui.theme.AmberGold
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioVoid
import com.example.ui.theme.TallyRed
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun CinemaViewfinder(
    aspectRatio: AspectRatioPreset,
    gridOverlay: GridOverlayMode,
    ispMode: IspProcessingMode,
    isRecording: Boolean,
    isStreaming: Boolean,
    focusPeaking: Boolean,
    onSurfaceChanged: (android.view.Surface?, Int, Int) -> Unit,
    onTapToFocus: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var tapPoint by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(tapPoint) {
        if (tapPoint != null) {
            delay(1300)
            tapPoint = null
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(StudioVoid),
        contentAlignment = Alignment.Center
    ) {
        val frameShape = RoundedCornerShape(14.dp)
        val borderColor = when {
            isRecording -> TallyRed.copy(alpha = 0.85f)
            isStreaming -> ElectricCyan.copy(alpha = 0.75f)
            else -> StudioOutline
        }

        Box(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .aspectRatio(aspectRatio.ratio, matchHeightConstraintsFirst = maxWidth / maxHeight > aspectRatio.ratio)
                .clip(frameShape)
                .border(1.5.dp, borderColor, frameShape)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                        val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                        tapPoint = offset
                        onTapToFocus(nx, ny)
                    }
                }
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                val r = holder.surfaceFrame
                                onSurfaceChanged(holder.surface, r.width(), r.height())
                            }

                            override fun surfaceChanged(
                                holder: SurfaceHolder,
                                format: Int,
                                width: Int,
                                height: Int
                            ) {
                                onSurfaceChanged(holder.surface, width, height)
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                onSurfaceChanged(null, 0, 0)
                            }
                        })
                    }
                }
            )

            // Grid & Social Safe Zone Overlays
            ViewfinderGridCanvas(
                mode = gridOverlay,
                aspectRatio = aspectRatio,
                modifier = Modifier.fillMaxSize()
            )

            // Top-left subtle format & ISP tag inside frame
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "${aspectRatio.label} • ${aspectRatio.platformHint}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
                if (ispMode != IspProcessingMode.STANDARD) {
                    Box(
                        modifier = Modifier
                            .background(ElectricCyan.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
                            .border(0.8.dp, ElectricCyan.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = ispMode.label.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                }
                if (focusPeaking) {
                    Box(
                        modifier = Modifier
                            .background(AmberGold.copy(alpha = 0.2f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 7.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "PEAKING",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberGold
                        )
                    }
                }
            }

            if (gridOverlay == GridOverlayMode.SOCIAL_SAFE_ZONE) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "ZONA SEGURA TIKTOK / REELS",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberGold
                    )
                }
            }

            // Animated Tap-to-Focus Reticle
            val density = LocalDensity.current
            val halfPx = with(density) { 28.dp.toPx() }
            AnimatedVisibility(
                visible = tapPoint != null,
                enter = fadeIn() + scaleIn(initialScale = 1.35f),
                exit = fadeOut() + scaleOut(targetScale = 0.85f),
                modifier = Modifier.offset {
                    val p = tapPoint ?: Offset.Zero
                    IntOffset((p.x - halfPx).roundToInt(), (p.y - halfPx).roundToInt())
                }
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .border(1.8.dp, ElectricCyan, RoundedCornerShape(8.dp))
                )
            }
        }
    }
}

@Composable
private fun ViewfinderGridCanvas(
    mode: GridOverlayMode,
    aspectRatio: AspectRatioPreset,
    modifier: Modifier = Modifier
) {
    if (mode == GridOverlayMode.NONE) return
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val lineColor = Color.White.copy(alpha = 0.32f)

        when (mode) {
            GridOverlayMode.THIRDS -> {
                drawLine(lineColor, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1.5f)
                drawLine(lineColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), strokeWidth = 1.5f)
                drawLine(lineColor, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1.5f)
                drawLine(lineColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), strokeWidth = 1.5f)
            }
            GridOverlayMode.CROSSHAIR -> {
                val cx = w / 2f
                val cy = h / 2f
                val arm = 24f
                drawLine(ElectricCyan.copy(alpha = 0.75f), Offset(cx - arm, cy), Offset(cx + arm, cy), 2.5f)
                drawLine(ElectricCyan.copy(alpha = 0.75f), Offset(cx, cy - arm), Offset(cx, cy + arm), 2.5f)
                drawCircle(
                    color = ElectricCyan.copy(alpha = 0.45f),
                    radius = 44f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.8f)
                )
            }
            GridOverlayMode.SOCIAL_SAFE_ZONE -> {
                val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)
                val safeColor = AmberGold.copy(alpha = 0.78f)
                val dangerFill = TallyRed.copy(alpha = 0.14f)

                if (aspectRatio == AspectRatioPreset.RATIO_9_16) {
                    // Top UI bar margin (~12%), bottom caption margin (~24%), right action icons (~16%)
                    val topH = h * 0.12f
                    val botH = h * 0.24f
                    val rightW = w * 0.16f
                    drawRect(dangerFill, Offset.Zero, Size(w, topH))
                    drawRect(dangerFill, Offset(0f, h - botH), Size(w, botH))
                    drawRect(dangerFill, Offset(w - rightW, topH), Size(rightW, h - topH - botH))

                    drawRect(
                        color = safeColor,
                        topLeft = Offset(w * 0.04f, topH),
                        size = Size(w - rightW - w * 0.04f, h - topH - botH),
                        style = Stroke(width = 2.5f, pathEffect = dash)
                    )
                } else {
                    val marginX = w * 0.08f
                    val marginY = h * 0.08f
                    drawRect(
                        color = safeColor,
                        topLeft = Offset(marginX, marginY),
                        size = Size(w - 2 * marginX, h - 2 * marginY),
                        style = Stroke(width = 2.5f, pathEffect = dash)
                    )
                }
            }
            GridOverlayMode.NONE -> Unit
        }
    }
}
