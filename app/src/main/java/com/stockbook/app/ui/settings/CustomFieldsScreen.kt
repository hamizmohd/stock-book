@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.stockbook.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.data.CustomField
import com.stockbook.app.data.FieldKind
import com.stockbook.app.data.FieldType
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.util.*

/** Each kind of field: its title, where its fields show, and ready names to add with one tap (and their type). */
private class KindInfo(
    val kind: FieldKind,
    val title: String,
    val where: String,
    val ideas: List<Pair<String, FieldType>>,
)

private val KINDS = listOf(
    KindInfo(
        FieldKind.ITEM, "Items", "On the item form and page, in item search and the stock report.",
        listOf(
            "Brand" to FieldType.TEXT, "Size" to FieldType.TEXT, "Colour" to FieldType.TEXT,
            "Model no." to FieldType.TEXT, "Warranty months" to FieldType.NUMBER, "Rack no." to FieldType.TEXT,
        ),
    ),
    KindInfo(
        FieldKind.PARTY, "Parties", "On the party form and page, and in party search.",
        listOf(
            "Drug licence no." to FieldType.TEXT, "Area" to FieldType.TEXT, "Shop type" to FieldType.CHOICE,
            "Birthday" to FieldType.DATE, "FSSAI no." to FieldType.TEXT,
        ),
    ),
    KindInfo(
        FieldKind.BILL, "Bills", "On the bill form and the saved bill.",
        listOf(
            "PO number" to FieldType.TEXT, "Vehicle no." to FieldType.TEXT, "Delivery date" to FieldType.DATE,
            "Order by" to FieldType.TEXT, "Transport" to FieldType.TEXT,
        ),
    ),
)

/** How each type is named, with its icon. */
private val TYPES = listOf(
    Triple(FieldType.TEXT, "Text", Icons.Default.ShortText),
    Triple(FieldType.NUMBER, "Number", Icons.Default.Pin),
    Triple(FieldType.DATE, "Date", Icons.Default.Event),
    Triple(FieldType.CHOICE, "List of choices", Icons.Default.List),
    Triple(FieldType.YES_NO, "Yes / No", Icons.Default.ToggleOn),
)

private fun typeName(t: FieldType) = TYPES.first { it.first == t }.second
private fun typeIcon(t: FieldType): ImageVector = TYPES.first { it.first == t }.third

/** How many records of [kind] have something in field [id]. */
private fun filledCount(shop: ShopQueries, kind: FieldKind, id: String): Pair<Int, Int> = when (kind) {
    FieldKind.ITEM -> shop.storeItems().let { l -> l.count { !it.fields[id].isNullOrBlank() } to l.size }
    FieldKind.PARTY -> shop.parties.let { l -> l.count { !it.fields[id].isNullOrBlank() } to l.size }
    FieldKind.BILL -> shop.storeEntries().let { l -> l.count { !it.fields[id].isNullOrBlank() } to l.size }
}

/**
 * Settings → Custom fields: the owner's own fields for items, parties and bills (up to [CustomField.MAX_PER_KIND] of
 * each), each a type (text, number, date, a list of choices, yes / no), required or not, printed on bills or not.
 * Each field is a card saying what it is and how many records have it filled; tap to change, arrows to reorder.
 */
@Composable
fun CustomFieldsScreen(nav: NavController) {
    val vm = settingsViewModel()
    val ctx = LocalContext.current
    val shop = ctx.container.shop
    val fields = vm.settings.customFields
    var editing by remember { mutableStateOf<CustomField?>(null) }
    fun store(list: List<CustomField>) = vm.update { it.copy(customFields = list) }
    Scaffold(topBar = { BackBar(t("Custom fields"), { nav.back() }) }, containerColor = Surface2) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = Space.Xxl)) {
            item {
                HowItWorks(
                    "custom-fields",
                    "Keep your own details on items, parties and bills: a brand, a licence number, a PO number.",
                    "The field is hidden from forms and bills. What was typed in it stays on the records.",
                    modifier = Modifier.padding(horizontal = Space.L, vertical = Space.S),
                )
            }
            KINDS.forEach { k ->
                val mine = fields.filter { it.kind == k.kind }
                item(key = "head-${k.kind}") {
                    SectionTitle(t(k.title), Modifier.padding(top = Space.S)) {
                        Text("${mine.size} / ${CustomField.MAX_PER_KIND}", style = SbType.BodySmall, color = TextMuted)
                    }
                    Text(
                        t(k.where),
                        style = SbType.Caption,
                        color = TextMuted,
                        modifier = Modifier.padding(horizontal = Space.L),
                    )
                }
                mine.forEachIndexed { i, f ->
                    item(key = f.id) {
                        FieldCard(f, filledCount(shop, k.kind, f.id), i > 0, i < mine.size - 1, { editing = f }) { by ->
                            store(moved(fields, f, by))
                        }
                    }
                }
                item(key = "add-${k.kind}") {
                    if (mine.size < CustomField.MAX_PER_KIND) {
                        AddIdeas(k, mine) { name, type ->
                            editing = CustomField(name = name, kind = k.kind, type = type)
                        }
                    }
                }
            }
        }
    }
    editing?.let { f ->
        val isNew = fields.none { it.id == f.id }
        FieldEditor(f, isNew, fields, onDismiss = { editing = null }, onDelete = {
            editing = null
            store(fields.filterNot { it.id == f.id })
            toast(ctx, t("Field deleted"))
        }) { saved ->
            editing = null
            store(if (isNew) fields + saved else fields.map { if (it.id == saved.id) saved else it })
            toast(ctx, t("Saved"))
        }
    }
}

