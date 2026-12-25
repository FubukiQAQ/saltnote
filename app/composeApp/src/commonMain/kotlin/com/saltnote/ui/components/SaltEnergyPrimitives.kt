package com.saltnote.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.SweepGradientShader
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltEnergyPair
import com.saltnote.ui.theme.SaltMotion
import com.saltnote.ui.theme.SaltTheme

@Composable
fun SaltCrystalLogo(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    monochromeTint: Color? = null,
) {
    val tintBrush = remember(monochromeTint) { monochromeTint?.let(::SolidColor) }
    Canvas(modifier.size(size)) {
        val side = this.size.minDimension
        if (side <= 0f) return@Canvas

        val scale = side / 512f
        val origin = center - Offset(side / 2f, side / 2f)
        val artwork = SaltCrystalArtwork
        withTransform({
            translate(origin.x, origin.y)
            scale(scale, scale, pivot = Offset.Zero)
        }) {
            if (monochromeTint == null) {
                drawPath(artwork.backdrop, artwork.backdropGradient)
                drawPath(artwork.backdrop, artwork.topBloom)
                drawPath(artwork.backdrop, artwork.bottomDepth)
                drawRoundRect(
                    brush = artwork.rimHighlight,
                    topLeft = Offset(26.5f, 26.5f),
                    size = Size(459f, 459f),
                    cornerRadius = CornerRadius(113.5f),
                    style = Stroke(5f),
                )
            }
            withTransform({
                translate(288f, 218f)
                rotate(42f, pivot = Offset.Zero)
            }) {
                if (monochromeTint == null) drawPath(artwork.glass, artwork.glassTint)
                clipPath(artwork.cavity) {
                    withTransform({
                        // Keep the salt surface level while the shaker tilts.
                        rotate(-42f, pivot = Offset.Zero)
                        translate(6f, 16f)
                    }) {
                        drawPath(artwork.mound, tintBrush ?: artwork.moundGradient)
                    }
                }
                drawPath(artwork.frame, monochromeTint ?: Color.White, style = artwork.frameStroke)
                drawRoundRect(
                    brush = tintBrush ?: artwork.capGradient,
                    topLeft = Offset(-46f, 90f),
                    size = Size(92f, 36f),
                    cornerRadius = CornerRadius(14f),
                )
                if (monochromeTint == null) {
                    drawRoundRect(
                        color = Color(0xFF256BE0).copy(alpha = 0.22f),
                        topLeft = Offset(-24f, 105f),
                        size = Size(48f, 6f),
                        cornerRadius = CornerRadius(3f),
                    )
                }
            }
            for (grain in artwork.grains) {
                drawCircle(monochromeTint ?: grain.color, radius = grain.radius, center = grain.center)
            }
        }
    }
}

// Paths and brush coordinates share the 512-unit viewBox of assets/icons/saltnote-icon.svg.
private object SaltCrystalArtwork {
    val backdrop = Path().apply {
        addRoundRect(RoundRect(24f, 24f, 488f, 488f, CornerRadius(116f)))
    }
    val backdropGradient = Brush.linearGradient(
        colors = listOf(Color(0xFF1952CC), Color(0xFF2D77F2), Color(0xFF5AC7FF)),
        start = Offset(56f, 32f),
        end = Offset(462f, 484f),
    )
    val topBloom = Brush.radialGradient(
        0f to Color(0xFFB0F0FF).copy(alpha = 0.46f),
        0.48f to Color(0xFF928CFF).copy(alpha = 0.18f),
        1f to Color(0xFF2D77F2).copy(alpha = 0f),
        center = Offset(392f, 114f),
        radius = 278f,
    )
    val bottomDepth = Brush.radialGradient(
        colors = listOf(Color(0xFF0C318E).copy(alpha = 0.34f), Color(0xFF0C318E).copy(alpha = 0f)),
        center = Offset(128f, 398f),
        radius = 213f,
    )
    val rimHighlight = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.36f),
            Color.White.copy(alpha = 0.08f),
            Color(0xFF0A2B7A).copy(alpha = 0.22f),
        ),
        start = Offset(88f, 24f),
        end = Offset(424f, 488f),
    )

    val glass = PathParser().parsePathString("M -52,-104 L 52,-104 L 68,-82 L 45,64 L -45,64 L -68,-82 Z").toPath()
    val glassTint = Brush.linearGradient(
        colors = listOf(Color.White.copy(alpha = 0.22f), Color(0xFF9BE8FF).copy(alpha = 0.06f)),
        start = Offset(-60f, -108f),
        end = Offset(55f, 70f),
    )
    val cavity = PathParser().parsePathString("M -38,-86 L 38,-86 L 52,-68 L 32,51 L -32,51 L -52,-68 Z").toPath()
    val mound = PathParser().parsePathString(
        "M -78,-4 C -48,-30 -18,-30 12,-10 C 36,6 58,4 86,-16 L 92,98 L -88,98 Z",
    ).toPath()
    val moundGradient = Brush.linearGradient(
        0f to Color(0xFFFFF2F8), 0.32f to Color.White,
        0.76f to Color(0xFFE7F6FF), 1f to Color(0xFFC3EEFF),
        start = Offset(-18f, -26f),
        end = Offset(36f, 54f),
    )
    val frame = PathParser().parsePathString(
        """
        M -50,-106 L 50,-106 C 55,-106 60,-103 63,-98 L 72,-82
        C 74,-77 75,-71 74,-66 L 50,62 C 49,68 44,72 38,72 L -38,72
        C -44,72 -49,68 -50,62 L -74,-66 C -75,-71 -74,-77 -72,-82
        L -63,-98 C -60,-103 -55,-106 -50,-106 Z
        """.trimIndent(),
    ).toPath()
    val frameStroke = Stroke(width = 22f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val capGradient = Brush.linearGradient(
        colors = listOf(Color.White, Color(0xFFDCEAFF)),
        start = Offset(-46f, 88f),
        end = Offset(46f, 128f),
    )

    data class Grain(val center: Offset, val radius: Float, val color: Color = Color.White)

    val grains = listOf(
        Grain(Offset(174f, 338f), 11.5f),
        Grain(Offset(204f, 360f), 10.5f),
        Grain(Offset(155f, 369f), 11f, Color(0xFFA6F6EC)),
        Grain(Offset(187f, 389f), 10.5f),
        Grain(Offset(129f, 387f), 10f),
        Grain(Offset(162f, 414f), 11f, Color(0xFFFFD97D)),
        Grain(Offset(122f, 422f), 10.5f),
    )
}

