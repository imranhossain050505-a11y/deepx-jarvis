package ai.skydive.agent.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ai.skydive.agent.R
import ai.skydive.agent.core.AgentPrefs

@Composable
internal fun CreatorChannelRow(youtube: Boolean, original: Boolean = true, open: () -> Unit) {
    val platform = if (youtube) "YouTube" else "Telegram"
    val title = if (!original) "$platform channel" else if (youtube) AgentPrefs.DEFAULT_YOUTUBE_HANDLE else AgentPrefs.DEFAULT_TELEGRAM_HANDLE
    val subtitle = if (youtube) "YouTube Channel" else "Telegram Channel"
    val action = if (youtube) "Subscribe" else "Join"
    val buttonBg = if (youtube) Color(0xFFCC0000) else Color(0xFF0077B5)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 268.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val cta: @Composable () -> Unit = {
            Button(
                onClick = open,
                shape = CircleShape,
                modifier = if (stacked) Modifier.fillMaxWidth().heightIn(min = 44.dp) else Modifier.heightIn(min = 44.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = buttonBg,
                    contentColor = Color.White
                )
            ) {
                Text(action, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(onClickLabel = "Open $platform channel", onClick = open)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(if (youtube) R.drawable.ic_creator_youtube else R.drawable.ic_creator_telegram),
                        contentDescription = "$platform logo",
                        modifier = Modifier.size(46.dp).clip(CircleShape),
                        contentScale = ContentScale.Fit
                    )
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!stacked) cta()
            }
            if (stacked) cta()
        }
    }
}
