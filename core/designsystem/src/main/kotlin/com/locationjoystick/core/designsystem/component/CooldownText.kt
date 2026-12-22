package com.locationjoystick.core.designsystem.component

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.locationjoystick.core.common.constants.AppConstants
import com.locationjoystick.core.designsystem.LjSpacing
import com.locationjoystick.core.designsystem.LocalHideCooldownHints
import com.locationjoystick.core.designsystem.R
import com.locationjoystick.core.designsystem.tabular
import com.locationjoystick.core.model.LatLng
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import java.util.Date

/** Resolves a string resource id plus format args to text. */
typealias StringLookup = (Int, Array<Any>) -> String

@Composable
fun rememberCooldownStringLookup(): StringLookup {
    val resources = LocalResources.current
    return remember(resources) { { id, args -> resources.getString(id, *args) } }
}

/** "45s · 500 m teleport", localized. */
fun cooldownAdvisoryLabel(
    remainingSeconds: Long,
    distanceMeters: Double,
    getString: StringLookup,
): String {
    val timeLabel = cooldownDurationLabel(remainingSeconds, getString)
    return getString(R.string.cooldown_advisory_label, arrayOf(timeLabel, formatDistance(distanceMeters, getString)))
}

/** "1m 20s" until [endText], localized. */
fun cooldownStandingLabel(
    remainingSeconds: Long,
    endText: String,
    getString: StringLookup,
): String = getString(R.string.cooldown_standing_label, arrayOf(cooldownDurationLabel(remainingSeconds, getString), endText))

internal fun cooldownDurationLabel(
    remainingSeconds: Long,
    getString: StringLookup,
): String {
    val hours = remainingSeconds / AppConstants.TimeConstants.SECONDS_PER_HOUR
    val minutes = (remainingSeconds % AppConstants.TimeConstants.SECONDS_PER_HOUR) / AppConstants.TimeConstants.SECONDS_PER_MINUTE
    val seconds = remainingSeconds % AppConstants.TimeConstants.SECONDS_PER_MINUTE
    return when {
        hours > 0 -> getString(R.string.cooldown_time_hours_minutes, arrayOf(hours, minutes))
        minutes > 0 -> getString(R.string.cooldown_time_minutes_seconds, arrayOf(minutes, seconds))
        else -> getString(R.string.cooldown_time_seconds, arrayOf(seconds))
    }
}

/**
 * Badge text: suggested wait when [cooling] (remainingSeconds to distanceMeters) is set,
 * else distance away when [distanceToTargetMeters] is known, else "no wait needed".
 */
fun cooldownBadgeText(
    cooling: Pair<Long, Double>?,
    distanceToTargetMeters: Double?,
    getString: StringLookup,
): String =
    when {
        cooling != null ->
            getString(
                R.string.cooldown_badge_suggested_wait,
                arrayOf(cooldownAdvisoryLabel(cooling.first, cooling.second, getString)),
            )
        distanceToTargetMeters != null ->
            getString(R.string.cooldown_badge_distance_away, arrayOf(formatDistance(distanceToTargetMeters, getString)))
        else -> getString(R.string.cooldown_badge_no_wait, emptyArray())
    }

/** Live cooldown badge for a teleport to [target]; draws nothing without a target or a [cooldownFor] source. */
@Composable
fun TeleportCooldownBadge(
    target: LatLng?,
    cooldownFor: ((LatLng) -> Flow<Pair<Long, Double>?>)?,
    modifier: Modifier = Modifier,
) {
    if (target == null || cooldownFor == null) return
    val cooling by remember(target) { cooldownFor(target) }.collectAsStateWithLifecycle(initialValue = null)
    CooldownAdvisoryBadge(cooldownBadgeText(cooling, null, rememberCooldownStringLookup()), modifier)
}

/** Standing countdown and finish time for the last teleport's cooldown; draws nothing once [endMs] has passed. */
@Composable
fun TeleportStandingCooldown(
    endMs: Long,
    modifier: Modifier = Modifier,
) {
    val now by produceState(System.currentTimeMillis(), endMs) {
        while (value < endMs) {
            delay(1000L)
            value = System.currentTimeMillis()
        }
    }
    if (now >= endMs || LocalHideCooldownHints.current) return
    val context = LocalContext.current
    val endText = remember(endMs) { DateFormat.getTimeFormat(context).format(Date(endMs)) }
    val label = cooldownStandingLabel((endMs - now + 999L) / 1000L, endText, rememberCooldownStringLookup())
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = LjSpacing.smMd, vertical = LjSpacing.xs),
        )
    }
}

/** Wait for a tapped location while spoofing is stopped: remaining and minimum seconds, and the distance to it. */
data class NewLocationWait(
    val remainingSeconds: Long,
    val totalSeconds: Long,
    val distanceMeters: Double,
)

/**
 * One full-width bubble for the idle state: when the last spoof stopped and how long ago, then, once a new
 * location is tapped, its distance and minimum wait plus when the next spoof is allowed and the countdown.
 * Draws nothing without a [stopMs].
 *
 * @param newLocationWait null with [showNewLocation] set means no wait is needed.
 * @param savedCooldownEndMs end of the cooldown still running for the last saved location; shown until it passes
 * when no new location is tapped.
 */