@Composable
fun SaltFacetIcon(
    icon: ImageVector,
    energy: SaltEnergyPair,
    modifier: Modifier = Modifier,
    containerSize: Dp = 32.dp,
    iconSize: Dp = 17.dp,
    active: Boolean = true,
    monochrome: Boolean = false,
) {
    if (monochrome) {
        val bg = if (active) SaltTheme.colors.selected else SaltTheme.colors.subtle
        val fg = if (active) SaltTheme.colors.onSelected else SaltTheme.colors.secondary
        Box(
            modifier = modifier.size(containerSize).clip(SaltContours.Control).background(bg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
                tint = fg,
            )
        }
        return
    }
    val background = if (active) energy.soft else SaltTheme.colors.surfaceSubtle
    Box(
        modifier = modifier.size(containerSize).clip(SaltContours.Badge).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(background, energy.luminous.copy(alpha = if (active) 0.30f else 0.12f)),
                    end = Offset(size.width, size.height),
                ),
            )
            val facet = Path().apply {
                moveTo(size.width * 0.63f, 0f)
                lineTo(size.width, 0f)
                lineTo(size.width, size.height * 0.78f)
                lineTo(size.width * 0.49f, size.height * 0.39f)
                close()
            }
            drawPath(
                path = facet,
                color = if (active) energy.intersection else energy.luminous,
                alpha = if (active) 0.42f else 0.14f,
            )
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
            tint = if (active) energy.core else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun SaltEnergySurface(
    modifier: Modifier = Modifier,
    energy: SaltEnergyPair? = null,
    isEnergized: Boolean = false,
    isHighlighted: Boolean = false,
    shape: Shape = MaterialTheme.shapes.large,
    containerColor: Color = SaltTheme.colors.surfaceSection,
    shadowElevation: Dp = 0.dp,
    showTopAura: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = SaltTheme.colors
    val gradient = energy?.gradientColors() ?: colors.spectrum
    val energyLevel by animateFloatAsState(
        targetValue = when {
            isEnergized -> 1f
            isHighlighted -> 0.45f
            else -> 0f
        },
        animationSpec = tween(SaltMotion.RecedeDurationMs, easing = SaltMotion.StandardEasing),
        label = "Salt surface energy",
    )
    val restingPhase = remember { mutableFloatStateOf(0f) }
    val sweepPhase by if (isEnergized) {
        val start = remember { restingPhase.floatValue }
        val transition = rememberInfiniteTransition(label = "Salt surface sweep")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(SaltMotion.EnergySweepMs, easing = LinearEasing)),
            label = "Perimeter phase",
        )
        // Hold the last angle during the finite fade, and resume there on reactivation.
        val angle = remember { derivedStateOf { (start + phase) % 1f } }
        DisposableEffect(angle) {
            onDispose { restingPhase.floatValue = angle.value }
        }
        angle
    } else {
        restingPhase
    }

    Surface(
        modifier = modifier,
        shape = shape,
        color = containerColor.opaqueForSaltShadow(shadowElevation),
        shadowElevation = shadowElevation,
    ) {
        Box(
            // The Surface clips the outer half of each stroke, keeping the outline inside its contour.
            modifier = Modifier.drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                val hairline = Stroke(2.dp.toPx())
                val glowWidth = 1.4.dp.toPx()
                val pivot = Offset(size.width / 2f, size.height / 2f)
                val sheen by lazy(LazyThreadSafetyMode.NONE) {
                    val dimCore = gradient.first().let { it.copy(alpha = it.alpha * 0.18f) }
                    val stops = gradient.indices.map { 0.10f + 0.29f * it / gradient.lastIndex }
                    ShaderBrush(
                        SweepGradientShader(
                            center = pivot,
                            colors = listOf(dimCore) + gradient + listOf(dimCore, dimCore),
                            colorStops = listOf(0f) + stops + listOf(0.58f, 1f),
                        ),
                    )
                }
                val aura = if (showTopAura) {
                    val luminous = gradient.last()
                    Brush.radialGradient(
                        colors = listOf(
                            energy?.intersection ?: gradient[gradient.size / 2],
                            luminous,
                            luminous.copy(alpha = 0f),
                        ),
                        center = Offset(pivot.x, 0f),
                        radius = (size.width * 0.50f).coerceIn(1f, 144.dp.toPx().coerceAtLeast(1f)),
                    )
                } else {
                    null
                }
                onDrawWithContent {
                    val level = energyLevel
                    if (level > 0f && aura != null) {
                        drawOutline(outline, aura, alpha = level * 0.20f)
                    }
                    drawContent()
                    drawOutline(outline, colors.hairlineDivider, style = hairline)
                    if (level > 0f && size.width > 0f && size.height > 0f) {
                        sheen.transform = Matrix().apply {
                            translate(pivot.x, pivot.y)
                            rotateZ(sweepPhase * 360f - 135f)
                            translate(-pivot.x, -pivot.y)
                        }
                        drawOutline(
                            outline = outline,
                            brush = sheen,
                            alpha = level,
                            style = Stroke(hairline.width + glowWidth * level),
                        )
                    }
                }
            },
            propagateMinConstraints = true,
        ) {
            content()
        }
    }
}

