@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.stockbook.app.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.ui.Brand
import com.stockbook.app.ui.BrandSoft
import com.stockbook.app.ui.Corners
import com.stockbook.app.ui.Hairline
import com.stockbook.app.ui.InGreen
import com.stockbook.app.ui.Ink
import com.stockbook.app.ui.OutRed
import com.stockbook.app.ui.SbType
import com.stockbook.app.ui.Space
import com.stockbook.app.ui.TextMuted
import com.stockbook.app.util.t

/** The assistant's first words, with what to ask as taps until the first question. */
@Composable
internal fun GreetingBubble(starters: List<AssistantIntent>, onSuggest: (AssistantIntent) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        AssistantSays {
            Text(t("Hi! I'm your StockBook assistant."), style = SbType.Body, color = Ink, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(Space.Xs))
            Text(t("Ask me about sales, stock, who owes you money, or your cash."), style = SbType.Body, color = Ink)
            Spacer(Modifier.height(Space.Xs))
            Text(
                t("Tap a question below, or type your own in English, Hindi or your own language."),
                style = SbType.BodySmall,
                color = TextMuted,
            )
        }
        if (starters.isNotEmpty()) {
            UnderBubble { Suggestions(starters, onSuggest) }
        }
    }
}

/** The owner's question, on the right. */
@Composable
internal fun UserBubble(text: String) {
    val said = t("You asked: {0}", text)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Spacer(Modifier.width(if (bigText()) Space.S else Space.Huge))
        Surface(
            color = BrandSoft,
            shape = USER_SHAPE,
            // Read out once, as "You asked: …", not the label and then the text again.
            modifier = Modifier.weight(1f, fill = false).clearAndSetSemantics { contentDescription = said },
        ) {
            Text(text, Modifier.padding(horizontal = Space.M, vertical = Space.S), style = SbType.Body, color = Ink)
        }
    }
}

/** While the answer is worked out (most take a few milliseconds; a big shop's list a little longer). */
@Composable
internal fun PendingBubble() {
    AssistantSays(live = false) {
        Text(t("Looking it up…"), style = SbType.Body, color = TextMuted)
    }
}

/**
 * The assistant's reply: its sentence, the dates, the figure and the list, read out together by TalkBack (the
 * newest as it arrives, when [live]); then the buttons, the names to pick and the questions to tap, each on its own.
 */
