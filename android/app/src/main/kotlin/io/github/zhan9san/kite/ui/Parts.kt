package io.github.zhan9san.kite.ui

import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zhan9san.kite.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A folder's short name: "kite" for "group/kite", and the root's own name for the root. */
fun projectName(folder: String, root: String): String =
    folder.substringAfterLast('/').ifEmpty { root.trimEnd('/').substringAfterLast('/').ifEmpty { root } }

/** A round initial in a colour of its own, so a project is easy to spot in a list. */
@Composable
fun ProjectAvatar(name: String, size: Dp = 40.dp) {
    val tints = LocalTints.current
    val tint = tints[Math.floorMod(name.hashCode(), tints.size)]
    Box(Modifier.size(size).clip(CircleShape).background(tint.background), contentAlignment = Alignment.Center) {
        Text(
            name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•",
            color = tint.content,
            style = MaterialTheme.typography.titleMedium,
            fontSize = (size.value * 0.42f).sp,
        )
    }
}

/** "14:05" today and yesterday, "Mon" within a week, "Dec 8" before that, in the phone's language. */
@Composable
fun shortTime(millis: Long): String {
    val context = androidx.compose.ui.platform.LocalContext.current
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val flags = when {
        !day.isBefore(today.minusDays(1)) -> DateUtils.FORMAT_SHOW_TIME
        day.isAfter(today.minusDays(7)) -> DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY
        day.year == today.year -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_ABBREV_MONTH
        else -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    }
    return DateUtils.formatDateTime(context, millis, flags)
}

/** The rounded message box with a sky blue send button, used by the chat and by New chat. */
@Composable
fun Composer(text: String, onText: (String) -> Unit, placeholder: String, canSend: Boolean, onSend: () -> Unit) {
    val field = MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextField(
                value = text,
                onValueChange = onText,
                placeholder = { Text(placeholder) },
                maxLines = 6,
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = field,
                    unfocusedContainerColor = field,
                    disabledContainerColor = field,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f),
            )
            FilledIconButton(
                onClick = onSend,
                enabled = canSend,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                modifier = Modifier.size(56.dp),
            ) { Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send)) }
        }
    }
}

/** Kite's icon over a short message, for a screen with nothing in it yet. */
@Composable
fun EmptyState(title: String, modifier: Modifier = Modifier, text: String? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        KiteLogo(size = 72.dp)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
        if (text != null) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** The launcher icon, drawn from its layers since an adaptive icon can't be painted directly. */
@Composable
fun KiteLogo(size: Dp = 88.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(colorResource(R.color.ic_launcher_background))) {
        Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}
