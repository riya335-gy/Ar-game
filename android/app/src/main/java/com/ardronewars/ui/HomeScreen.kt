package com.ardronewars.ui

import android.opengl.GLSurfaceView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ardronewars.gl.HomePreviewRenderer

/**
 * Full-screen landscape Home screen with live OpenGL ES 3.0 animated desert,
 * hovering 3D drone, and foreground Desert Eagle preview.
 */
@Composable
fun HomeScreen(
    soundEnabled: Boolean,
    supportsGlEs3: Boolean,
    onPlay: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSound: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF3A2414))) {
        if (supportsGlEs3) {
            DesertPreviewGlView(modifier = Modifier.fillMaxSize())
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF2B436B), Color(0xFFDA9F64), Color(0xFF6B3E20))
                        )
                    )
            )
        }

        // Subtle left-side scrim so title and buttons stay sharply legible over the bright desert sky.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            Color(0xB30B0E12),
                            Color(0x660B0E12),
                            Color.Transparent,
                        )
                    )
                )
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 36.dp, vertical = 26.dp),
        ) {
            Column(
                modifier = Modifier.align(Alignment.CenterStart),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "AR DRONE WARS",
                    color = TacticalText,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 2.sp,
                )
                Text(
                    text = "Look around. Lock on. Defend your sector.",
                    color = Color(0xFFEBD9B8),
                    fontSize = 15.sp,
                )

                Spacer(modifier = Modifier.height(10.dp))

                Button(
                    onClick = onPlay,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TacticalAmber,
                        contentColor = Color(0xFF1A1205),
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.width(210.dp).height(54.dp),
                ) {
                    Text(
                        text = "PLAY",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.6.sp,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = onOpenSettings,
                        border = BorderStroke(1.dp, TacticalBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = TacticalPanel,
                            contentColor = TacticalText,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(46.dp),
                    ) {
                        Text("Settings", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    }

                    OutlinedButton(
                        onClick = onToggleSound,
                        border = BorderStroke(1.dp, if (soundEnabled) TacticalBorder else TacticalDanger),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = TacticalPanel,
                            contentColor = if (soundEnabled) TacticalText else Color(0xFFFF8F85),
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(46.dp),
                    ) {
                        Text(
                            text = if (soundEnabled) "Sound on" else "Sound off",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                    }
                }
            }

            Text(
                text = "Offline · Rotation-only tracking (turn in place; walking not supported)",
                color = TacticalText.copy(alpha = 0.72f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
    }
}

@Composable
private fun DesertPreviewGlView(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val glSurfaceView = remember(context) {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(HomePreviewRenderer())
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            preserveEGLContextOnPause = true
        }
    }

    DisposableEffect(lifecycleOwner, glSurfaceView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glSurfaceView.onResume()
                Lifecycle.Event.ON_PAUSE -> glSurfaceView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glSurfaceView.onPause()
        }
    }

    AndroidView(modifier = modifier, factory = { glSurfaceView })
}
