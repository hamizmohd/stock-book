@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.data.CustomField
import com.stockbook.app.data.FieldKind
import com.stockbook.app.util.*

/** What each kind of field is called, and an example of what to add. */
private val KINDS = listOf(
    Triple(FieldKind.ITEM, "Items", "e.g. Brand, Material, Model no."),
    Triple(FieldKind.PARTY, "Parties", "e.g. Drug licence no., Shop type, Area"),
    Triple(FieldKind.BILL, "Bills", "e.g. PO number, Order by, Delivery date"),
)

/**
 * Settings → Custom fields: the owner's own fields for items, parties and bills (up to [CustomField.MAX_PER_KIND] of
 * each). They show when one is added or edited, can be searched, and print on bills when "On bills" is on.
 */
@Composable
fun CustomFieldsScreen(nav: NavController) {
    val vm = settingsViewModel()
    val ctx = LocalContext.current
    val fields = remember { mutableStateListOf<CustomField>().apply { addAll(vm.settings.customFields) } }
    Scaffold(
        topBar = { BackBar(t("Custom fields"), { nav.back() }) },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().padding(12.dp)) {
                Button(onClick = {
                    val kept = fields.filter { it.name.isNotBlank() }.map { it.copy(name = it.name.trim()) }
                    vm.update { s -> s.copy(customFields = kept) }
                    toast(ctx, t("Saved"))
                    nav.back()
                }, Modifier.fillMaxWidth().height(52.dp)) { Text(t("Save")) }
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    t("They show in the forms, in search, and on bills when On bills is ticked."),
                    fontSize = 13.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            KINDS.forEach { (kind, title, example) ->
                item { SectionTitle(t(title)) }
                fields.forEachIndexed { idx, f ->
                    if (f.kind == kind) {
                        item(key = f.id) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Field(f.name, {
                                    fields[idx] = f.copy(name = it.take(30))
                                }, t("Field name"), Modifier.weight(1f))
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Checkbox(f.onBill, { fields[idx] = f.copy(onBill = it) })
                                    Text(t("On bills"), fontSize = 11.sp, color = TextMuted)
                                }
                                IconButton(onClick = { fields.removeAt(idx) }) {
                                    Icon(Icons.Default.Delete, t("Delete"), tint = TextMuted)
                                }
                            }
                        }
                    }
                }
                item {
                    if (fields.count { it.kind == kind } < CustomField.MAX_PER_KIND) {
                        TextButton(onClick = { fields.add(CustomField(kind = kind)) }) {
                            Icon(Icons.Default.Add, null)
                            Spacer(Modifier.width(6.dp))
                            Text(t("Add field") + " (" + t(example) + ")")
                        }
                    } else {
                        Text(t("Up to {0} fields", CustomField.MAX_PER_KIND), fontSize = 12.sp, color = TextMuted)
                    }
                }
            }
            item {
                Text(
                    t("Deleting a field hides it; what was typed in it stays on the records."),
                    fontSize = 12.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }
    }
}

/**
 * The owner's own fields of one kind in a form: one box per field, [values] keyed by field id. Nothing when the owner
 * has added none.
 */
@Composable
internal fun CustomFieldInputs(
    defs: List<CustomField>,
    values: Map<String, String>,
    onChange: (Map<String, String>) -> Unit,
) {
    defs.forEach { d ->
        Field(values[d.id] ?: "", { onChange(values + (d.id to it)) }, d.name)
    }
}
