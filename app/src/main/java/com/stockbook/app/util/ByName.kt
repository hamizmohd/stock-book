package com.stockbook.app.util

/** Sorted by name whatever the capitals. Each name is made lower case once, not again at every comparison. */
fun <T> List<T>.sortedByName(name: (T) -> String): List<T> =
    map { name(it).lowercase() to it }.sortedBy { it.first }.map { it.second }
