package com.stockbook.app.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.data.AppContainer
import com.stockbook.app.data.ReadyItems
import com.stockbook.app.data.Settings
import com.stockbook.app.data.repo.SettingsRepository
import com.stockbook.app.util.Gstin
import com.stockbook.app.util.LANGUAGES
import com.stockbook.app.util.importItemsCsvInBackground
import com.stockbook.app.util.t
import com.stockbook.app.util.toast
import kotlinx.coroutines.launch

internal val shopKinds = listOf(
    "grocery" to "Kirana / grocery",
    "pharmacy" to "Pharmacy",
    "garments" to "Garments",
    "hardware" to "Hardware",
    "mobile" to "Mobile shop",
    "distributor" to "Distributor",
    "other" to "Other",
)

private fun canContinueSetup(step: Int, a: SetupAnswers): Boolean = when (step) {
    1 -> a.name.isNotBlank()

    // A tax invoice must show the seller's address, so a GST shop gives it before its first bill.
    2 -> !a.hasGst || (a.gstin.isNotBlank() && Gstin.problem(a.gstin) == null && a.address.isNotBlank())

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

/** The skip button's words on [step]; none on the first page, where "Skip setup" is the one to use. */
private fun setupSkipLabel(step: Int): String? = when (step) {
    0 -> null
    1, 2 -> "Skip this step"
    else -> "I'll add items later"
}

/**
 * Saves the owner's answers and marks the shop as set up. Setup may be skipped at any point: what wasn't answered
 * stays as it was (Home's checklist asks for the shop's details later), and a GSTIN is kept only when it is right.
 */
private fun SettingsRepository.saveSetup(a: SetupAnswers) = update {
    val gstin = a.gstin.takeIf { a.hasGst && it.isNotBlank() && Gstin.problem(it) == null }
    it.copy(
        businessName = a.name.trim().ifEmpty { it.businessName },
        phone = a.phone.trim().ifEmpty { it.phone },
        address = a.address.trim().ifEmpty { it.address },
        shopKind = if (a.kindChosen) a.kind else it.shopKind,
        simpleMode = if (a.kindChosen) a.kind == "grocery" else it.simpleMode,
        gstin = gstin?.trim()?.uppercase().orEmpty(),
        state = gstin?.let(Gstin::state) ?: it.state,
        setupComplete = true,
    )
}

/**
 * Four short steps for a new owner, ending with a deliberate first-item path. None has to be answered: each can be
 * skipped, and "Skip setup" opens the app at once.
 */
@Composable
fun SetupScreen(nav: NavController) {
    val ctx = LocalContext.current
    val app = ctx.container
    val current = app.settings.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    val a = rememberSaveable(saver = SetupAnswers.Saver) { SetupAnswers.from(current) }
    var importText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(a.kind) { a.fitPathToKind() }

    fun finish(next: String? = null) {
        app.settings.saveSetup(a)
        nav.navigate("home") { popUpTo(Routes.SETUP) { inclusive = true } }
        if (next != null) nav.navigate(next)
    }

    // The phone's own Back goes to the step before, like the arrow, instead of leaving the app.
    BackHandler(enabled = step > 0) { step-- }
    val scan = rememberScanner { code -> finish(Routes.itemEdit(barcode = code)) }
    val importLauncher = rememberCsvPicker { importText = it }
    val pickBackup = rememberSetupRestore(nav)

    Scaffold(
        topBar = {
            BackBar(t("Set up your shop"), { if (step > 0) step-- else finish() }) {
                TextButton(onClick = { finish() }) { Text(t("Skip setup"), fontWeight = FontWeight.SemiBold) }
            }
        },
        bottomBar = {
            SetupButtons(
                step, a,
                onNext = {
                    a.answered(step)
                    if (step < LAST_STEP) {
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
                onSkip = {
                    a.skipped(step)
                    if (step < LAST_STEP) step++ else finish()
                },
            )
        },
    ) { padding ->
        LazyColumn(
            // Each step opens at its top, however far down the one before was scrolled.
            state = rememberSaveable(step, saver = LazyListState.Saver) { LazyListState() },
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(Space.Xl),
            verticalArrangement = Arrangement.spacedBy(Space.M),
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
                        fromFile = pickBackup,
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
        ) { scope.launch { if (app.importSetupCsv(ctx, text)) finish() } }
    }
}

/**
 * "I already have a shop": picks a backup file, which replaces the empty shop; setup is then over. Returns what opens
 * the file picker.
 */
@Composable
private fun rememberSetupRestore(nav: NavController): () -> Unit {
    val app = LocalContext.current.container
    var restoreFrom by remember { mutableStateOf<(() -> java.io.InputStream)?>(null) }
    val picker = rememberBackupPicker { restoreFrom = it }
    restoreFrom?.let { open ->
        RestoreBackupDialog(open, onRestored = {
            app.settings.update { it.copy(setupComplete = true) }
            nav.navigate("home") { popUpTo(Routes.SETUP) { inclusive = true } }
        }) { restoreFrom = null }
    }
    return { picker.launch(arrayOf("*/*")) }
}

private const val SHOP_STEP = 1
private const val GST_STEP = 2
private const val LAST_STEP = 3

/** The step's main button and, under it, the way past it without answering. */
@Composable
private fun SetupButtons(step: Int, a: SetupAnswers, onNext: () -> Unit, onSkip: () -> Unit) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(Space.L)) {
        Button(onClick = onNext, enabled = canContinueSetup(step, a), modifier = Modifier.fillMaxWidth()) {
            Text(t(setupActionLabel(step, a.itemPath)))
        }
        setupSkipLabel(step)?.let { label ->
            TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) { Text(t(label)) }
        }
    }
}

