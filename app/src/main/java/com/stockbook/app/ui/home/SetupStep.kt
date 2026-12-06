package com.stockbook.app.ui

/** One step of the Getting started card: what to do, a hint, whether it is done, and where it opens. */
internal class SetupStep(val title: String, val hint: String, val done: Boolean, val open: () -> Unit)
