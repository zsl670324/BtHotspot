package app.bthotspot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush

/** 玻璃要折射的“背景层”：动态取色的渐变 + 几团柔光，折射时才有层次。 */
@Composable
fun GlassBackground(modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .background(Brush.verticalGradient(listOf(cs.surface, cs.primaryContainer, cs.tertiaryContainer)))
            .drawBehind {
                fun blob(c: androidx.compose.ui.graphics.Color, cx: Float, cy: Float, r: Float) = drawCircle(
                    Brush.radialGradient(listOf(c.copy(alpha = .75f), c.copy(alpha = 0f)), Offset(size.width * cx, size.height * cy), r),
                    radius = r, center = Offset(size.width * cx, size.height * cy)
                )
                blob(cs.primary, .15f, .12f, size.width * .7f)
                blob(cs.tertiary, .9f, .40f, size.width * .6f)
                blob(cs.secondary, .25f, .78f, size.width * .75f)
            }
    )
}
