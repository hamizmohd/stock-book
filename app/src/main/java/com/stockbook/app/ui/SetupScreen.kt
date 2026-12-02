package com.stockbook.app.ui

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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.container
import com.stockbook.app.util.LANGUAGES
import com.stockbook.app.util.t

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
    2 -> !hasGst || (gstin.trim().length == 15 && gstin.trim().all(Char::isLetterOrDigit))
    else -> true
}

private fun setupStepTitle(step: Int): String = when (step) {
    0 -> "Select language"
    1 -> "Shop details"
    else -> "GST details"
}

/** Three short steps for a new owner, followed by the existing item editor. */
@Composable
fun SetupScreen(nav: NavController) {
    val app = LocalContext.current.container
    val current = app.settings.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf(current.businessName) }
    var kind by rememberSaveable { mutableStateOf(current.shopKind.ifBlank { "grocery" }) }
    var hasGst by rememberSaveable { mutableStateOf(current.gstin.isNotBlank()) }
    var gstin by rememberSaveable { mutableStateOf(current.gstin) }

    Scaffold(
        topBar = {
            BackBar(t("Set up your shop"), {
                if (step > 0) step-- else nav.navigate("home") { popUpTo("setup") { inclusive = true } }
            })
        },
        bottomBar = {
            Button(
                onClick = {
                    if (step < 2) {
                        step++
                    } else {
                        app.settings.update {
                            it.copy(
                                businessName = name.trim(),
                                shopKind = kind,
                                gstin = if (hasGst) gstin.trim().uppercase() else "",
                                setupComplete = true,
                            )
                        }
                        nav.navigate("home") { popUpTo("setup") { inclusive = true } }
                        nav.navigate(Routes.itemEdit())
                    }
                },
                enabled = canContinueSetup(step, name, hasGst, gstin),
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp),
            ) { Text(t(if (step == 2) "Add your first item" else "Next")) }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(t("Step {0} of 3", step + 1), fontWeight = FontWeight.Bold)
                Text(t(setupStepTitle(step)))
            }
            item {
                when (step) {
                    0 -> LanguageStep(current.language) { code -> app.settings.update { it.copy(language = code) } }
                    1 -> ShopStep(name, { name = it }, kind, { kind = it })
                    else -> GstStep(hasGst, { hasGst = it }, gstin, { gstin = it.take(15) })
                }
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
            Text(t("GSTIN must be 15 letters or numbers."))
        }
        Text(t("You can change these details later in Bill Settings."))
    }
}
