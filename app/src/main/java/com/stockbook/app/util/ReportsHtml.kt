package com.stockbook.app.util

import com.stockbook.app.data.ledger.ShopQueries

/**
 * F13 "reports on a computer": every report for one period in a single web page the accountant opens on a laptop.
 * It is one self-contained file: no server, no internet, no program to install, and no script, so nothing in it can
 * be changed or sent anywhere. The numbers come from the same report code as the screens, PDFs and Excel files.
 */
object ReportsHtml {
    /**
     * The page for [range] (named [rangeLabel]), made at [madeAt]. Reports that are a picture of today (stock,
     * balances) say so, because they don't follow the period. Text goes through the app's language like the PDFs;
     * the CA screen makes it in English.
     */
    fun build(shop: ShopQueries, range: LongRange, rangeLabel: String, madeAt: Long): String {
        val kinds = REPORT_GROUPS.flatMap { g -> REPORT_KINDS.filter { it.group == g && it.shownFor(shop) } }
        val s = shop.settings
        val name = s.businessName.ifBlank { t("My business") }
        val details = listOf(
            s.address,
            listOf(s.city, s.state, s.pincode).filter { it.isNotBlank() }.joinToString(", "),
            s.gstin.takeIf { it.isNotBlank() }?.let { "GSTIN: $it" }.orEmpty(),
        ).filter { it.isNotBlank() }.joinToString(" · ")
        val sb = StringBuilder("<!DOCTYPE html>\n")
        sb.append("<html lang=\"").append(htmlLang()).append("\">\n<head>\n<meta charset=\"utf-8\">\n")
            .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
            // Nothing from the internet and no scripts, even if a name typed in the app looks like code.
            .append("<meta http-equiv=\"Content-Security-Policy\" content=\"").append(POLICY).append("\">\n")
        sb.tag("title", "$name · ${t("Reports")} · $rangeLabel")
        sb.append("<style>").append(CSS).append("</style>\n</head>\n<body>\n<header id=\"top\">\n")
        sb.tag("h1", name)
        if (details.isNotBlank()) sb.tag("p", details)
        sb.tag("p", t("Reports for {0}", rangeLabel), "class=\"period\"")
        sb.tag("p", t("Made by Stock Book on {0}. Read only: change entries in the app.", madeAt.dateTimeStr()), MUTED)
        sb.append("</header>\n<nav>\n")
        sb.tag("h2", t("Contents"))
        kinds.groupBy { it.group }.forEach { (g, inGroup) ->
            sb.tag("h3", t(g))
            sb.append("<ul>\n")
            inGroup.forEach { k ->
                sb.append("<li><a href=\"#").append(k.key).append("\">").append(esc(t(k.title))).append("</a> ")
                sb.tag("span", t(k.description), MUTED)
                sb.append("</li>\n")
            }
            sb.append("</ul>\n")
        }
        sb.append("</nav>\n")
        kinds.forEach { k -> section(sb, k, buildReport(shop, k.key, range, rangeLabel), madeAt) }
        sb.append("</body>\n</html>\n")
        return sb.toString()
    }

    private fun section(sb: StringBuilder, k: ReportKind, r: Report, madeAt: Long) {
        sb.append("<section id=\"").append(k.key).append("\">\n")
        sb.tag("h2", t(r.title))
        val asOn = if (k.usesPeriod) "" else " · " + t("As on {0}", madeAt.dateStr())
        sb.tag("p", tLine(r.subtitle) + asOn, MUTED)
        if (r.rows.isEmpty()) {
            sb.tag("p", t("No data for this period"))
        } else {
            sb.append("<div class=\"scroll\"><table>\n<thead><tr>")
            r.headers.forEachIndexed { i, h -> cell(sb, "th", t(h), i >= r.rightFrom) }
            sb.append("</tr></thead>\n<tbody>\n")
            r.rows.forEachIndexed { n, row ->
                sb.append(if (n in r.strong) "<tr class=\"strong\">" else "<tr>")
                row.forEachIndexed { i, c -> cell(sb, "td", tLine(c), i >= r.rightFrom) }
                sb.append("</tr>\n")
            }
            sb.append("</tbody>\n")
            r.footer?.let { f ->
                sb.append("<tfoot><tr>")
                f.forEachIndexed { i, c -> cell(sb, "td", tLine(c), i >= r.rightFrom) }
                sb.append("</tr></tfoot>\n")
            }
            sb.append("</table></div>\n")
        }
        sb.append("<p class=\"back\"><a href=\"#top\">").append(esc(t("Back to contents"))).append("</a></p>\n")
        sb.append("</section>\n")
    }

    private fun cell(sb: StringBuilder, tag: String, text: String, number: Boolean) {
        sb.append('<').append(tag).append(if (number) " class=\"num\">" else ">")
        sb.append(esc(text)).append("</").append(tag).append('>')
    }

    /** `<name attrs>text</name>` on its own line, the text escaped. */
    private fun StringBuilder.tag(name: String, text: String, attrs: String = "") {
        append('<').append(name)
        if (attrs.isNotEmpty()) append(' ').append(attrs)
        append('>').append(esc(text)).append("</").append(name).append(">\n")
    }

    private const val MUTED = "class=\"muted\""
    private const val POLICY = "default-src 'none'; style-src 'unsafe-inline'"

    /** The page's language for the browser (fonts, reading aloud): the one the text is in. */
    private fun htmlLang(): String = shownLanguage().ifBlank { "en" }

    /** Text as text: a name like `<b>` or `Tom & Co` shows as typed and is never read as part of the page. */
    fun esc(s: String): String = buildString(s.length) {
        s.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    private const val CSS = """
body{font-family:system-ui,-apple-system,"Segoe UI",Roboto,"Noto Sans",sans-serif;color:#1f2937;margin:0 auto;
max-width:1100px;padding:24px;line-height:1.45;font-variant-numeric:tabular-nums}
h1{margin:0 0 4px;font-size:26px}h2{font-size:20px;margin:0 0 4px}h3{font-size:15px;margin:16px 0 4px;color:#374151}
.muted{color:#6b7280;font-size:13px}.period{font-size:17px;font-weight:600;margin:12px 0 2px}
header,nav,section{background:#fff;border:1px solid #e5e7eb;border-radius:16px;padding:16px 20px;margin-bottom:16px}
body{background:#f3f4f6}nav ul{margin:0;padding-left:20px}nav li{margin:3px 0}a{color:#1d4ed8}
.scroll{overflow-x:auto}table{border-collapse:collapse;width:100%;font-size:14px;margin-top:8px}
th,td{border-bottom:1px solid #e5e7eb;padding:6px 8px;text-align:left;vertical-align:top}
th{background:#f3f4f6;font-weight:600}.num{text-align:right;white-space:nowrap}
tr.strong td,tfoot td{font-weight:700;background:#f9fafb}.back{margin:10px 0 0;font-size:13px}
@media print{body{background:#fff;padding:0}header,nav,section{border:none;padding:0}
section{break-before:page}.back,nav{display:none}a{color:inherit;text-decoration:none}}
"""
}