/** [fields] with [f] moved up (-1) or down (+1) among the fields of its own kind. */
private fun moved(fields: List<CustomField>, f: CustomField, by: Int): List<CustomField> {
    val mine = fields.filter { it.kind == f.kind }.toMutableList()
    val i = mine.indexOf(f)
    val j = (i + by).coerceIn(0, mine.size - 1)
    mine.add(j, mine.removeAt(i))
    return fields.filter { it.kind != f.kind } + mine
}

/** One field: name, type, what is on, how many records have it filled; tap to change, arrows to reorder. */
@Composable
private fun FieldCard(
    f: CustomField,
    filled: Pair<Int, Int>,
    canUp: Boolean,
    canDown: Boolean,
    onOpen: () -> Unit,
    onMove: (Int) -> Unit,
) {
    Row(Modifier.listCard(onOpen), verticalAlignment = Alignment.CenterVertically) {
        IconChip(typeIcon(f.type))
        Spacer(Modifier.width(Space.M))
        Column(Modifier.weight(1f)) {
            Text(f.name, fontWeight = FontWeight.SemiBold, style = SbType.Body)
            val tags = listOfNotNull(
                t(typeName(f.type)),
                t("Required").takeIf { f.required },
                t("On bills").takeIf { f.onBill },
            )
            Text(tags.joinToString(" · "), style = SbType.Caption, color = TextMuted)
            if (f.type == FieldType.CHOICE && f.options.isNotEmpty()) {
                Text(f.options.joinToString(", "), style = SbType.Caption, color = TextMuted, maxLines = 1)
            }
            Text(t("Filled on {0} of {1}", filled.first, filled.second), style = SbType.Caption, color = TextMuted)
        }
        Column {
            IconButton(onClick = { onMove(-1) }, enabled = canUp) { Icon(Icons.Default.KeyboardArrowUp, t("Move up")) }
            IconButton(onClick = { onMove(1) }, enabled = canDown) {
                Icon(Icons.Default.KeyboardArrowDown, t("Move down"))
            }
        }
    }
}

/** "Add field", and ready names not yet used, one tap each. */
@Composable
private fun AddIdeas(k: KindInfo, mine: List<CustomField>, onAdd: (String, FieldType) -> Unit) {
    val ideas = k.ideas.filter { (n, _) -> mine.none { it.name.equals(t(n), true) } }
    Column(Modifier.padding(horizontal = Space.L, vertical = Space.Xs)) {
        OutlinedButton(onClick = { onAdd("", FieldType.TEXT) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Default.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(Space.Xs))
            Text(t("Add field"))
        }
        if (ideas.isNotEmpty()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(top = Space.Xs),
                horizontalArrangement = Arrangement.spacedBy(Space.Xs),
            ) {
                ideas.forEach { (n, type) ->
                    AssistChip(
                        onClick = { onAdd(t(n), type) },
                        label = { Text(t(n)) },
                        leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(16.dp)) },
                    )
                }
            }
        }
    }
}

