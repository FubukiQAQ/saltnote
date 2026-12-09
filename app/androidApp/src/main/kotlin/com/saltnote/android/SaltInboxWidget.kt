package com.saltnote.android

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider as GlanceColorProvider
import com.saltnote.ui.i18n.resolveAppLanguage
import com.saltnote.ui.i18n.stringsFor
import com.saltnote.ui.platform.systemLanguageTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 4x1 home screen widget for capture and micro-review, with a dot when cards are due. */
class SaltInboxWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = withContext(Dispatchers.IO) {
            runCatching {
                val client = SaltClientRegistry.getOrOpen(context)
                val uiLang = client.getRouterConfig().uiLanguage
                val hasDue = client.listDueCards().isNotEmpty()
                val strs = stringsFor(resolveAppLanguage(uiLang, systemLanguageTag()))
                WidgetUiData(
                    hasDue = hasDue,
                    cameraLabel = strs.capturePhoto,
                    voiceLabel = strs.captureVoice,
                    reviewLabel = strs.navReview,
                )
            }.getOrElse {
                val strs = stringsFor(resolveAppLanguage("system", systemLanguageTag()))
                WidgetUiData(
                    hasDue = false,
                    cameraLabel = strs.capturePhoto,
                    voiceLabel = strs.captureVoice,
                    reviewLabel = strs.navReview,
                )
            }
        }

        provideContent {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(WidgetBorder)
                    .cornerRadius(26.dp)
                    .padding(1.dp),
            ) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(WidgetSurface)
                        .cornerRadius(25.dp)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = GlanceModifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WidgetCapsuleButton(
                            icon = android.R.drawable.ic_menu_camera,
                            colors = CobaltCapsule,
                            label = state.cameraLabel,
                            modifier = GlanceModifier
                                .defaultWeight()
                                .fillMaxHeight()
                                .clickable(
                                    actionStartActivity(
                                        SaltClientRegistry.buildLaunchMainIntent(
                                            context,
                                            SaltClientRegistry.ACTION_CAPTURE_CAMERA,
                                        ),
                                    ),
                                ),
                        )
                        Spacer(GlanceModifier.width(6.dp))
                        WidgetCapsuleButton(
                            icon = android.R.drawable.ic_btn_speak_now,
                            colors = EmeraldCapsule,
                            label = state.voiceLabel,
                            modifier = GlanceModifier
                                .defaultWeight()
                                .fillMaxHeight()
                                .clickable(
                                    actionStartActivity(
                                        SaltClientRegistry.buildLaunchMainIntent(
                                            context,
                                            SaltClientRegistry.ACTION_CAPTURE_VOICE,
                                        ),
                                    ),
                                ),
                        )
                        Spacer(GlanceModifier.width(6.dp))
                        WidgetCapsuleButton(
                            icon = android.R.drawable.ic_menu_recent_history,
                            colors = if (state.hasDue) EmeraldCapsule else AmberCapsule,
                            label = state.reviewLabel,
                            showDueDot = state.hasDue,
                            modifier = GlanceModifier
                                .defaultWeight()
                                .fillMaxHeight()
                                .clickable(
                                    actionStartActivity(
                                        SaltClientRegistry.buildLaunchMainIntent(
                                            context,
                                            SaltClientRegistry.ACTION_MICRO_REVIEW,
                                        ),
                                    ),
                                ),
                        )
                    }
                }
            }
        }
    }
}

private data class WidgetUiData(
    val hasDue: Boolean,
    val cameraLabel: String,
    val voiceLabel: String,
    val reviewLabel: String,
)

private val WidgetBorder = ColorProvider(day = Color(0xFFE1DFDA), night = Color(0xFF343A44))
private val WidgetSurface = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0xFF17191D))
private val DueReviewDot = ColorProvider(day = Color(0xFF097450), night = Color(0xFF2FD195))

private data class CapsuleColors(val background: GlanceColorProvider, val foreground: GlanceColorProvider)

private val CobaltCapsule = CapsuleColors(
    background = ColorProvider(day = Color(0xFFE8EEFF), night = Color(0xFF222E50)),
    foreground = ColorProvider(day = Color(0xFF243F89), night = Color(0xFFD6DFFF)),
)

private val EmeraldCapsule = CapsuleColors(
    background = ColorProvider(day = Color(0xFFE1F6ED), night = Color(0xFF173831)),
    foreground = ColorProvider(day = Color(0xFF0B563D), night = Color(0xFFA2F2D4)),
)

private val AmberCapsule = CapsuleColors(
    background = ColorProvider(day = Color(0xFFFFEEE1), night = Color(0xFF3C2A22)),
    foreground = ColorProvider(day = Color(0xFF83400D), night = Color(0xFFFFD3AC)),
)

@androidx.compose.runtime.Composable
private fun WidgetCapsuleButton(
    icon: Int,
    label: String,
    colors: CapsuleColors,
    modifier: GlanceModifier = GlanceModifier,
    showDueDot: Boolean = false,
) {
    Row(
        modifier = modifier
            .background(colors.background)
            .cornerRadius(22.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = null,
            modifier = GlanceModifier.size(14.dp),
            colorFilter = ColorFilter.tint(colors.foreground),
        )
        Spacer(GlanceModifier.width(3.dp))
        Text(
            text = label,
            maxLines = 1,
            style = TextStyle(
                color = colors.foreground,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
        if (showDueDot) {
            Spacer(GlanceModifier.width(3.dp))
            Box(
                modifier = GlanceModifier
                    .size(7.dp)
                    .background(DueReviewDot)
                    .cornerRadius(4.dp),
            ) {}
        }
    }
}

class SaltInboxWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SaltInboxWidget()
}