@Composable
fun SpoofStatusBubble(
    stopMs: Long,
    showNewLocation: Boolean,
    newLocationWait: NewLocationWait?,
    savedCooldownEndMs: Long,
    savedMinimumSeconds: Long,
    modifier: Modifier = Modifier,
) {
    if (stopMs <= 0L || LocalHideCooldownHints.current) return
    // One shared clock ticking on whole wall-clock seconds, so every timer changes in the same frame.
    val nowSec by produceState(System.currentTimeMillis() / 1000L) {
        while (true) {
            val ms = System.currentTimeMillis()
            value = ms / 1000L
            delay(1000L - ms % 1000L + 2L)
        }
    }
    val context = LocalContext.current
    val getString = rememberCooldownStringLookup()
    val stopText =
        remember(stopMs) {
            val flags =
                if (DateUtils.isToday(stopMs)) {
                    DateUtils.FORMAT_SHOW_TIME
                } else {
                    DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL
                }
            DateUtils.formatDateTime(context, stopMs, flags)
        }
    // Fixed per target, so the clock time and countdown do not wobble as the wait ticks down.
    val readyAtMs =
        remember(newLocationWait?.totalSeconds, newLocationWait?.distanceMeters) {
            newLocationWait?.let { System.currentTimeMillis() + it.remainingSeconds * 1000L }
        }
    val elapsedSeconds = (nowSec - stopMs / 1000L).coerceAtLeast(0L)
    val colors = MaterialTheme.colorScheme
    val valueStyle = SpanStyle(fontWeight = FontWeight.SemiBold, color = colors.onSurface)
    val countdownStyle = SpanStyle(fontWeight = FontWeight.Bold, color = colors.primary)
    val smallStyle = MaterialTheme.typography.bodySmall.tabular()
    val countdownTextStyle = MaterialTheme.typography.bodyMedium.tabular()
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = colors.surface.copy(alpha = 0.8f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LjSpacing.md, vertical = LjSpacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(LjSpacing.xs),
        ) {
            val elapsedLabel = cooldownDurationLabel(elapsedSeconds, getString)
            Text(
                text =
                    emphasize(
                        getString(R.string.cooldown_last_spoofed_label, arrayOf(stopText, elapsedLabel)),
                        elapsedLabel,
                        valueStyle,
                    ),
                style = smallStyle,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            if (showNewLocation) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))
                if (newLocationWait != null && readyAtMs != null) {
                    val remainingSeconds = (readyAtMs / 1000L - nowSec).coerceAtLeast(0L)
                    val minimumLabel = cooldownDurationLabel(newLocationWait.totalSeconds, getString)
                    Text(
                        text =
                            emphasize(
                                getString(
                                    R.string.cooldown_new_location_label,
                                    arrayOf(formatDistance(newLocationWait.distanceMeters, getString), minimumLabel),
                                ),
                                minimumLabel,
                                valueStyle,
                            ),
                        style = smallStyle,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val countdownLabel = cooldownDurationLabel(remainingSeconds, getString)
                    Text(
                        text =
                            emphasize(
                                getString(
                                    R.string.cooldown_next_spoof_label,
                                    arrayOf(approxClock(context, readyAtMs), countdownLabel),
                                ),
                                countdownLabel,
                                countdownStyle,
                            ),
                        style = countdownTextStyle,
                        color = colors.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        text = getString(R.string.cooldown_new_location_ready, emptyArray()),
                        style = countdownTextStyle,
                        color = colors.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else if (savedCooldownEndMs / 1000L > nowSec) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))
                val minimumLabel = cooldownDurationLabel(savedMinimumSeconds, getString)
                Text(
                    text =
                        emphasize(
                            getString(R.string.cooldown_saved_location_label, arrayOf(minimumLabel)),
                            minimumLabel,
                            valueStyle,
                        ),
                    style = smallStyle,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                val countdownLabel = cooldownDurationLabel(savedCooldownEndMs / 1000L - nowSec, getString)
                Text(
                    text =
                        emphasize(
                            getString(
                                R.string.cooldown_next_spoof_label,
                                arrayOf(approxClock(context, savedCooldownEndMs), countdownLabel),
                            ),
                            countdownLabel,
                            countdownStyle,
                        ),
                    style = countdownTextStyle,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Clock time rounded up to the next whole minute and marked with "~", since the exact second is not guaranteed. */
private fun approxClock(
    context: Context,
    ms: Long,
): String = "~" + DateFormat.getTimeFormat(context).format(Date((ms + 59_999L) / 60_000L * 60_000L))

/** Styles the last occurrence of [part] (the live value) inside [text]. */
private fun emphasize(
    text: String,
    part: String,
    style: SpanStyle,
): AnnotatedString =
    buildAnnotatedString {
        append(text)
        val start = text.lastIndexOf(part)
        if (start >= 0) addStyle(style, start, start + part.length)
    }

fun formatDistance(
    meters: Double,
    getString: StringLookup,
): String =
    if (meters >= 1000.0) {
        getString(R.string.cooldown_distance_km, arrayOf(meters / 1000.0))
    } else {
        getString(R.string.cooldown_distance_m, arrayOf(meters))
    }

/** "12 waypoints · 3.2 km", or the waypoint text alone without a distance. */
fun routeMetaLine(
    waypointText: String,
    distanceMeters: Double?,
    getString: StringLookup,
): String =
    if (distanceMeters == null) {
        waypointText
    } else {
        getString(R.string.route_meta_line, arrayOf(waypointText, formatDistance(distanceMeters, getString)))
    }

@Composable
fun rememberRouteMetaLine(
    waypointCount: Int,
    distanceMeters: Double?,
): String {
    val resources = LocalResources.current
    val getString = rememberCooldownStringLookup()
    return remember(resources, waypointCount, distanceMeters) {
        routeMetaLine(resources.getQuantityString(R.plurals.route_waypoint_count, waypointCount, waypointCount), distanceMeters, getString)
    }
}