@Composable
internal fun ReplyBubble(
    reply: Reply,
    live: Boolean,
    showRetry: Boolean,
    onAction: (AssistantAction) -> Unit,
    onPick: (Choice) -> Unit,
    onSuggest: (AssistantIntent) -> Unit,
    onRetry: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        AssistantSays(live) { ReplyText(reply) }
        val anything = reply.actions.isNotEmpty() || reply.choices.isNotEmpty() || reply.suggestions.isNotEmpty()
        if (anything || showRetry) {
            UnderBubble {
                if (reply.actions.isNotEmpty()) Actions(reply.actions, onAction)
                if (reply.choices.isNotEmpty()) Choices(reply.choices, onPick)
                if (reply.suggestions.isNotEmpty()) Suggestions(reply.suggestions, onSuggest)
                if (showRetry) {
                    TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = TOUCH)) {
                        Text(t("Not what I meant"), color = TextMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplyText(reply: Reply) {
    Text(reply.sentence, style = SbType.Body, color = Ink)
    reply.detail?.let { Text(it, style = SbType.BodySmall, color = TextMuted) }
    reply.figure?.let {
        Spacer(Modifier.height(Space.Xs))
        // Already said in the sentence: not read out twice. It wraps rather than being cut off in large text.
        Text(
            it,
            Modifier.clearAndSetSemantics {},
            style = if (bigText()) SbType.H2 else SbType.Title,
            color = colourOf(reply.tone),
            fontWeight = FontWeight.Bold,
        )
    }
    if (reply.rows.isNotEmpty()) {
        Spacer(Modifier.height(Space.Xs))
        reply.rows.forEach { ReplyLine(it) }
    }
    reply.more?.let { Text(it, style = SbType.BodySmall, color = TextMuted) }
}

/**
 * A list line: the name (with its note under it) on the left, the figure on the right; long names wrap. In large
 * text the figure goes under the name, so neither is squeezed into a sliver.
 */
@Composable
private fun ReplyLine(row: ReplyRow) {
    if (bigText()) {
        Column(Modifier.fillMaxWidth().padding(vertical = Space.Xs)) {
            Text(row.label, style = SbType.Body, color = Ink)
            row.note?.let { Text(it, style = SbType.BodySmall, color = TextMuted) }
            Text(row.value, style = SbType.Body, color = Ink, fontWeight = FontWeight.Medium)
        }
        return
    }
    Row(Modifier.fillMaxWidth().padding(vertical = Space.Xs), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(row.label, style = SbType.Body, color = Ink)
            row.note?.let { Text(it, style = SbType.BodySmall, color = TextMuted) }
        }
        Spacer(Modifier.width(Space.S))
        Text(row.value, style = SbType.Body, color = Ink, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Actions(actions: List<ReplyAction>, onAction: (AssistantAction) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.S),
        verticalArrangement = Arrangement.spacedBy(Space.Xs),
    ) {
        actions.forEach { a ->
            val modifier = Modifier.heightIn(min = TOUCH)
            if (a.primary) {
                Button(
                    onClick = { onAction(a.action) },
                    modifier = modifier,
                    shape = Corners.Small,
                    colors = ButtonDefaults.buttonColors(containerColor = Brand),
                ) { Text(a.label) }
            } else {
                OutlinedButton(onClick = { onAction(a.action) }, modifier = modifier, shape = Corners.Small) {
                    Text(a.label, color = Brand)
                }
            }
        }
    }
}

/** "Which one?": each party or item a tap. */
@Composable
private fun Choices(choices: List<Choice>, onPick: (Choice) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.S),
        verticalArrangement = Arrangement.spacedBy(Space.Xs),
    ) {
        choices.forEach { c ->
            AssistChip(onClick = { onPick(c) }, label = { Text(c.label) }, modifier = Modifier.heightIn(min = TOUCH))
        }
    }
}

/** Questions to tap, worded as the owner would ask them. */
@Composable
private fun Suggestions(intents: List<AssistantIntent>, onSuggest: (AssistantIntent) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.S),
        verticalArrangement = Arrangement.spacedBy(Space.Xs),
    ) {
        intents.forEach { i ->
            AssistChip(
                onClick = { onSuggest(i) },
                label = { Text(askLabel(i)) },
                modifier = Modifier.heightIn(min = TOUCH),
            )
        }
    }
}

/**
 * A bubble on the left with the assistant's mark, read out as "StockBook says: …" in one piece; a [live] one is
 * read out as soon as it appears.
 */
@Composable
private fun AssistantSays(live: Boolean = false, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            if (live) liveRegion = LiveRegionMode.Polite
        },
        verticalAlignment = Alignment.Top,
    ) {
        AssistantMark()
        Spacer(Modifier.width(Space.S))
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = REPLY_SHAPE,
            border = BorderStroke(1.dp, Hairline),
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Column(Modifier.padding(horizontal = Space.M, vertical = Space.S)) { content() }
        }
        Spacer(Modifier.width(if (bigText()) Space.S else Space.Xxl))
    }
}

/** Buttons and chips under a reply, lined up with its bubble. */
@Composable
private fun UnderBubble(content: @Composable () -> Unit) {
    Column(Modifier.padding(start = MARK + Space.S, top = Space.Xs)) { content() }
}

@Composable
private fun AssistantMark() {
    val says = t("StockBook says:")
    Box(
        Modifier.size(MARK).clip(CircleShape).background(BrandSoft).semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.AutoAwesome, null, tint = Brand, modifier = Modifier.size(MARK_ICON))
    }
}

/** Large text (font size 130% and up): the bubbles give up their side gaps and figures go under names. */
@Composable
private fun bigText() = LocalDensity.current.fontScale >= BIG_TEXT

private fun colourOf(tone: FigureTone) = when (tone) {
    FigureTone.GOOD -> InGreen
    FigureTone.BAD -> OutRed
    FigureTone.NEUTRAL -> Ink
}

private val MARK = 32.dp
private val MARK_ICON = 18.dp
private val TOUCH = 48.dp
private const val BIG_TEXT = 1.3f
private val USER_SHAPE = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)
private val REPLY_SHAPE = RoundedCornerShape(4.dp, 16.dp, 16.dp, 16.dp)