/** A field's name, type, choices, and whether it is required and printed on bills; Delete for one already saved. */
@Composable
private fun FieldEditor(
    f: CustomField,
    isNew: Boolean,
    all: List<CustomField>,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (CustomField) -> Unit,
) {
    var name by remember { mutableStateOf(f.name) }
    var type by remember { mutableStateOf(f.type) }
    var options by remember { mutableStateOf(f.options.joinToString(", ")) }
    var required by remember { mutableStateOf(f.required) }
    var onBill by remember { mutableStateOf(f.onBill) }
    var confirmDelete by remember { mutableStateOf(false) }
    val choices = options.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val clash = all.any { it.id != f.id && it.kind == f.kind && it.name.equals(name.trim(), true) }
    val problem = fieldProblem(name, clash, type, choices)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) t("New field") else t("Change field")) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Space.S),
            ) {
                Field(name, { name = it.take(30) }, t("Field name"))
                TypePicker(type) { type = it }
                if (type == FieldType.CHOICE) {
                    Field(options, { options = it }, t("Choices, separated by commas"), singleLine = false)
                }
                SwitchLine(t("Must be filled"), t("The form won't save without it"), required) { required = it }
                SwitchLine(t("Print on bills"), t("Shown on PDF and printed bills"), onBill) { onBill = it }
                if (!isNew) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, null, tint = OutRed)
                        Spacer(Modifier.width(Space.Xs))
                        Text(t("Delete field"), color = OutRed)
                    }
                }
                problem?.takeIf {
                    name.isNotEmpty() || !isNew
                }?.let { Text(it, color = OutRed, style = SbType.Caption) }
            }
        },
        confirmButton = {
            TextButton(enabled = problem == null, onClick = {
                onSave(
                    f.copy(
                        name = name.trim(), type = type, required = required, onBill = onBill,
                        options = if (type == FieldType.CHOICE) choices else emptyList(),
                    ),
                )
            }) { Text(t("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("Cancel")) } },
    )
    if (confirmDelete) {
        ConfirmDialog(
            t("Delete field?"),
            t("The field is hidden from forms and bills. What was typed in it stays on the records."),
            t("Delete"),
            onDismiss = { confirmDelete = false },
        ) {
            confirmDelete = false
            onDelete()
        }
    }
}

/** What stops a field from being saved, or null. */
private fun fieldProblem(name: String, clash: Boolean, type: FieldType, choices: List<String>): String? = when {
    name.isBlank() -> t("Give the field a name")
    clash -> t("There is already a field with this name")
    type == FieldType.CHOICE && choices.size < 2 -> t("Write at least two choices, separated by commas")
    else -> null
}

@Composable
private fun TypePicker(type: FieldType, onPick: (FieldType) -> Unit) {
    Text(t("Type"), style = SbType.BodySmall, color = TextMuted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.Xs)) {
        TYPES.forEach { (ty, label, icon) ->
            FilterChip(
                type == ty,
                { onPick(ty) },
                label = { Text(t(label)) },
                leadingIcon = { Icon(icon, null, Modifier.size(16.dp)) },
            )
        }
    }
}

@Composable
private fun SwitchLine(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable {
            onChange(!on)
        }.padding(vertical = Space.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = SbType.Body)
            Text(sub, style = SbType.Caption, color = TextMuted)
        }
        Switch(on, onChange)
    }
}

/**
 * The owner's own fields of one kind in a form, each typed in its own way: words, a number, a date from a calendar,
 * one of its choices, or yes / no. [values] keyed by field id; a required field says so in its label. Nothing when
 * the owner has added none.
 */
@Composable
internal fun CustomFieldInputs(
    defs: List<CustomField>,
    values: Map<String, String>,
    onChange: (Map<String, String>) -> Unit,
) {
    defs.forEach { d ->
        val v = values[d.id].orEmpty()
        val label = d.name + if (d.required) " *" else ""
        fun set(x: String) = onChange(values + (d.id to x))
        when (d.type) {
            FieldType.TEXT -> Field(v, ::set, label)
            FieldType.NUMBER -> Field(v, ::set, label, number = true)
            FieldType.DATE -> DateValue(label, v, ::set)
            FieldType.CHOICE -> ChoiceValue(label, d.options, v, ::set)
            FieldType.YES_NO -> SwitchLine(label, "", v == YES) { set(if (it) YES else NO) }
        }
    }
}

private const val YES = "Yes"
private const val NO = "No"

/** A date field: shows the date (or "Pick a date") and opens the calendar. */
@Composable
private fun DateValue(label: String, v: String, onSet: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = Space.Xs)) {
        Text(label, style = SbType.BodySmall, color = TextMuted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Event, null, tint = Brand, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.S))
            Text(
                v.ifBlank {
                    t("Pick a date")
                },
                style = SbType.Body, color = if (v.isBlank()) TextMuted else Ink, modifier = Modifier.weight(1f),
            )
            if (v.isNotBlank()) IconButton(onClick = { onSet("") }) { Icon(Icons.Default.Close, t("Clear")) }
        }
    }
    if (open) {
        DatePick(parseDay(v) ?: System.currentTimeMillis(), onDismiss = { open = false }) { onSet(dayText(it)) }
    }
}

/** A list-of-choices field: its choices side by side; tap one to pick it, again to clear. */
@Composable
private fun ChoiceValue(label: String, options: List<String>, v: String, onSet: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = Space.Xs)) {
        Text(label, style = SbType.BodySmall, color = TextMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.Xs)) {
            // A value typed before the field became a list still shows, so nothing is lost.
            (options + listOfNotNull(v.takeIf { it.isNotBlank() && it !in options })).forEach { o ->
                FilterChip(v == o, { onSet(if (v == o) "" else o) }, label = { Text(o) })
            }
        }
    }
}

/** A date field's value: "05 Dec 2026" in English in every language (as on bills), so it reads the same everywhere. */
private fun dayText(t: Long): String = java.text.SimpleDateFormat(DAY_FORMAT, java.util.Locale.ENGLISH).format(t)

private fun parseDay(s: String): Long? =
    runCatching { java.text.SimpleDateFormat(DAY_FORMAT, java.util.Locale.ENGLISH).parse(s)?.time }.getOrNull()

private const val DAY_FORMAT = "dd MMM yyyy"
