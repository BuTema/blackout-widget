package com.artem.blackoutwidget

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private const val MONO_LINK = "https://send.monobank.ua/4YvDb3PQVr"
private const val PUMB_LINK = "https://mobile-app.pumb.ua/1mIjO"

/**
 * "Thank the developer": a heart in the header that opens a window with the ways to do it, each with a link and its
 * QR code. It exists only in the build installed from GitHub; the Google Play build has no donation links.
 */
@Composable
fun DonateButton() {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }) {
        Icon(
            painterResource(R.drawable.ic_heart),
            contentDescription = stringResource(R.string.donate_title),
            tint = Color(0xFFE57373),
        )
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.donate_title)) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.donate_text), style = MaterialTheme.typography.bodyMedium)
                    DonateMethod(stringResource(R.string.donate_mono), R.drawable.donate_qr_mono, MONO_LINK)
                    DonateMethod(stringResource(R.string.donate_pumb), R.drawable.donate_qr, PUMB_LINK, hint = stringResource(R.string.donate_pumb_hint))
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.donate_close)) } },
        )
    }
}

/** One way to donate: its name, the QR code, a button that opens the link, and the link itself. */
@Composable
private fun DonateMethod(name: String, qr: Int, link: String, hint: String? = null) {
    val ctx = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // The code is a small picture: scaled without smoothing so its squares stay sharp.
        Image(
            bitmap = ImageBitmap.imageResource(qr),
            contentDescription = name,
            filterQuality = FilterQuality.None,
            modifier = Modifier
                .size(200.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White),
        )
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                try {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                } catch (e: ActivityNotFoundException) {
                    // no browser installed
                }
            },
        ) { Text(stringResource(R.string.donate_open)) }
        Text(
            link,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
