package com.stockbook.app.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ManagedActivityResultLauncher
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
import androidx.compose.runtime.saveable.listSaver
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
import com.stockbook.app.data.AppContainer
import com.stockbook.app.data.ReadyItems
import com.stockbook.app.data.repo.SettingsRepository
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

private fun setupActionLabel(step: Int, itemPath: String): String = when {
    step < 3 -> "Next"
    itemPath == "scan" -> "Scan barcode"
    itemPath == "import" -> "Import items from Excel (CSV)"
    itemPath == "starter" -> "Choose from ready list"
    else -> "Add your first item"
}

/** Saves the owner's answers and marks the shop as set up; [gstin] is null when the shop has no GST. */
private fun SettingsRepository.saveSetup(name: String, kind: String, gstin: String?) = update {
    it.copy(
        businessName = name.trim(),
        shopKind = kind,
        simpleMode = kind == "grocery",
        gstin = gstin?.trim()?.uppercase().orEmpty(),
        state = gstin?.let(Gstin::state) ?: it.state,
        setupComplete = true,
    )
}

/** A file picker that hands back the chosen CSV file's text, or says it could not be read. */
@Composable
internal fun rememberCsvPicker(onText: (String) -> Unit): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val ctx = LocalContext.current
    return rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("Could not open CSV")
            }
                .onSuccess(onText)
                .onFailure { toast(ctx, t("Could not read the file")) }
        }
    }
}

/** Four short steps for a new owner, ending with a deliberate first-item path. */
@Composable
fun SetupScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val current = app.settings.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    val a = rememberSaveable(saver = SetupAnswers.Saver) {
        SetupAnswers(current.businessName, current.shopKind.ifBlank { "grocery" }, current.gstin)
    }
    var importText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(a.kind) { a.fitPathToKind() }

    fun finish(next: String? = null) {
        app.settings.saveSetup(a.name, a.kind, a.gstin.takeIf { a.hasGst })
        nav.navigate("home") { popUpTo(Routes.SETUP) { inclusive = true } }
        if (next != null) nav.navigate(next)
    }

    val scan = rememberScanner { code -> finish(Routes.itemEdit(barcode = code)) }
    val importLauncher = rememberCsvPicker { importText = it }
    // "I already have a shop": a backup file restored here replaces the empty shop and setup is over.
    var restoreFrom by remember { mutableStateOf<(() -> java.io.InputStream)?>(null) }
    val backupPicker = rememberBackupPicker { restoreFrom = it }
    restoreFrom?.let { open ->
        RestoreBackupDialog(open, onRestored = {
            app.settings.update { it.copy(setupComplete = true) }
            nav.navigate("home") { popUpTo(Routes.SETUP) { inclusive = true } }
        }) { restoreFrom = null }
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
                        when (a.itemPath) {
                            "scan" -> scan()
                            "import" -> importLauncher.launch(arrayOf("text/*"))
                            "starter" -> finish(Routes.READY_ITEMS)
                            else -> finish(Routes.itemEdit())
                        }
                    }
                },
                enabled = canContinueSetup(step, a.name, a.hasGst, a.gstin),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp),
            ) { Text(t(setupActionLabel(step, a.itemPath))) }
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
                SetupStepBody(step, a, current.language) { code -> app.settings.update { it.copy(language = code) } }
            }
            if (step == 0) {
                item {
                    RestoreOffer(
                        fromDrive = { nav.navigate(Routes.CLOUD_RESTORE) },
                        fromFile = { backupPicker.launch(arrayOf("*/*")) },
                    )
                }
                item { DemoShopOffer { app.openDemo(app.settings.current.language) } }
            }
        }
    }
    importText?.let { text ->
        ConfirmDialog(
            t("Import items?"),
            t("Import the selected CSV? Matching item names will be updated."),
            "Import",
            onDismiss = { importText = null },
        ) { if (app.importSetupCsv(ctx, text)) finish() }
    }
}

/** The owner's answers so far; kept when the phone turns or Android closes the app in the background. */
private class SetupAnswers(
    name: String,
    kind: String,
    gstin: String,
    hasGst: Boolean = gstin.isNotBlank(),
    itemPath: String = "manual",
) {
    var name by mutableStateOf(name)
    var kind by mutableStateOf(kind)
    var hasGst by mutableStateOf(hasGst)
    var gstin by mutableStateOf(gstin)
    var itemPath by mutableStateOf(itemPath)

    /** The ready list is only for kinds of shop that have one. */
    fun fitPathToKind() {
        if (ReadyItems.forKind(kind).isEmpty() && itemPath == "starter") itemPath = "manual"
    }

    companion object {
        val Saver = listSaver<SetupAnswers, Any>(
            save = { listOf(it.name, it.kind, it.gstin, it.hasGst, it.itemPath) },
            restore = {
                SetupAnswers(it[0] as String, it[1] as String, it[2] as String, it[3] as Boolean, it[4] as String)
            },
        )
    }
}

/** The question on the current step. */
@Composable
private fun SetupStepBody(step: Int, a: SetupAnswers, language: String, onLanguage: (String) -> Unit) {
    when (step) {
        0 -> LanguageStep(language, onLanguage)
        1 -> ShopStep(a.name, { a.name = it }, a.kind, { a.kind = it })
        2 -> GstStep(a.hasGst, { a.hasGst = it }, a.gstin, { a.gstin = it.take(15) })
        else -> ItemPathStep(a.kind, a.itemPath) { a.itemPath = it }
    }
}

/** Adds the chosen CSV's items; true when any came in (the owner is told how many), else says why not. */
private fun AppContainer.importSetupCsv(ctx: Context, text: String): Boolean {
    val result = importItemsCsv(shop, items, text)
    val ok = result.added + result.updated > 0
    val message = if (ok) {
        t("{0} added, {1} updated", result.added, result.updated)
    } else {
        result.skipped.firstOrNull() ?: t("No items were imported")
    }
    toast(ctx, message)
    return ok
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
        val ready = ReadyItems.forKind(kind)
        if (ready.isNotEmpty()) {
            FilterChip(
                selected = selected == "starter", onClick = { onSelect("starter") },
                label = { Text(t("Choose from ready list")) },
            )
            if (selected == "starter") {
                val about = ready.size / 10 * 10
                Text(
                    t("About {0} common kirana items with unit, HSN code and GST rate. You tick what you sell.", about),
                )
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
        Field(name, onName, t("Business name"))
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
            Field(gstin, onGstin, t("GSTIN"), capitals = true)
            Gstin.problem(gstin)?.let { Text(t(it)) }
            if (gstin.isBlank()) Text(t("Enter your 15-character GSTIN."))
        }
        Text(t("You can change these details later in Bill Settings."))
    }
}

/** A new phone for a shop that already uses Stock Book: get it back instead of setting up an empty one. */
@Composable
private fun RestoreOffer(fromDrive: () -> Unit, fromFile: () -> Unit) {
    InfoCard(Modifier.fillMaxWidth()) {
        Text(t("Already use Stock Book?"), fontWeight = FontWeight.Bold)
        Text(
            t("Get your shop back on this phone: bills, stock, parties and photos."),
            fontSize = 13.sp,
            color = TextMuted,
        )
        Button(onClick = fromDrive, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(t("Get my shop back from Google Drive"))
        }
        TextButton(onClick = fromFile, modifier = Modifier.fillMaxWidth()) { Text(t("From a backup file")) }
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