@Composable
fun SaltEnergyProgressBar(
    modifier: Modifier = Modifier,
    energy: SaltEnergyPair? = null,
    height: Dp = 3.5.dp,
) {
    val gradient = energy?.gradientColors() ?: SaltTheme.colors.spectrum
    val transition = rememberInfiniteTransition(label = "Salt progress sweep")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(SaltMotion.EnergySweepMs, easing = LinearEasing)),
        label = "Progress phase",
    )
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val start = size.width * phase * 2f
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = gradient,
                startX = start,
                endX = start + size.width,
                tileMode = TileMode.Mirror,
            ),
            cornerRadius = CornerRadius(size.height / 2f),
        )
    }
}

@Composable
fun SaltSpectrumAccentBar(
    modifier: Modifier = Modifier,
    energy: SaltEnergyPair? = null,
    width: Dp = 44.dp,
    height: Dp = 4.dp,
) {
    val gradient = energy?.gradientColors() ?: SaltTheme.colors.spectrum
    Box(
        modifier = modifier
            .size(width, height)
            .background(Brush.horizontalGradient(gradient), SaltContours.Pill),
    )
}

@Composable
fun SaltLuminousOrb(
    color: Color,
    luminousColor: Color = color,
    pulsing: Boolean = false,
    size: Dp = 8.dp,
    modifier: Modifier = Modifier,
) {
    val pulse = if (pulsing) {
        rememberInfiniteTransition(label = "Salt orb breath").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(SaltMotion.EnergyBreathMs, easing = SaltMotion.StandardEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "Orb pulse",
        )
    } else {
        null
    }
    Canvas(modifier.size(size)) {
        val radius = this.size.minDimension / 2f
        if (radius <= 0f) return@Canvas
        val level = pulse?.value ?: 0f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    luminousColor.copy(alpha = luminousColor.alpha * (0.42f + 0.36f * level)),
                    luminousColor.copy(alpha = 0f),
                ),
                center = center,
                radius = radius,
            ),
            radius = radius,
        )
        drawCircle(color, radius = radius * (0.67f + 0.12f * level))
        drawCircle(
            color = luminousColor,
            radius = radius * 0.24f,
            center = center - Offset(radius * 0.14f, radius * 0.17f),
            alpha = 0.55f,
        )
    }
}

private fun SaltEnergyPair.gradientColors(): List<Color> = listOf(core, intersection, luminous)

internal fun Color.opaqueForSaltShadow(elevation: Dp): Color =
    if (elevation > 0.dp && alpha < 1f) copy(alpha = 1f) else this
