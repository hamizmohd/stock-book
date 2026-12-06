package com.stockbook.app.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.util.Gstin
import com.stockbook.app.util.LANGUAGES
import com.stockbook.app.util.importItemsCsv
import com.stockbook.app.util.t
import com.stockbook.app.util.toast

internal val shopKinds = listOf(
    "grocery" to "Kirana / grocery",
    "pharmacy" to "Pharmacy",
    "garments" to "Garments",
    "hardware" to "Hardware",
    "mobile" to "Mobile shop",
    "distributor" to "Distributor",
    "other" to "Other",
)

private fun canContinueSetup(step: Int, name: String, hasGst: Boolean, gstin: String): Boolean = when (step) {
    1 -> name.isNotBlank()
    2 -> !hasGst || (gstin.isNotBlank() && Gstin.problem(gstin) == null)
    else -> true
}

private fun setupStepTitle(step: Int): String = when (step) {
    0 -> "Select language"
    1 -> "Shop details"
    2 -> "GST details"
    else -> "Add your first item"
}

private val kiranaStarterItems = listOf(
    "Rice" to "KG", "Wheat flour" to "KG", "Sugar" to "KG", "Salt" to "KG", "Tea" to "PCS",
    "Milk" to "L", "Cooking oil" to "L", "Dal" to "KG", "Biscuits" to "PCS", "Soap" to "PCS",
)

private fun kiranaStarterCsv(): String =
    "Item Name,Unit\n" + kiranaStarterItems.joinToString("\n") { (name, unit) -> "$name,$unit" }

private fun setupActionLabel(step: Int, itemPath: String): String = when {
    step < 3 -> "Next"
    itemPath == "scan" -> "Scan barcode"
    itemPath == "import" -> "Import items from Excel (CSV)"
    itemPath == "starter" -> "Use starter list"
    else -> "Add your first item"
}

/** Four short steps for a new owner, ending with a deliberate first-item path. */
@Composable
@Suppress("LongMethod", "CyclomaticComplexMethod")
fun SetupScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val current = app.settings.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf(current.businessName) }
    var kind by rememberSaveable { mutableStateOf(current.shopKind.ifBlank { "grocery" }) }
    var hasGst by rememberSaveable { mutableStateOf(current.gstin.isNotBlank()) }
    var gstin by rememberSaveable { mutableStateOf(current.gstin) }
    var itemPath by rememberSaveable { mutableStateOf("manual") }
    var importText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(kind) {
        if (kind != "grocery" && itemPath == "starter") itemPath = "manual"
    }

    fun finish(next: String? = null) {
        app.settings.update {
            it.copy(
                businessName = name.trim(),
                shopKind = kind,
                simpleMode = kind == "grocery",
                gstin = if (hasGst) gstin.trim().uppercase() else "",
                state = if (hasGst) Gstin.state(gstin) ?: it.state else it.state,
                setupComplete = true,
            )
        }
        nav.navigate("home") { popUpTo(Routes.SETUP) { inclusive = true } }
        if (next != null) nav.navigate(next)
    }

    val scan = rememberScanner { code -> finish(Routes.itemEdit(barcode = code)) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("Could not open CSV")
            }
                .onSuccess { importText = it }
                .onFailure { toast(ctx, t("Could not read the file")) }
        }
    }

    Scaffold(
        topBar = {
            BackBar(t("Set up your shop"), {
                if (step > 0) step-- else nav.navigate("home") { popUpTo("setup") { inclusive = true } }
            })
        },
        bottomBar = {
            Button(
                onClick = {
                    if (step < 3) {
                        step++
                    } else {
                        when (itemPath) {
                            "scan" -> scan()

                            "import" -> importLauncher.launch(arrayOf("text/*"))

                            "starter" -> {
                                val result = importItemsCsv(app.shop, app.items, kiranaStarterCsv())
                                if (result.added > 0) finish() else toast(ctx, t("No items were imported"))
                            }

                            else -> finish(Routes.itemEdit())
                        }
                    }
                },
                enabled = canContinueSetup(step, name, hasGst, gstin),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp),
            ) { Text(t(setupActionLabel(step, itemPath))) }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(t("Step {0} of 4", step + 1), fontWeight = FontWeight.Bold)
                Text(t(setupStepTitle(step)))
            }
            item {
                when (step) {
                    0 -> LanguageStep(current.language) { code -> app.settings.update { it.copy(language = code) } }
                    1 -> ShopStep(name, { name = it }, kind, { kind = it })
                    2 -> GstStep(hasGst, { hasGst = it }, gstin, { gstin = it.take(15) })
                    else -> ItemPathStep(kind, itemPath) { itemPath = it }
                }
            }
            if (step == 0) item { DemoShopOffer { app.openDemo(app.settings.current.language) } }
        }
    }
    importText?.let { text ->
        ConfirmDialog(
            t("Import items?"),
            t("Import the selected CSV? Matching item names will be updated."),
            "Import",
            onDismiss = { importText = null },
        ) {
            val result = importItemsCsv(app.shop, app.items, text)
            if (result.added + result.updated > 0) {
                toast(ctx, t("{0} added, {1} updated", result.added, result.updated))
                finish()
            } else {
                toast(ctx, result.skipped.firstOrNull() ?: t("No items were imported"))
            }
        }
    }
}

