package com.stockbook.app.data.assistant

import com.stockbook.app.data.Item
import com.stockbook.app.data.Paise
import com.stockbook.app.data.Party

/**
 * "Ask StockBook" (docs/ASSISTANT.md): what the owner can ask. The assistant only works out which question was asked;
 * every figure in an answer comes from the app's own reports, never from here.
 */
enum class AssistantIntent {
    /** Sales in a period ("aaj kitna becha"). */
    SALES,

    /** How many bills in a period ("aaj kitne bill bane"). */
    BILL_COUNT,

    /** Customers who owe the shop money ("kaun udhaar rakha hai"). */
    WHO_OWES_ME,

    /** One party's balance ("Ramesh ka kitna baki hai"). */
    PARTY_BALANCE,

    /** Items running low ("kaunsa maal khatam ho raha hai"). */
    LOW_STOCK,

    /** One item's stock ("rice ka stock"). */
    ITEM_STOCK,

    /** Cash in hand ("galle mein kitna cash hai"). */
    CASH,

    /** Bank balance. */
    BANK,

    /** Profit in a period. */
    PROFIT,

    /** Expenses in a period. */
    EXPENSES,

    /** Purchases in a period. */
    PURCHASES,

    /** What to order again ("kya mangana hai"). */
    REORDER,

    /** Batches about to expire. */
    EXPIRING,

    /** Bills past their due date. */
    OVERDUE,

    /** Suppliers the shop owes ("kisko paise dene hain"). */
    WHOM_I_OWE,

    /** Open a new sale, for a party when one is named ("Ramesh ka bill banao"). Never saves by itself. */
    NEW_SALE,

    /** Open "payment in", for a party when one is named ("Ramesh se payment aaya"). Never saves by itself. */
    RECEIVE_PAYMENT,

    /** Only a party's name was typed: open its page. */
    OPEN_PARTY,

    /** Only an item's name was typed: open its page. */
    OPEN_ITEM,

    /** Best-selling items in a period. */
    BEST_SELLERS,

    /** What the stock is worth. */
    STOCK_VALUE,

    /** Not understood: the app says so and offers questions it can answer. */
    UNKNOWN,
}

/**
 * The period a question names. The app turns it into dates (its own `Period`); LAST_WEEK and LAST_YEAR have no
 * `Period` of their own and become a custom range there.
 */
enum class PeriodWord { TODAY, YESTERDAY, THIS_WEEK, LAST_WEEK, THIS_MONTH, LAST_MONTH, THIS_YEAR, LAST_YEAR, ALL }

/**
 * What a question was understood to be.
 *
 * - [parties] / [items]: the names found, best first. More than one means the owner is asked which ("Which Ramesh?").
 * - [notFound]: words that looked like a name but matched no party or item ("I couldn't find 'Ramsh'").
 * - [alternatives]: other questions that fitted almost as well; [sure] is false when there are any, so the app
 *   checks with the owner instead of answering.
 */
data class Understood(
    val intent: AssistantIntent,
    val period: PeriodWord? = null,
    val amount: Paise? = null,
    val days: Int? = null,
    val parties: List<Party> = emptyList(),
    val items: List<Item> = emptyList(),
    val notFound: String = "",
    val alternatives: List<AssistantIntent> = emptyList(),
) {
    val sure: Boolean get() = intent != AssistantIntent.UNKNOWN && alternatives.isEmpty()
}
