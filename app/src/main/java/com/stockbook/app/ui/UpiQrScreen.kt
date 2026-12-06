package com.stockbook.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import androidx.compose.ui.unit.sp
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
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    ui.settings.businessName.ifBlank { t("Pay by UPI") },
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = PRINT,
                    textAlign = TextAlign.Center,
                )
                Text(t("Bill {0}", ui.entry.numberStr), fontSize = 14.sp, color = GREYTEXT)
                Spacer(Modifier.height(12.dp))
                Text(money(amount), fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, color = PRINT)
                Spacer(Modifier.height(16.dp))
                Image(qr, t("UPI QR code"), Modifier.fillMaxWidth(0.82f).aspectRatio(1f))
                Spacer(Modifier.height(12.dp))
                Text(t("Scan with any UPI app to pay {0}", money(amount)), fontSize = 15.sp, color = PRINT)
                Spacer(Modifier.height(24.dp))
                Button(
                    onClick = onPaid,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = HeroBlue, contentColor = Color.White),
                ) { Text(t("Money received"), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                Text(
                    t("Tap Money received only after your UPI app shows the money has arrived."),
                    fontSize = 13.sp,
                    color = GREYTEXT,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp),
                )
                TextButton(onClick = onClose, modifier = Modifier.padding(top = 8.dp)) {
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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
