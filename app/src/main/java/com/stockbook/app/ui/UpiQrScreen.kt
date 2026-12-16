package com.stockbook.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.stockbook.app.util.money
import com.stockbook.app.util.qrBitmap
import com.stockbook.app.util.t

/** The QR page is black on white in both looks: every UPI app's scanner reads that. */
private val PAPER = Color.White
private val PRINT = Color(0xFF15172B)
private val GREYTEXT = Color(0xFF5B6472)

/**
 * B6: the bill's UPI QR, large, for the customer to scan, with the shop's name, the amount and the bill number.
 * The screen goes to full brightness while it shows. "Money received" records the payment ([onPaid]); the owner taps it only
 * after their UPI app shows the money, as the app can't see it arrive.
 */
@Composable
internal fun UpiQrScreen(ui: EntryUiState, amount: Double, link: String, onClose: () -> Unit, onPaid: () -> Unit) {
    val qr = remember(link) { qrBitmap(link, 720).asImageBitmap() }
    FullBrightness()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = PAPER) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = Space.Xxl, vertical = Space.Xxxl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    ui.settings.businessName.ifBlank { t("Pay by UPI") },
                    style = SbType.H2,
                    fontWeight = FontWeight.Bold,
                    color = PRINT,
                    textAlign = TextAlign.Center,
                )
                Text(t("Bill {0}", ui.entry.numberStr), style = SbType.BodySmall, color = GREYTEXT)
                Spacer(Modifier.height(Space.M))
                Text(money(amount), style = SbType.Display, fontWeight = FontWeight.ExtraBold, color = PRINT)
                Spacer(Modifier.height(Space.L))
                Image(qr, t("UPI QR code"), Modifier.fillMaxWidth(0.82f).aspectRatio(1f))
                Spacer(Modifier.height(Space.M))
                Text(t("Scan with any UPI app to pay {0}", money(amount)), style = SbType.Body, color = PRINT)
                Spacer(Modifier.height(Space.Xxl))
                ToneButton(onClick = onPaid, HeroBlue, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(t("Money received"), style = SbType.Title, fontWeight = FontWeight.Bold)
                }
                Text(
                    t("Tap Money received only after your UPI app shows the money has arrived."),
                    style = SbType.BodySmall,
                    color = GREYTEXT,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Space.S),
                )
                TextButton(onClick = onClose, modifier = Modifier.padding(top = Space.S)) {
                    Text(t("Close"), color = HeroBlue)
                }
            }
        }
    }
}

/** Full screen brightness while shown (a QR scans better from a bright screen); the phone's own level after. */
@Composable
private fun FullBrightness() {
    val activity = LocalContext.current.findActivity() ?: return
    DisposableEffect(activity) {
        val window = activity.window
        val before = window.attributes.screenBrightness
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        onDispose { window.attributes = window.attributes.apply { screenBrightness = before } }
    }
}
