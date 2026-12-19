package com.stockbook.app.ui.assistant

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stockbook.app.Routes
import com.stockbook.app.data.assistant.AssistantIndex
import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.HelpAsks
import com.stockbook.app.data.assistant.HelpSearch
import com.stockbook.app.data.assistant.IntentParser
import com.stockbook.app.data.assistant.LedgerLanguage
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.ReportQuestion
import com.stockbook.app.data.assistant.ShopConversation
import com.stockbook.app.data.assistant.SmallTalk
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.data.ledger.ShopQueries
import com.stockbook.app.data.ledger.onShopSnapshot
import com.stockbook.app.data.rules.AccessPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Ask StockBook" (docs/ASSISTANT.md): a chat. A question shows at once; it is read and answered off the main thread,
 * on the shop as it is when asked, in the order asked. Nothing runs per letter typed. Oldest first, as a chat reads.
 * A command never opens a screen by itself: its reply has the button, so a question taken wrongly opens nothing.
 */
class AssistantViewModel(private val shop: ShopQueries, policy: () -> AccessPolicy) : ViewModel() {
    /** One question and its answer, null while it is worked out; [id] keys its two bubbles in the list. */
    data class Exchange(val id: Int, val question: String, val answer: AssistantAnswer?)

    var exchanges by mutableStateOf<List<Exchange>>(emptyList())
        private set

    private val answerer = AssistantAnswerer(shop, policy)
    private val help by lazy { HelpSearch() }
    private var index: Built? = null
    private var next = 0
    private var asking: Job? = null

    /** The names index for one store as its data was: built again only when either changes. */
    private class Built(val revision: Int, val storeId: String, val index: AssistantIndex)

    init {
        // Built once while the owner types, so the first answer is as quick as the next ones.
        // The names and the help are made ready while the owner types; a failure only costs the head start.
        viewModelScope.launch {
            runCatching { onShopSnapshot { indexNow() } }
            runCatching { onShopSnapshot { help.find("") } }
        }
    }

    /** Reads and answers [text]; a blank question does nothing. */
    fun ask(text: String) {
        val question = text.trim().take(MAX_QUESTION)
        if (question.isEmpty()) return
        run(question) { previous -> answerOrHelp(question, previous) }
    }

    internal fun answerOrHelp(question: String, previous: AssistantAnswer? = null): AssistantAnswer {
        val followUp = followUp(question, previous)
        if (followUp != null) return followUp
        val talk = SmallTalk.of(question)
        if (talk != null) return AssistantAnswer.Chat(Understood(AssistantIntent.UNKNOWN), talk, starters())
        val guide = ShopConversation.guide(question)
        if (guide != null) return AssistantAnswer.Guide(guide)
        val request = LedgerLanguage.read(question)
        return if (request == null) shopQuestion(question) else ledgerReply(request, previous)
    }

    private fun ledgerReply(request: LedgerLanguage.Request, previous: AssistantAnswer?): AssistantAnswer {
        val prior = (previous as? AssistantAnswer.Figure)?.understood?.takeIf { it.intent in filterable }
        val period = request.period ?: if (request.inheritPeriod) priorPeriod(previous) else null
        val intent = request.measures.singleOrNull() ?: return answerer.metrics(request.measures, period)
        val u = if (request.inheritPeriod && prior != null && intent in filterable) {
            prior.copy(intent = intent, period = period)
        } else {
            Understood(intent, period = period)
        }
        return if (period == null) answerer.chooseDates(u, unsupported = false) else answerer.answer(u)
    }

    private val filterable = setOf(AssistantIntent.SALES, AssistantIntent.PURCHASES, AssistantIntent.BILL_COUNT)

    private fun priorPeriod(previous: AssistantAnswer?): PeriodWord? = when (previous) {
        is AssistantAnswer.Figure -> previous.range?.let { AssistantAnswerer.periodFor(previous.understood) }
        is AssistantAnswer.Rows -> previous.range?.let { AssistantAnswerer.periodFor(previous.understood) }
        is AssistantAnswer.Metrics -> previous.understood.period
        else -> null
    }

    private fun followUp(question: String, previous: AssistantAnswer?): AssistantAnswer? {
        val choice = when (previous) {
            is AssistantAnswer.Menu, is AssistantAnswer.Guide, is AssistantAnswer.ChooseDates,
            is AssistantAnswer.Metrics,
            -> GuideChoices.match(question, replyFor(previous).choices)

            else -> null
        }
        if (choice != null) return selected(choice)
        return when (previous) {
            is AssistantAnswer.Guide -> GuideChoices.resolve(previous.topic, question)?.let(::helpTopic)

            is AssistantAnswer.Metrics -> ShopConversation.followUp(question, AssistantIntent.UNKNOWN)?.let {
                answerer.metrics(previous.measures, it)
            }

            else -> datedFollowUp(question, previous)
        }
    }

    private fun datedFollowUp(question: String, previous: AssistantAnswer?): AssistantAnswer? {
        val dated = when (previous) {
            is AssistantAnswer.ChooseDates -> !previous.unsupported || previous.understood.notFound.isBlank()
            is AssistantAnswer.Figure -> previous.range != null
            is AssistantAnswer.Rows -> previous.understood.intent == AssistantIntent.BEST_SELLERS
            else -> false
        }
        if (dated && previous != null) {
            val u = previous.understood
            val period = ShopConversation.followUp(question, u.intent)
            if (period != null) return answerer.answer(u.copy(period = period))
        }
        return null
    }

