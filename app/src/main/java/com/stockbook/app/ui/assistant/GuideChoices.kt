// Keep each translated sentence intact for the phrase scanner.
@file:Suppress("ktlint:standard:max-line-length")

package com.stockbook.app.ui.assistant

import com.stockbook.app.data.assistant.AssistantIntent
import com.stockbook.app.data.assistant.GuideTopic
import com.stockbook.app.data.assistant.PeriodWord
import com.stockbook.app.data.assistant.Understood
import com.stockbook.app.util.t

/** Guide chips request instructions. A screen link is built only after checking the current role. */
internal object GuideChoices {
    private val unknown = Understood(AssistantIntent.UNKNOWN)

    private fun article(label: String, topic: String) = Choice(label, unknown, topic)

    private fun options() = listOf(
        article(t("Sale"), "make_sale_bill"),
        article(t("Purchase"), "make_purchase"),
        article(t("Add item"), "add_item"),
        article(t("Stock summary"), "stock_value_report"),
        article(t("Payment In"), "receive_payment"),
        article(t("Reports"), "sales_reports"),
        article(t("Bill Settings"), "bill_settings"),
        article(t("Data backup"), "backup_overview"),
        HelpDirectory.link(t("More")),
    )

    private fun money() = listOf(
        article(t("Payment In"), "receive_payment"),
        article(t("Set starting amount"), "bank_accounts"),
        article(t("Cash / bank transfer"), "bank_accounts"),
        article(t("Other income"), "other_income"),
    )

    private fun articles(topic: GuideTopic): List<Choice> = when (topic) {
        GuideTopic.MONEY -> money()
        GuideTopic.OPTIONS, GuideTopic.CAPABILITIES -> options()
        GuideTopic.DAILY_USE -> listOf(article(t("Day book"), "day_book"), article(t("Data backup"), "backup_overview"))
        else -> emptyList()
    }

    fun match(text: String, choices: List<Choice>): Choice? {
        val short = text.trim().trimEnd('?', '.', '!').lowercase().removeSuffix(" please")
        val ordinal = short.removePrefix("the ").removePrefix("option ").removeSuffix(" one")
        val index = when (ordinal) {
            "first", "one" -> 0
            "second", "two" -> 1
            "third", "three" -> 2
            "fourth", "four" -> 3
            "last" -> choices.lastIndex
            else -> ordinal.toIntOrNull()?.minus(1)
        }
        if (index != null) return choices.getOrNull(index)
        return choices.singleOrNull { it.label.trimEnd('?', '.', '!').lowercase() == short }
    }

    fun resolve(topic: GuideTopic, text: String): String? {
        val short = text.trim().trimEnd('?', '.', '!').lowercase()
        val choices = articles(topic)
        choices.firstOrNull { it.label.lowercase() == short }?.let { return it.topic }
        if (topic != GuideTopic.MONEY) return null
        return when (short) {
            "customer", "customer paid", "customer payment", "from a customer", "payment" -> "receive_payment"
            "opening balance", "starting balance", "transfer", "bank transfer", "cash deposit" -> "bank_accounts"
            "income", "other income" -> "other_income"
            else -> null
        }
    }

    fun periods(a: AssistantAnswer.ChooseDates): Reply {
        val question = if (a.unsupported) {
            t("Please ask for one period, such as last month. For exact dates, choose a custom range in Reports.")
        } else {
            t("Do you mean the whole period or just this month?")
        }
        return Reply(
            question,
            choices = if (a.unsupported && a.understood.notFound.isNotBlank()) {
                emptyList()
            } else {
                listOf(
                    Choice(t("All time"), a.understood.copy(period = PeriodWord.ALL)),
                    Choice(t("This month"), a.understood.copy(period = PeriodWord.THIS_MONTH)),
                    Choice(t("Last month"), a.understood.copy(period = PeriodWord.LAST_MONTH)),
                )
            },
            canRetry = false,
        )
    }

    fun scope() = t("I can help with StockBook and your shop. Ask about a feature, a bill or a report.")

    fun reply(topic: GuideTopic): Reply {
        val text = when (topic) {
            GuideTopic.CAPABILITIES -> t("I can check shop figures, explain settings and guide you through a bill.")
            GuideTopic.OPTIONS -> t("Sales and purchases update stock. Payments track money in and out. Choose a feature to learn more.")
            GuideTopic.UPDATES -> t("I have no confirmed date for the next update. Check the app store for releases.")
            GuideTopic.DAILY_USE -> t("Yes. You can record daily sales, purchases and payments offline.")
            GuideTopic.MONEY -> t("What kind of money are you adding? Choose how it came into the shop.")
            GuideTopic.SAFETY -> checkNotNull(HelpTopics.answer("data_safety"))
            GuideTopic.OFF_TOPIC -> scope()
        }
        return Reply(text, choices = articles(topic), canRetry = false)
    }
}
