package com.stockbook.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stockbook.app.container
import com.stockbook.app.util.Catalog
import com.stockbook.app.util.t

/** What to put in a catalogue to share: a category or all, prices or not, only what is in stock. */
@Composable
internal fun CatalogDialog(onDismiss: () -> Unit, onMake: (Catalog.Options) -> Unit) {
    val shop = LocalContext.current.container.shop
    var category by remember { mutableStateOf<String?>(null) }
    var showPrice by remember { mutableStateOf(true) }
    var inStock by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Share catalogue")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    t("Your items with photos and prices as a PDF, to send on WhatsApp or e-mail."),
                    fontSize = 13.sp,
                    color = TextMuted,
                )
                if (shop.categories.isNotEmpty()) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(category == null, { category = null }, label = { Text(t("All")) })
                        shop.categories.forEach { c ->
                            FilterChip(category == c.id, { category = c.id }, label = { Text(c.name) })
                        }
                    }
                }
                CheckRow(showPrice, { showPrice = it }, t("Show prices"))
                CheckRow(inStock, { inStock = it }, t("Only items in stock"))
            }
        },
        confirmButton = {
            TextButton(onClick = { onMake(Catalog.Options(category, inStock, showPrice)) }) { Text(t("Make PDF")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
}