@Composable
private fun ItemPathStep(kind: String, selected: String, onSelect: (String) -> Unit) {
    Column {
        Text(t("Choose how to add items"))
        listOf(
            "manual" to "Add your first item",
            "scan" to "Scan barcode",
            "import" to "Import items from Excel (CSV)",
        ).forEach { (code, label) ->
            FilterChip(selected = selected == code, onClick = { onSelect(code) }, label = { Text(t(label)) })
        }
        if (kind == "grocery") {
            FilterChip(
                selected = selected == "starter", onClick = { onSelect("starter") },
                label = { Text(t("Kirana starter list")) },
            )
            if (selected == "starter") {
                Text(kiranaStarterItems.joinToString(", ") { it.first })
                Text(t("Prices and stock start at zero. Set them before billing."))
            }
        }
    }
}

@Composable
private fun LanguageStep(selected: String, onSelect: (String) -> Unit) {
    Column {
        LANGUAGES.forEach { (code, label) ->
            TextButton(onClick = { onSelect(code) }, modifier = Modifier.fillMaxWidth()) {
                RadioButton(selected = selected == code, onClick = null)
                Text(label, modifier = Modifier.fillMaxWidth().padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun ShopStep(name: String, onName: (String) -> Unit, kind: String, onKind: (String) -> Unit) {
    Column {
        OutlinedTextField(
            value = name,
            onValueChange = onName,
            label = { Text(t("Business name")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(t("Shop type"), modifier = Modifier.padding(top = 16.dp))
        shopKinds.forEach { (code, label) ->
            FilterChip(selected = kind == code, onClick = { onKind(code) }, label = { Text(t(label)) })
        }
    }
}

@Composable
private fun GstStep(hasGst: Boolean, onHasGst: (Boolean) -> Unit, gstin: String, onGstin: (String) -> Unit) {
    Column {
        Text(t("Do you have a GSTIN?"))
        FilterChip(selected = !hasGst, onClick = { onHasGst(false) }, label = { Text(t("No")) })
        FilterChip(selected = hasGst, onClick = { onHasGst(true) }, label = { Text(t("Yes")) })
        if (hasGst) {
            OutlinedTextField(
                value = gstin,
                onValueChange = onGstin,
                label = { Text(t("GSTIN")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Gstin.problem(gstin)?.let { Text(t(it)) }
            if (gstin.isBlank()) Text(t("Enter your 15-character GSTIN."))
        }
        Text(t("You can change these details later in Bill Settings."))
    }
}

/**
 * S5: look around a demo shop before setting up. It opens as a business of its own, so the owner's shop stays empty
 * until they start it; the screens start again in the demo.
 */
@Composable
private fun DemoShopOffer(open: () -> Unit) {
    val activity = LocalActivity.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        HorizontalDivider()
        Text(t("Just looking?"), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp))
        Text(
            t("Open a demo shop with a month of bills to explore. Your own shop stays empty until you start it."),
            fontSize = 13.sp,
            color = TextMuted,
        )
        OutlinedButton(
            onClick = {
                open()
                activity?.let {
                    it.finish()
                    it.startActivity(it.intent)
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) { Text(t("Try a demo shop")) }
    }
}