    private fun shopQuestion(question: String): AssistantAnswer {
        val parsed = IntentParser.parse(HelpAsks.subject(question), indexNow())
        val u = if (ReportQuestion.byRevenue(question)) {
            Understood(AssistantIntent.BEST_SELLERS, period = parsed.period)
        } else {
            parsed
        }
        val found = helpFor(question, u.intent)
        val clarification = ReportQuestion.clarify(question)
        return when {
            found != null -> answerer.help(u, found.topic)
            ReportQuestion.needsDates(question, u) -> answerer.chooseDates(u, unsupported = true)
            clarification != null -> answerer.answer(clarification)
            ReportQuestion.asksForTotal(question, u) -> answerer.chooseDates(u, unsupported = false)
            else -> answerer.answer(u)
        }
    }

    private fun helpTopic(topic: String) = answerer.help(Understood(AssistantIntent.UNKNOWN), topic)

    internal fun pick(choice: Choice) = run(choice.label) { selected(choice) }

    private fun selected(choice: Choice): AssistantAnswer = when {
        choice.section != null -> AssistantAnswer.Menu(choice.section)
        choice.topic != null -> helpTopic(choice.topic)
        choice.measures.isNotEmpty() -> answerer.metrics(choice.measures, choice.understood.period)
        else -> answerer.answer(choice.understood)
    }

    private fun helpFor(question: String, intent: AssistantIntent): HelpSearch.Found? {
        if (HelpAsks.isHowTo(question) || intent == AssistantIntent.UNKNOWN) return help.find(question)
        if (!HelpAsks.isTaskRequest(question)) return null
        // Direct commands can carry a party and payment amount. Keep their existing prefilled action.
        return help.find(question)?.takeUnless { it.topic == directTopics[intent] }
    }

    /** Answers [u] as it is: a suggestion tapped, or the party or item picked from "Which one?". */
    fun answer(question: String, u: Understood) = run(question) { answerer.answer(u) }

    /** What to offer before the first question: what owners ask most, of what this role may ask. */
    fun starters(): List<AssistantIntent> =
        (answerer.answer(Understood(AssistantIntent.UNKNOWN)) as? AssistantAnswer.NotUnderstood)?.suggestions.orEmpty()

    @Suppress("TooGenericExceptionCaught") // Any failure in one answer must leave the chat (and the app) working.
    private fun run(question: String, work: (AssistantAnswer?) -> AssistantAnswer) {
        val id = next++
        exchanges = ChatLog.trimmed(exchanges + Exchange(id, question, null))
        val before = asking
        asking = viewModelScope.launch {
            // Answered in the order asked: a second question waits for the first instead of dropping it.
            before?.join()
            val answer = try {
                val previous = exchanges.lastOrNull { it.id < id }?.answer
                onShopSnapshot { work(previous) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Never a crash, never "Looking it up…" for ever: a question that fails is answered as not understood.
                Log.w(TAG, "Assistant answer failed", e)
                AssistantAnswer.NotUnderstood(Understood(AssistantIntent.UNKNOWN), emptyList())
            }
            exchanges = ChatLog.resolve(exchanges, id, answer)
        }
    }

    @Synchronized
    private fun indexNow(): AssistantIndex {
        val built = index
        if (built != null && built.revision == shop.dataRevision && built.storeId == shop.storeId) return built.index
        val made = AssistantIndex(shop.parties, shop.storeItems())
        index = Built(shop.dataRevision, shop.storeId, made)
        return made
    }

    private companion object {
        /** Longer is pasted text, not a question. */
        const val MAX_QUESTION = 200
        const val TAG = "StockBookAssistant"
        val directTopics = mapOf(
            AssistantIntent.NEW_SALE to "make_sale_bill",
            AssistantIntent.RECEIVE_PAYMENT to "receive_payment",
        )
    }
}

/** The chat's list, kept apart from the ViewModel so it can be tested on its own. */
internal object ChatLog {
    /** Questions kept: the oldest go first; one still being answered always stays. */
    const val MAX = 20

    fun trimmed(list: List<AssistantViewModel.Exchange>): List<AssistantViewModel.Exchange> {
        var extra = list.size - MAX
        if (extra <= 0) return list
        return list.filter { ex -> !(extra > 0 && ex.answer != null).also { if (it) extra-- } }
    }

    /** [list] with question [id] answered; a question trimmed away meanwhile is left out. */
    fun resolve(
        list: List<AssistantViewModel.Exchange>,
        id: Int,
        answer: AssistantAnswer,
    ): List<AssistantViewModel.Exchange> = trimmed(list.map { if (it.id == id) it.copy(answer = answer) else it })

    /** The list position of the newest question's bubble: the greeting is first, then a question and its reply. */
    fun newestQuestionIndex(list: List<AssistantViewModel.Exchange>): Int =
        if (list.isEmpty()) 0 else 1 + 2 * list.lastIndex

    /** Whether "Not what I meant" goes under [ex]: only the newest reply, and only one that answered something. */
    fun showRetry(ex: AssistantViewModel.Exchange, reply: Reply, list: List<AssistantViewModel.Exchange>): Boolean =
        ex.answer != null && reply.canRetry && ex.id == list.lastOrNull()?.id
}

/** Where each answer's button goes: the app's own screens, already filled in. Nothing is saved on the way. */
internal object AssistantActions {
    fun route(a: AssistantAction): String = when (a) {
        is AssistantAction.Report -> Routes.report(a.key, a.range)
        is AssistantAction.OpenParty -> Routes.partyDetail(a.partyId)
        is AssistantAction.OpenItem -> Routes.itemDetail(a.itemId)
        is AssistantAction.NewEntry -> Routes.entryEdit(type = a.type.name, party = a.partyId.orEmpty())
        is AssistantAction.OpenRoute -> a.route
    }
}
