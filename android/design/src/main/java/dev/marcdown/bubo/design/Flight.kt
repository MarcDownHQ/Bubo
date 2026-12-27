package dev.marcdown.bubo.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.marcdown.bubo.core.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

val Lavender = Color(0xFFDBCCFD)
val Indigo = Color(0xFF190D43)
val Violet = Color(0xFF5D47DC)
val Amber = Color(0xFFFFC145)
val Radio = Color(0xFF131820)
val Mint = Color(0xFF26B68A)

@Composable
fun Badge(modifier: Modifier) {
    Image(
        painterResource(R.drawable.bubo), null,
        modifier.background(Lavender, RoundedCornerShape(22)).padding(2.dp)
    )
}

@Composable
fun NightSky(modifier: Modifier) {
    val owl = painterResource(R.drawable.bubo)
    Box(modifier.drawWithCache {
        val sky = Brush.verticalGradient(
            0f to Color(0xFF312177), .47f to Color(0xFF8F75ED), .82f to Color(0xFFFFBFAA),
            endY = 450f
        )
        val layers = listOf(
            0xFFD0B1FA to "M350 270q42-19 122-19l104-4 90 8h61l73-21v84H350z",
            0xFF8969CB to "M0 215l75-26 183 122 73-36 77 30 88-38 33 12 97-45 18 9 65-22 91 40v189H0z",
            0xFF5341A3 to "M0 310l186-71 140 70 115 24 100-31 31 4 36-20 36-2 87-49 69-22v237H0Z",
            0xFF31256E to "M0 221Q122 297 235 299T493 380Q661 354 800 258V450H0Z",
            0xFF190F44 to "M0 333Q200 324 425 350Q661 377 800 308V450H0Z"
        ).map { (color, data) -> Color(color) to PathParser().parsePathString(data).toPath() }
        val tree = PathParser().parsePathString(
            "M0 -100 -14 -54 -8 -56 -22 -23 -12 -27 -28 0 -3 0 -3 90 3 90 3 0 28 0 13 -27 22 -23 8 -56 14 -54Z"
        ).toPath()
        val random = Random(48)
        val stars = List(74) { Offset(random.nextFloat() * 800, random.nextFloat() * 225) }
        val forest = List(86) { index ->
            val x = index * 9.5f
            val height = (.25f + random.nextFloat()) * (.5f + .7f * cos(x / 135))
            Offset(x, 399 + 26 * sin(x / 90)) to (.5f + height.coerceAtLeast(0f))
        }
        onDrawBehind {
            scale(size.width / 800, size.height / 450, Offset.Zero) {
                drawRect(sky, size = Size(800f, 450f))
                stars.forEachIndexed { index, point -> drawCircle(Color.White, .6f + index % 4 * .42f, point) }
                drawCircle(Color(0xFFFFE5C7), 106f, Offset(605f, 167f))
                for ((color, path) in layers) drawPath(path, color)
                for ((point, height) in forest) {
                    translate(point.x, point.y) {
                        scale(height, Offset.Zero) { drawPath(tree, Color(0xFF190F44)) }
                    }
                }
                translate(437f, 17f) { with(owl) { draw(Size(301f, 301f)) } }
            }
        }
    })
}

@Composable
fun PairingSignal(modifier: Modifier) {
    val owl = painterResource(R.drawable.bubo)
    Box(modifier.drawWithCache {
        val rings = List(15) { i ->
            val count = 18 + i * 5
            List(count) { j ->
                val angle = j * 2 * PI / count + .08 * i
                Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (82f + i * 13f)
            }
        }
        onDrawBehind {
            translate(size.width / 2, size.height / 2) {
                scale(size.minDimension / 540, Offset.Zero) {
                    rings.forEachIndexed { i, ring ->
                        val highlighted = i % 4 == 1
                        val color = (if (highlighted) Amber else Lavender).copy(alpha = 1 - i / 15f)
                        for (point in ring) drawCircle(color, if (highlighted) 3.7f else 2f, point)
                    }
                    translate(-79f, -79f) {
                        with(owl) { draw(Size(158f, 158f), colorFilter = ColorFilter.tint(Lavender)) }
                    }
                }
            }
        }
    })
}
