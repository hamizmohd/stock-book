@file:OptIn(ExperimentalMaterial3Api::class)

package com.stockbook.app.ui.assistant

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.stockbook.app.container
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.ui.BackBar
import com.stockbook.app.ui.Brand
import com.stockbook.app.ui.CardGray
import com.stockbook.app.ui.Corners
import com.stockbook.app.ui.Ink
import com.stockbook.app.ui.SbType
import com.stockbook.app.ui.Space
import com.stockbook.app.ui.Surface2
import com.stockbook.app.ui.TextMuted
import com.stockbook.app.ui.back
import com.stockbook.app.util.t
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * "Ask StockBook" (docs/ASSISTANT.md): a chat. The owner's question on the right, the assistant's reply on the left
 * in a full sentence with the figure under it, the box pinned above the keyboard. Every figure is the app's own (the
 * same code as Home and Reports), for what this role may see.
 */
@Composable
fun AssistantScreen(nav: NavController) {
    val context = LocalContext.current
    val app = context.container
    val vm = viewModel { AssistantViewModel(app.shop, app.policy) }
    // Held, not read, here: only the box redraws as the owner types, never the whole chat.
    val text = rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val starters = remember { vm.starters() }
    // Only a reply that arrives while the screen is open is read out, not the old ones on coming back.
    val firstNew = remember { (vm.exchanges.lastOrNull()?.id ?: -1) + 1 }
    // The keyboard comes up ready to type, except with TalkBack on, which starts on the greeting instead.
    val talkBack = remember {
        context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    }
    FollowNewest(vm, list)
    // The questions over the box are left out while the newest reply already offers questions or names to tap.
    val newest = vm.exchanges.lastOrNull()?.answer
    val newestOffers = remember(newest) {
        newest != null && replyFor(newest).let { it.suggestions.isNotEmpty() || it.choices.isNotEmpty() }
    }

    val typeFor = remember { { start: String -> text.value = TextFieldValue(start, TextRange(start.length)) } }
    // A suggestion that needs a name starts the question for the owner to finish ("stock " + the item).
    val suggest = remember(vm) {
        { intent: AssistantIntent, from: Understood? ->
            val start = NAME_FIRST[intent]
            if (start != null && from?.parties.isNullOrEmpty() && from?.items.isNullOrEmpty()) {
                typeFor(start)
                focus.requestFocus()
            } else {
                val u = from?.copy(intent = intent, alternatives = emptyList()) ?: Understood(intent)
                vm.answer(askLabel(intent), u)
            }
            Unit
        }
    }

    Scaffold(
        topBar = { BackBar(t("Ask StockBook"), { nav.back() }) },
        bottomBar = {
            AssistantInputBar(
                text = text,
                onSend = {
                    vm.ask(text.value.text)
                    text.value = TextFieldValue("")
                },
                focus = focus,
                autoFocus = !talkBack,
                strip = if (vm.exchanges.isNotEmpty() && !newestOffers) starters else emptyList(),
                onSuggest = { suggest(it, null) },
            )
        },
        containerColor = Surface2,
    ) { pad ->
        LazyColumn(
            state = list,
            modifier = Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Space.Screen, vertical = Space.M),
            verticalArrangement = Arrangement.spacedBy(Space.M, Alignment.Bottom),
        ) {
            item(key = "hello", contentType = "hello") {
                GreetingBubble(if (vm.exchanges.isEmpty()) starters else emptyList()) { suggest(it, null) }
            }
            vm.exchanges.forEach { ex ->
                item(key = "q${ex.id}", contentType = "question") { UserBubble(ex.question) }
                item(key = "a${ex.id}", contentType = "reply") {
                    AssistantExchange(ex, vm, firstNew, nav, suggest) {
                        typeFor(it)
                        focus.requestFocus()
                    }
                }
            }
        }
    }
}

/** A reply's loading, answer and retry state, apart from the screen's layout. */
@Composable
private fun AssistantExchange(
    ex: AssistantViewModel.Exchange,
    vm: AssistantViewModel,
    firstNew: Int,
    nav: NavController,
    suggest: (AssistantIntent, Understood?) -> Unit,
    retry: (String) -> Unit,
) {
    val answer = ex.answer
    if (answer == null) {
        PendingBubble()
    } else {
        val reply = remember(answer) { replyFor(answer) }
        ReplyBubble(
            reply = reply,
            live = ex.id >= firstNew && ex.id == vm.exchanges.last().id,
            showRetry = ChatLog.showRetry(ex, reply, vm.exchanges),
            onAction = { nav.navigate(AssistantActions.route(it)) },
            onPick = { c -> vm.answer(c.label, c.understood) },
            onSuggest = { suggest(it, answer.understood) },
            onRetry = { retry(ex.question) },
        )
    }
}

