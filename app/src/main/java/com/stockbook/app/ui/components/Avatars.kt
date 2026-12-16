package com.stockbook.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BakeryDining
import androidx.compose.material.icons.filled.Cake
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Coffee
import androidx.compose.material.icons.filled.Cookie
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.LocalDrink
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Medication
import androidx.compose.material.icons.filled.OilBarrel
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RamenDining
import androidx.compose.material.icons.filled.Soap
import androidx.compose.material.icons.filled.Toys
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.stockbook.app.data.PartyType

// A4 of docs/ROAD_TO_10_UI.md: list identity. An item shows its photo, else an icon for its category, else a letter;
// a party shows a letter in a colour of its own with a small customer or supplier badge.

/** Words in a category name (English, lower case) and the icon they stand for, checked in this order. */
private val CATEGORY_ICONS: List<Pair<List<String>, ImageVector>> = listOf(
    listOf("tea", "coffee") to Icons.Default.Coffee,
    listOf("oil", "ghee") to Icons.Default.OilBarrel,
    listOf("milk", "dairy", "curd", "paneer", "drink", "water", "juice", "beverage") to Icons.Default.LocalDrink,
    listOf("biscuit", "snack", "namkeen", "chips") to Icons.Default.Cookie,
    listOf("bread", "bakery") to Icons.Default.BakeryDining,
    listOf("sweet", "chocolate", "candy", "cake") to Icons.Default.Cake,
    listOf("spice", "masala", "chilli") to Icons.Default.Whatshot,
    listOf("rice", "grain", "flour", "atta", "sooji", "dal", "pulse", "sugar", "salt", "jaggery") to
        Icons.Default.Grain,
    listOf("dry fruit", "nut", "fruit", "vegetable", "veg") to Icons.Default.Eco,
    listOf("ready", "instant", "noodle") to Icons.Default.RamenDining,
    listOf("bath", "body", "soap", "shampoo", "personal") to Icons.Default.Soap,
    listOf("clean", "household", "detergent") to Icons.Default.CleaningServices,
    listOf("stationery", "pen", "book") to Icons.Default.EditNote,
    listOf("medicine", "pharma", "tablet", "health") to Icons.Default.Medication,
    listOf("mobile", "electronic", "charger", "phone") to Icons.Default.Devices,
    listOf("cloth", "garment", "textile", "saree", "shirt") to Icons.Default.Checkroom,
    listOf("hardware", "tool", "paint") to Icons.Default.Handyman,
    listOf("toy") to Icons.Default.Toys,
    listOf("cosmetic", "beauty") to Icons.Default.Face,
)

/** The icon for a category called [name], or null when no word in it is known. */
fun categoryIcon(name: String?): ImageVector? {
    val n = name?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    return CATEGORY_ICONS.firstOrNull { (words, _) -> words.any { it in n } }?.second
}

/** A round avatar with an icon on [name]'s own tone (used for an item's category). */
@Composable
fun ToneIcon(name: String, icon: ImageVector, size: Int = AVATAR) {
    val (ink, soft) = avatarColors(name)
    Box(Modifier.size(size.dp).background(soft, Corners.Small), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = ink, modifier = Modifier.size((size * ICON_PART).dp))
    }
}

/** A party's avatar: its letter in its own colour, with a small badge saying customer or supplier. */
@Composable
fun PartyAvatar(name: String, type: PartyType) {
    Box {
        LetterChip(name)
        val supplier = type == PartyType.SUPPLIER
        Box(
            Modifier.align(Alignment.BottomEnd).size(BADGE.dp).background(Surface2, CircleShape)
                .border(1.dp, Hairline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (supplier) Icons.Default.LocalShipping else Icons.Default.Person,
                null,
                tint = if (supplier) Amber else Brand,
                modifier = Modifier.size((BADGE * ICON_PART).dp),
            )
        }
    }
}

internal const val AVATAR = 44
private const val BADGE = 18
private const val ICON_PART = 0.6f
