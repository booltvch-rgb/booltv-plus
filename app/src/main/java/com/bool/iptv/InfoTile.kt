package com.bool.iptv

import android.icu.text.DateFormat
import android.icu.util.ULocale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dehaze
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.roundToInt

fun weatherIcon(code: Int): ImageVector = when (code) {
    0, 1 -> Icons.Filled.WbSunny
    2 -> Icons.Filled.WbCloudy
    3 -> Icons.Filled.Cloud
    45, 48 -> Icons.Filled.Dehaze
    in 51..57 -> Icons.Filled.Grain
    in 61..67, in 80..82 -> Icons.Filled.Umbrella
    in 71..77, 85, 86 -> Icons.Filled.AcUnit
    in 95..99 -> Icons.Filled.Thunderstorm
    else -> Icons.Filled.Cloud
}

private val hebrewDate: DateFormat by lazy { DateFormat.getDateInstance(DateFormat.LONG, ULocale("he_IL@calendar=hebrew")) }

private fun fmt(pattern: String) = SimpleDateFormat(pattern, I18n.locale).apply { timeZone = appZone }

/** אריח קבוע לצד המסך המוקטן: שעה, תאריך ומזג אוויר. */
@Composable
fun InfoTile(vm: AppVm, modifier: Modifier, compact: Boolean = false, phone: Boolean = false) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000L * (60 - (now / 1000) % 60)) } }
    val date = Date(now)

    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Surface1)) {
        val w = vm.weather
        if (phone) {
            Column(Modifier.fillMaxSize().padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(fmt("HH:mm").format(date), fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (w != null) {
                    Icon(weatherIcon(w.code), null, tint = FocusC, modifier = Modifier.size(21.dp))
                    Text("${w.temp.roundToInt()}°${if (w.fahrenheit) "F" else "C"}", fontSize = 15.sp, maxLines = 1)
                    Text(w.place, fontSize = 10.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else Text(tr("מזג אוויר", "Weather"), color = Muted, fontSize = 10.sp, maxLines = 1)
            }
        } else if (compact) {
            // a narrow tile beside the player: everything stacked
            val time = fmt(if (vm.effectivePlace?.cc == "US") "h:mm" else "HH:mm").format(date)
            val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, I18n.locale).apply { timeZone = appZone }.format(date)
                .replace(Regex(",? \\d{4}.*$"), "")
            Column(Modifier.fillMaxWidth().background(Surface1).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(time, fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp, maxLines = 1)
                Text(day, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp)
                if (I18n.code == "he") Text(hebrewDate.apply { timeZone = android.icu.util.TimeZone.getTimeZone(appZone.id) }.format(date), fontSize = 11.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                if (w != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(weatherIcon(w.code), null, tint = FocusC, modifier = Modifier.size(22.dp))
                        Text("${w.temp.roundToInt()}°${if (w.fahrenheit) "F" else "C"}", fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Text(listOfNotNull(w.place, WeatherApi.describe(w.code), w.days.firstOrNull()?.let { "${it.max.roundToInt()}°/${it.min.roundToInt()}°" }).joinToString(" · "),
                        fontSize = 11.sp, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 13.sp)
                } else Text(vm.weatherError?.let { tr("מזג האוויר לא זמין", "Weather unavailable") } ?: tr("טוען מזג אוויר…", "Loading weather…"), fontSize = 11.sp, color = Muted, maxLines = 2)
            }
        } else
        Column(Modifier.fillMaxWidth().background(Surface1).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(fmt(if (vm.effectivePlace?.cc == "US") "h:mm" else "HH:mm").format(date), fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
                Column {
                    Text(java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, I18n.locale).apply { timeZone = appZone }.format(date)
                        .replace(Regex(",? \\d{4}.*$"), ""), fontSize = 13.sp, maxLines = 1)
                    if (I18n.code == "he") Text(hebrewDate.apply { timeZone = android.icu.util.TimeZone.getTimeZone(appZone.id) }.format(date), fontSize = 12.sp, color = Muted, maxLines = 1)
                    else vm.effectivePlace?.let { Text(it.city.ifEmpty { it.country }, fontSize = 12.sp, color = Muted, maxLines = 1) }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            if (w != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(weatherIcon(w.code), null, tint = FocusC, modifier = Modifier.size(30.dp))
                Text("${w.temp.roundToInt()}°${if (w.fahrenheit) "F" else "C"}", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Column(Modifier.weight(1f)) {
                    Text("${WeatherApi.describe(w.code)}, ${w.place}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    w.days.firstOrNull()?.let { Text("${it.max.roundToInt()}° / ${it.min.roundToInt()}°", fontSize = 12.sp, color = Muted) }
                }
            } else Text(vm.weatherError?.let { tr("מזג האוויר לא זמין: {0}", "Weather unavailable: {0}", it) } ?: tr("טוען מזג אוויר…", "Loading weather…"), fontSize = 13.sp, color = Muted, maxLines = 2)
            if (!compact) w?.days?.drop(1)?.takeIf { it.isNotEmpty() }?.let { days ->
                Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    days.forEach { d ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(d.day.removePrefix("יום ").take(if (I18n.code == "he") 10 else 3), fontSize = 12.sp, color = Muted)
                            Icon(weatherIcon(d.code), null, tint = FocusC, modifier = Modifier.size(20.dp))
                            Text("${d.max.roundToInt()}°/${d.min.roundToInt()}°", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