/**
 * Keeps the newest question in view: when it is asked, when its reply arrives (a long list starts at its top, not
 * scrolled past), and when the keyboard opens over the list.
 */
@Composable
private fun FollowNewest(vm: AssistantViewModel, list: LazyListState) {
    val count = vm.exchanges.size
    val answered = vm.exchanges.lastOrNull()?.answer != null
    LaunchedEffect(vm.exchanges.lastOrNull()?.id, answered) {
        if (count > 0) list.animateScrollToItem(ChatLog.newestQuestionIndex(vm.exchanges))
    }
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(list) {
        snapshotFlow { ime.getBottom(density) > 0 }.distinctUntilChanged().filter { it }.collect {
            if (vm.exchanges.isNotEmpty()) list.scrollToItem(ChatLog.newestQuestionIndex(vm.exchanges))
        }
    }
}

/** The box at the bottom, above the keyboard, with questions to tap over it once the chat has started. */
@Composable
private fun AssistantInputBar(
    text: MutableState<TextFieldValue>,
    onSend: () -> Unit,
    focus: FocusRequester,
    autoFocus: Boolean,
    strip: List<AssistantIntent>,
    onSuggest: (AssistantIntent) -> Unit,
) {
    val value = text.value
    val voice = rememberVoiceInput { heard ->
        val clipped = heard.take(MAX_TYPED)
        text.value = TextFieldValue(clipped, TextRange(clipped.length))
        focus.requestFocus()
    }
    val askName = t("Ask StockBook")
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(vertical = Space.S)) {
            if (value.text.isBlank()) InputSuggestions(strip, onSuggest)
            OutlinedTextField(
                value = value,
                onValueChange = { text.value = it.copy(text = it.text.take(MAX_TYPED)) },
                placeholder = { Text(t("Ask StockBook…"), color = TextMuted, maxLines = 1) },
                maxLines = 3,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
                leadingIcon = voice?.let { speak ->
                    { IconButton(onClick = speak) { Icon(Icons.Default.Mic, t("Voice input"), tint = Brand) } }
                },
                trailingIcon = {
                    val ready = value.text.isNotBlank()
                    IconButton(onClick = onSend, enabled = ready) {
                        Icon(Icons.AutoMirrored.Filled.Send, t("Send question"), tint = if (ready) Brand else TextMuted)
                    }
                },
                shape = Corners.Pill,
                // A border that can be seen (the shared light one is too faint for the one box on the screen).
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = CardGray,
                    focusedContainerColor = Surface2,
                    unfocusedBorderColor = TextMuted,
                    focusedBorderColor = Brand,
                    cursorColor = Brand,
                ),
                textStyle = SbType.Body.copy(color = Ink, fontWeight = FontWeight.Medium),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Space.Screen, vertical = Space.Xs)
                    .focusRequester(focus)
                    .semantics { contentDescription = askName },
            )
            if (voice != null) {
                Text(
                    t("Voice uses your phone's speech service; offline support varies."),
                    style = SbType.BodySmall,
                    color = TextMuted,
                    modifier = Modifier.padding(horizontal = Space.Screen),
                )
            }
        }
    }
    // Here, after the box it moves to, so the box is always there to take it.
    LaunchedEffect(Unit) { if (autoFocus) focus.requestFocus() }
}

@Composable
private fun InputSuggestions(strip: List<AssistantIntent>, onSuggest: (AssistantIntent) -> Unit) {
    if (strip.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = Space.Screen),
        horizontalArrangement = Arrangement.spacedBy(Space.S),
    ) {
        items(strip, key = { it.name }) { i ->
            AssistChip(onClick = { onSuggest(i) }, label = { Text(askLabel(i)) })
        }
    }
}

/** The "Ask StockBook…" bar at the top of the Stock tab: a tap opens the assistant with the keyboard up. */
@Composable
fun AskBar(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = Corners.Pill,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, TextMuted.copy(alpha = 0.3f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.Screen, vertical = Space.S),
    ) {
        Row(
            Modifier.padding(horizontal = Space.L, vertical = Space.M),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.AutoAwesome, null, tint = Brand)
            Spacer(Modifier.width(Space.M))
            Text(t("Ask StockBook…"), style = SbType.Body, color = TextMuted, maxLines = 1)
        }
    }
}

/** Suggestions that need a name start the question in the box (English words the reader knows) instead. */
private val NAME_FIRST = mapOf(
    AssistantIntent.ITEM_STOCK to "stock ",
    AssistantIntent.PARTY_BALANCE to "balance ",
    AssistantIntent.OPEN_PARTY to "open ",
    AssistantIntent.OPEN_ITEM to "open ",
)

/** Letters the box takes: a question is short; longer is pasted text. */
private const val MAX_TYPED = 200
