@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.stockbook.app.Routes
import com.stockbook.app.data.*
import com.stockbook.app.util.*
import java.io.File

// Business & bill settings (logo, signature, bill design, GST scheme, loyalty) and stores.

@Composable
fun BusinessScreen(nav: NavController) {
    val ctx = LocalContext.current
    val s = Db.settings
    var name by rememberSaveable { mutableStateOf(s.businessName) }
    var owner by rememberSaveable { mutableStateOf(s.ownerName) }
    var phone by rememberSaveable { mutableStateOf(s.phone) }
    var email by rememberSaveable { mutableStateOf(s.email) }
    var address by rememberSaveable { mutableStateOf(s.address) }
    var gstin by rememberSaveable { mutableStateOf(s.gstin) }
    var state by rememberSaveable { mutableStateOf(s.state) }
    var city by rememberSaveable { mutableStateOf(s.city) }
    var pincode by rememberSaveable { mutableStateOf(s.pincode) }
    var pickState by remember { mutableStateOf(false) }
    var upi by rememberSaveable { mutableStateOf(s.upi) }
    var bank by rememberSaveable { mutableStateOf(s.bankDetails) }
    var footer by rememberSaveable { mutableStateOf(s.billFooter) }
    var theme by rememberSaveable { mutableStateOf(s.billTheme) }
    var roundOff by rememberSaveable { mutableStateOf(s.roundOff) }
    var composition by rememberSaveable { mutableStateOf(s.composition) }
    var compRate by rememberSaveable { mutableStateOf(s.compositionRate.q()) }
    var loyalty by rememberSaveable { mutableStateOf(s.loyalty) }
    var per100 by rememberSaveable { mutableStateOf(s.pointsPer100.q()) }
    var pointValue by rememberSaveable { mutableStateOf(s.pointValue.q()) }
    Scaffold(
        topBar = { BackBar(t("Business & Bill Settings"), { nav.back() }) },
        bottomBar = {
            Button(onClick = {
                Db.updateSettings {
                    it.copy(
                        businessName = name.trim(), ownerName = owner.trim(), phone = phone.trim(),
                        email = email.trim(),
                        address = address.trim(),
                        gstin = gstin.trim().uppercase(), state = state, city = city.trim(), pincode = pincode.trim(),
                        upi = upi.trim(), bankDetails = bank.trim(),
                        billFooter = footer.trim(),
                        billTheme = theme, roundOff = roundOff, composition = composition,
                        compositionRate =
                        num(compRate).takeIf { r -> r > 0 } ?: 1.0,
                        loyalty = loyalty,
                        pointsPer100 = num(
                            per100,
                        ).coerceAtLeast(0.0),
                        pointValue = num(pointValue).coerceAtLeast(0.0),
                    )
                }
                toast(ctx, t("Saved"))
                nav.back()
            }, modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(12.dp).height(48.dp)) {
                Text(t("Save"))
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(t("Business Information"), fontWeight = FontWeight.SemiBold)
            Field(name, { name = it }, t("Business name"))
            Field(owner, { owner = it }, t("Owner name"))
            Field(phone, { phone = it }, t("Phone number (shown on bill)"), phone = true)
            Field(email, { email = it }, t("Email"))
            Field(address, { address = it }, t("Business address"), singleLine = false, minLines = 2)
            Field(gstin, { gstin = it }, t("GSTIN (optional)"))
            PickField(t("State (for IGST / CGST+SGST)"), state.ifBlank { "Select state" }) { pickState = true }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(city, { city = it }, t("City"), Modifier.weight(1f))
                Field(pincode, { v ->
                    if (v.length <= 6 &&
                        v.all(Char::isDigit)
                    ) {
                        pincode = v
                    }
                }, t("Pincode"), Modifier.weight(1f), number = true)
            }
            Spacer(Modifier.height(6.dp))
            Text(t("Payment details on bill"), fontWeight = FontWeight.SemiBold)
            Field(upi, { upi = it }, t("UPI ID"))
            Field(bank, { bank = it }, t("Bank details (name, account no., IFSC)"), singleLine = false, minLines = 3)
            Field(footer, { footer = it }, t("Bill footer / terms"), singleLine = false, minLines = 2)

            Spacer(Modifier.height(6.dp))
            Text(t("Bill design"), fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("classic" to "Classic", "modern" to "Modern", "simple" to "Simple").forEach { (k, l) ->
                    FilterChip(theme == k, { theme = k }, { Text(t(l)) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BrandImage(LOGO, t("Logo"), Modifier.weight(1f))
                BrandImage(SIGNATURE, t("Signature / stamp"), Modifier.weight(1f))
            }
            CheckRow(roundOff, {
                roundOff = it
            }, t("Round off bill totals"), t("Grand total to the nearest rupee, shown as Round Off on the bill"))

            Spacer(Modifier.height(6.dp))
            Text(t("GST scheme"), fontWeight = FontWeight.SemiBold)
            CheckRow(
                composition,
                { composition = it },
                t("Composition scheme"),
                t("No GST on sales bills (Bill of Supply). Pay a flat rate on turnover every quarter (CMP-08)."),
            )
            if (composition) {
                Field(compRate, {
                    compRate = it
                }, t("Composition rate % (traders 1%, restaurants 5%)"), number = true)
            }

            Spacer(Modifier.height(6.dp))
            Text(t("Loyalty points"), fontWeight = FontWeight.SemiBold)
            CheckRow(loyalty, {
                loyalty = it
            }, t("Give loyalty points to customers"), t("Customers earn points on sales and use them as a discount"))
            if (loyalty) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(per100, { per100 = it }, t("Points per ₹100"), Modifier.weight(1f), number = true)
                    Field(pointValue, { pointValue = it }, t("₹ value of 1 point"), Modifier.weight(1f), number = true)
                }
            }
        }
    }
    if (pickState) {
        PickerDialog(t("Select State"), INDIAN_STATES, { it }, onDismiss = { pickState = false }) {
            state =
                it
        }
    }
}

@Composable
fun StoresScreen(nav: NavController) {
    var edit by remember { mutableStateOf<Store?>(null) }
    var del by remember { mutableStateOf<Store?>(null) }
    val stock = Db.stockMap()
    Scaffold(
        topBar = { BackBar(t("Manage Stores"), { nav.back() }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { edit = Store(name = "") },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(t("Add New Store")) },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                Text(
                    t("Keep separate stock for each shop, godown or warehouse. Tap a store to switch to it."),
                    fontSize = 13.sp,
                    color = TextMuted,
                    modifier = Modifier.padding(16.dp),
                )
            }
            items(Db.stores, key = { it.id }) { s ->
                val its = Db.items.filter { it.storeId == s.id }
                ListItem(
                    headlineContent = { Text(s.name, fontWeight = FontWeight.Medium) },
                    supportingContent = {
                        Text(
                            tn(its.size, "{0} item", "{0} items") + " • " + t(
                                "stock {0}",
                                its.sumOf {
                                    stock[it.id] ?: 0.0
                                }.q(),
                            ) + (if (s.address.isNotBlank()) " • ${s.address}" else ""),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingContent = {
                        if (s.id ==
                            Db.storeId
                        ) {
                            Icon(Icons.Default.CheckCircle, "Current", tint = InGreen)
                        } else {
                            Icon(Icons.Default.Store, null)
                        }
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { edit = s }) { Icon(Icons.Default.Edit, "Rename") }
                            if (Db.stores.size >
                                1
                            ) {
                                IconButton(onClick = { del = s }) { Icon(Icons.Default.Delete, "Delete") }
                            }
                        }
                    },
                    modifier = Modifier.clickable {
                        Db.selectStore(s.id)
                        nav.back()
                    },
                )
                HorizontalDivider()
            }
        }
    }
    edit?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.name) }
        var address by remember(s.id) { mutableStateOf(s.address) }
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text(if (s.name.isEmpty()) "Add Store" else "Edit Store") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(name, { name = it }, t("Store or godown name *"))
                    Field(address, { address = it }, t("Store address & city"))
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    Db.saveStore(
                        s.copy(
                            name = name.trim(),
                            address = address.trim(),
                        ),
                    )
                    edit = null
                }) { Text(t("Save")) }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text(t("Cancel")) } },
        )
    }
    del?.let { s ->
        var agree by remember(s.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { del = null },
            title = { Text(t("Delete {0}?", s.name)) },
            text = {
                Column {
                    Text(
                        t(
                            "You will lose all the items and entries of this store and will not be able to get them back.",
                        ),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            agree,
                            { agree = it },
                        )
                        Text(t("I agree to delete the store and its data permanently"), fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = agree, onClick = {
                    Db.deleteStore(s.id)
                    del = null
                }) { Text(t("Delete"), color = OutRed) }
            },
            dismissButton = { TextButton(onClick = { del = null }) { Text(t("Cancel")) } },
        )
    }
}

