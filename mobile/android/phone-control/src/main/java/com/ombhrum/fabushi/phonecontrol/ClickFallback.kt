package com.ombhrum.fabushi.phonecontrol

import java.util.Locale
import kotlin.math.hypot

/**
 * Pure-logic guard and target picker for coordinate-to-node click fallback.
 *
 * Prevents a second-channel fallback click from accidentally double-firing irreversible outward
 * actions (payments, sends, deletes, submissions, confirmations) or toggling stateful controls.
 */
object ClickFallback {
    const val MAX_AREA_SHARE = 0.35
    const val MAX_HEIGHT_SHARE = 0.50
    private const val MAX_BUTTON_LABEL_LEN = 24

    private const val TRADITIONAL =
        "個買優餘內減刪動單歷發臺後塊復寶實對崗應錄總報機點現碼確簡紅約細結繳職聯獲計訂認記論設證評該說請賬貨購費賞車轉輸運進遞錢銀銷鍵預額驗帳説傳尋儲註覆佈繫"
    private const val SIMPLIFIED =
        "个买优余内减删动单历发台后块复宝实对岗应录总报机点现码确简红约细结缴职联获计订认记论设证评该说请账货购费赏车转输运进递钱银销键预额验账说传寻储注复布系"
    private val TRAD_TO_SIMP: Map<Char, Char> = TRADITIONAL.zip(SIMPLIFIED).toMap()

    private val IRREVERSIBLE_CJK = setOf(
        "支付", "付款", "结账", "结算", "立即购买", "确认支付", "转账", "汇款", "发红包",
        "下单", "提交订单", "发送", "发布", "发表", "删除", "彻底删除", "清空", "卸载",
        "注销", "退出登录", "恢复出厂", "呼叫", "拨打", "授权", "同意并继续",
    )

    private val IRREVERSIBLE_EN = setOf(
        "pay", "payment", "checkout", "purchase", "buy", "transfer", "send", "submit",
        "publish", "post", "delete", "remove", "erase", "wipe", "uninstall", "revoke",
        "authorize", "placeorder", "confirmorder", "confirmpayment", "factoryreset",
    )

    private val CONFIRM_WORDS = setOf(
        "确认", "确定", "完成", "好", "好的", "允许", "同意",
        "ok", "okay", "confirm", "done", "yes", "allow", "agree",
    )

    private val OUTWARD_ID_WORDS = setOf(
        "send", "submit", "pay", "payment", "checkout", "order",
        "delete", "remove", "confirm", "post", "publish", "reply", "transfer",
    )

    private val STATEFUL_CJK = setOf("关注", "订阅", "收藏", "点赞", "喜欢", "静音", "接听", "拨打", "挂断")
    private val STATEFUL_EN = setOf(
        "follow", "following", "unfollow", "like", "liked", "favorite", "favourite",
        "subscribe", "subscribed", "mute", "muted",
    )

    private val ID_SPLIT = Regex("(?=[A-Z])|[/_\\-.:]+")
    private val WORD_SPLIT = Regex("[^a-z0-9]+")

    data class Candidate<T>(
        val item: T,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val label: String? = null,
        val resourceId: String? = null,
        val scrollable: Boolean = false,
        val webView: Boolean = false,
    ) {
        val width: Int get() = (right - left).coerceAtLeast(0)
        val height: Int get() = (bottom - top).coerceAtLeast(0)
        val area: Long get() = width.toLong() * height
        val centerX: Int get() = (left + right) / 2
        val centerY: Int get() = (top + bottom) / 2
        fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
    }

    fun foldTraditionalChinese(text: String): String {
        if (text.none { it in TRAD_TO_SIMP }) return text
        return String(CharArray(text.length) { TRAD_TO_SIMP[text[it]] ?: text[it] })
    }

    /** Returns true if [label] or [resourceId] suggests an irreversible, outward, or stateful action. */
    fun mayBeOutward(label: String?, resourceId: String?, clickable: Boolean = true): Boolean {
        val trimmed = label?.trim().orEmpty()
        val short = trimmed.isNotEmpty() && trimmed.length <= MAX_BUTTON_LABEL_LEN
        if (short || (clickable && trimmed.isNotEmpty())) {
            val folded = foldTraditionalChinese(trimmed)
            val compact = folded.filterNot(Char::isWhitespace).lowercase(Locale.ROOT)
            if (IRREVERSIBLE_CJK.any { it in compact }) return true
            val enWords = folded.lowercase(Locale.ROOT).split(WORD_SPLIT).filter { it.isNotEmpty() }
            if (enWords.any { it in IRREVERSIBLE_EN }) return true
            val compactEn = enWords.joinToString("")
            if (IRREVERSIBLE_EN.any { it.length >= 6 && compactEn == it }) return true
        }
        if (short) {
            val norm = foldTraditionalChinese(trimmed)
                .filterNot(Char::isWhitespace)
                .lowercase(Locale.ROOT)
                .trimEnd { !it.isLetterOrDigit() }
            if (norm in CONFIRM_WORDS) return true
            if (STATEFUL_CJK.any { it in norm } || norm in STATEFUL_EN) return true
        }
        if (!resourceId.isNullOrBlank()) {
            val tail = resourceId.substringAfterLast('/')
            val words = tail.split(ID_SPLIT).map { it.lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            if (words.any { it in OUTWARD_ID_WORDS || it in STATEFUL_EN }) return true
        }
        return false
    }

    /** Picks the smallest non-scrollable, non-WebView, non-outward candidate containing ([x], [y]). */
    fun <T> pickTarget(
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        candidates: Iterable<Candidate<T>>,
    ): T? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val maxArea = (screenWidth.toLong() * screenHeight * MAX_AREA_SHARE).toLong()
        val maxHeight = (screenHeight * MAX_HEIGHT_SHARE).toInt()
        return candidates
            .filter { c ->
                !c.scrollable && !c.webView &&
                    c.width > 0 && c.height in 1..maxHeight &&
                    c.area in 1..maxArea &&
                    c.contains(x, y) &&
                    !mayBeOutward(c.label, c.resourceId)
            }
            .minWithOrNull(
                compareBy<Candidate<T>> { it.area }
                    .thenBy { hypot((it.centerX - x).toDouble(), (it.centerY - y).toDouble()) },
            )?.item
    }
}