/** The owner's answers so far; kept when the phone turns or Android closes the app in the background. */
private class SetupAnswers(
    name: String,
    kind: String,
    gstin: String,
    hasGst: Boolean = gstin.isNotBlank(),
    itemPath: String = "manual",
    phone: String = "",
    address: String = "",
) {
    /** The kind of shop was picked, or the page that asks for it was answered (not skipped). */
    var kindChosen by mutableStateOf(false)
    var name by mutableStateOf(name)
    var phone by mutableStateOf(phone)
    var address by mutableStateOf(address)
    var kind by mutableStateOf(kind)
    var hasGst by mutableStateOf(hasGst)
    var gstin by mutableStateOf(gstin)
    var itemPath by mutableStateOf(itemPath)

    /** "Next" on [step]. The kind of shop shown is then the owner's answer, as it is when its ready list is picked. */
    fun answered(step: Int) {
        if (step == SHOP_STEP || (step == LAST_STEP && itemPath == "starter")) kindChosen = true
    }

    /** "Skip this step": a half-typed GSTIN isn't kept. */
    fun skipped(step: Int) {
        if (step == GST_STEP) hasGst = false
    }

    /** The ready list is only for kinds of shop that have one. */
    fun fitPathToKind() {
        if (ReadyItems.forKind(kind).isEmpty() && itemPath == "starter") itemPath = "manual"
    }

    companion object {
        /** Starts from what is saved already (setup opened again, or after a restore). */
        fun from(s: Settings) = SetupAnswers(
            s.businessName, s.shopKind.ifBlank { "grocery" }, s.gstin,
            phone = s.phone, address = s.address,
        ).apply { kindChosen = s.shopKind.isNotBlank() }

        val Saver = listSaver<SetupAnswers, Any>(
            save = {
                listOf(it.name, it.kind, it.gstin, it.hasGst, it.itemPath, it.phone, it.address, it.kindChosen)
            },
            restore = {
                SetupAnswers(
                    it[0] as String, it[1] as String, it[2] as String, it[3] as Boolean, it[4] as String,
                    phone = it[5] as String, address = it[6] as String,
                ).apply { kindChosen = it[7] as Boolean }
            },
        )
    }
}

/** The question on the current step. */
@Composable
private fun SetupStepBody(step: Int, a: SetupAnswers, language: String, onLanguage: (String) -> Unit) {
    when (step) {
        0 -> LanguageStep(language, onLanguage)
        1 -> ShopStep(a)
        2 -> GstStep(a)
        else -> ItemPathStep(a.kind, a.itemPath) { a.itemPath = it }
    }
}

/** Adds the chosen CSV's items; true when any came in (the owner is told how many), else says why not. */
private suspend fun AppContainer.importSetupCsv(ctx: Context, text: String): Boolean {
    val result = importItemsCsvInBackground(shop, items, text)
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
                Text(label, modifier = Modifier.fillMaxWidth().padding(start = Space.S))
            }
        }
    }
}

/** Name, phone and address as printed at the top of every bill, and the kind of shop. */
@Composable
private fun ShopStep(a: SetupAnswers) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Field(a.name, { a.name = it }, t("Business name"))
        Field(a.phone, { a.phone = it }, t("Phone number (shown on bill)"), phone = true)
        AddressField(a)
        Text(t("Shop type"), modifier = Modifier.padding(top = Space.S))
        shopKinds.forEach { (code, label) ->
            FilterChip(
                selected = a.kind == code,
                onClick = {
                    a.kind = code
                    a.kindChosen = true
                },
                label = { Text(t(label)) },
            )
        }
    }
}

@Composable
private fun AddressField(a: SetupAnswers) =
    Field(a.address, { a.address = it }, t("Business address"), singleLine = false, minLines = 2)

@Composable
private fun GstStep(a: SetupAnswers) {
    // Decided once, so the field doesn't vanish with the first letter typed into it.
    val askAddress = remember { a.address.isBlank() }
    Column(verticalArrangement = Arrangement.spacedBy(Space.S)) {
        Text(t("Do you have a GSTIN?"))
        FilterChip(selected = !a.hasGst, onClick = { a.hasGst = false }, label = { Text(t("No")) })
        FilterChip(selected = a.hasGst, onClick = { a.hasGst = true }, label = { Text(t("Yes")) })
        if (a.hasGst) {
            Field(
                a.gstin, { a.gstin = it.take(15) }, t("GSTIN"), capitals = true,
                error = Gstin.problem(a.gstin)?.let(::t),
            )
            if (a.gstin.isBlank()) Text(t("Enter your 15-character GSTIN."))
            // Skipped on the step before: asked here, where the bill needs it.
            if (askAddress) {
                Text(t("A GST bill must show your shop's address."), modifier = Modifier.padding(top = Space.S))
                AddressField(a)
            }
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
            style = SbType.BodySmall,
            color = TextMuted,
        )
        Button(onClick = fromDrive, modifier = Modifier.fillMaxWidth().padding(top = Space.S)) {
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
    Column(Modifier.fillMaxWidth().padding(top = Space.S)) {
        HorizontalDivider()
        Text(t("Just looking?"), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = Space.L))
        Text(
            t("Open a demo shop with a month of bills to explore. Your own shop stays empty until you start it."),
            style = SbType.BodySmall,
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
            modifier = Modifier.fillMaxWidth().padding(top = Space.S),
        ) { Text(t("Try a demo shop")) }
    }
}