/** Logo or signature picker for bills (stored next to item photos). */
@Composable
private fun BrandImage(key: String, label: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val v = Photos.version.intValue
    val bmp = remember(key, v) { Photos.load(key, 300)?.asImageBitmap() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !Photos.save(ctx, key, uri)) toast(ctx, t("Couldn't read this picture"))
    }
    Column(
        modifier.background(CardGray, RoundedCornerShape(12.dp)).clickable { pick.launch("image/*") }.padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(64.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (bmp != null) {
                Image(bmp, label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            } else {
                Icon(Icons.Default.AddPhotoAlternate, null, tint = TextMuted)
            }
        }
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        if (bmp !=
            null
        ) {
            Text(
                t("Remove"),
                fontSize = 12.sp,
                color = OutRed,
                modifier = Modifier.clickable {
                    Photos.delete(key)
                }.padding(2.dp),
            )
        } else {
            Text(t("Tap to add"), fontSize = 12.sp, color = TextMuted)
        }
    }
}

/** A checkbox row whose whole line is tappable. */
@Composable
fun CheckRow(checked: Boolean, onChange: (Boolean) -> Unit, title: String, sub: String = "") {
    Row(
        Modifier.fillMaxWidth().clickable {
            onChange(!checked)
        }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onChange)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = TextMuted)
        }
    }
}
