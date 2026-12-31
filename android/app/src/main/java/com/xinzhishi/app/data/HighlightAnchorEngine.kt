package com.xinzhishi.app.data

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Random

/**
 * 阅读页四色荧光笔枚举（v3.3.0 定稿，不含淡紫）。
 * 颜色值同时服务于原生 Compose 色点、WebView CSS 与 WCAG 对比度契约测试。
 */
enum class HighlightColor(
    val key: String,
    val label: String,
    val lightCss: String,
    val darkCss: String,
    val lightDotArgb: Long,
    val darkDotArgb: Long,
) {
    YELLOW(
        "yellow", "暖黄",
        "rgba(250, 204, 21, 0.34)", "rgba(240, 180, 41, 0.26)",
        0xFF925200, 0xFFF0B429,
    ),
    GREEN(
        "green", "青绿",
        "rgba(11, 150, 130, 0.22)", "rgba(63, 217, 198, 0.22)",
        0xFF0B5F57, 0xFF3FD9C6,
    ),
    BLUE(
        "blue", "天蓝",
        "rgba(31, 115, 208, 0.20)", "rgba(124, 196, 255, 0.22)",
        0xFF1F5FA8, 0xFF7CC4FF,
    ),
    PINK(
        "pink", "柔粉",
        "rgba(225, 75, 100, 0.20)", "rgba(255, 123, 138, 0.24)",
        0xFFB3264E, 0xFFFF8A9B,
    ),
    ;

    companion object {
        val DEFAULT: HighlightColor = YELLOW
        val KEYS: Set<String> = entries.map { it.key }.toSet()

        fun fromKey(raw: String?): HighlightColor? =
            entries.firstOrNull { it.key == raw?.trim()?.lowercase() }

        fun fromKeyOrYellow(raw: String?): HighlightColor = fromKey(raw) ?: DEFAULT
    }
}

/**
 * 规范正文 v1、UTF-16 安全边界、L1–L4 确定性锚点恢复与重叠原子分段。
 *
 * 设计红线：
 * - 恢复绝不猜测：短文本上下文不足、多处同文并列或零证据一律返回未定位；
 * - 未定位不改写 DB 锚点、不删除记录；
 * - 重叠按持久顺序（createdAt ASC, id ASC）独立记录，仅在渲染层切分为互斥原子段。
 */
object HighlightAnchorEngine {
    const val TEXT_RULE_VERSION = 1
    const val MAX_QUOTE_LENGTH = 4000
    const val MAX_NOTE_LENGTH = 4000
    const val MAX_CONTEXT_LENGTH = 32
    const val MAX_ANNOTATIONS_PER_ARTICLE = 500
    const val L3_MIN_QUOTE_LENGTH = 16
    const val L1_CONTEXT_GATE = 6
    const val SHORT_QUOTE_CONTEXT_GATE = 4
    /**
     * L2/L3 改版恢复的上下文门槛：无论摘录长短，只要正文内容哈希已变化，
     * 都必须以原前/后缀证明“还是原来那一段”，证据不足一律未定位（不得按唯一长句直通）。
     */
    const val CONTEXT_GATE = 6
    /**
     * P0-2（第三轮收紧）身份上下文判定：不再用“每侧末尾连续吻合 min(长度, 常量)”的固定门槛，
     * 而是在“当前段”（截至 \n 段落边界）内比较完整可比上下文，较短一侧必须整段吻合较长一侧的对应端。
     * 这样“甲组：同一批次样品的检测结果为：”对“乙组：同一批次样品的检测结果为：”这类
     * 仅共享“组：同一批次样品的检测结果为：”公共模板的候选会被淘汰，任何段内实质冲突直接拒绝，
     * 绝不靠抬高常量敷衍（见 evaluateContext/segmentSideConsistent）。
     */
    @Deprecated("第三轮起不再使用固定连续吻合门槛，改为当前段完整可比上下文校验")
    const val IDENTITY_CONTEXT_GATE = 12
    const val EPHEMERAL_KEY_LENGTH = 6
    const val MAX_RENDER_KEY_LIST_LENGTH = 8192

    data class CanonicalDoc(
        val normText: String,
        val contentHash: String,
        val ruleVersion: Int = TEXT_RULE_VERSION,
    )

    enum class MatchLevel { L1, L2, L3 }

    enum class UnresolvedReason(val label: String) {
        CONTENT_CHANGED("原文已变化，暂无法定位"),
        AMBIGUOUS("存在多处相同片段，为防错标未自动定位"),
        ROOT_MISSING("离线正文未加载"),
        LOAD_FAILED("页面加载失败，暂无法定位"),
    }

    sealed class AnchorResult {
        data class Resolved(val start: Int, val end: Int, val level: MatchLevel) : AnchorResult()
        data class Unresolved(val reason: UnresolvedReason) : AnchorResult()
    }

    data class ResolvedAnnotation(
        val id: Long,
        val uuid: String,
        val start: Int,
        val end: Int,
        val color: HighlightColor,
        val note: String,
        val createdAt: Long,
    ) {
        val hasNote: Boolean get() = note.isNotBlank()
    }

    data class AtomicSegment(
        val start: Int,
        val end: Int,
        val displayColor: HighlightColor,
        val hasNote: Boolean,
        val ownerIds: List<Long>,
    )

    /** 仅包含渲染必需字段，可安全下发到 WebView；不含真实 id、uuid、摘录或批注。 */
    data class RenderSegment(
        val s: Int,
        val e: Int,
        val c: String,
        val n: Int,
        val k: String,
    )

    data class ResolutionSnapshot(
        val results: Map<String, AnchorResult>,
        val located: List<ResolvedAnnotation>,
        val segments: List<AtomicSegment>,
        val unresolvedCount: Int,
    )

    /**
     * 规范正文规则 v1（Kotlin 纯文本镜像）：
     * - `\n` 视为块级/BR 虚拟分隔符（连续合并为一个）；
     * - NBSP/全角空格/制表/回车/换页折叠为单空格；删除 U+200B/U+FEFF；
     * - 保留 U+200C/U+200D 与变体选择符；
     * - 去 `\n` 两侧空格并裁剪首尾空白。
     */
    fun canonicalText(raw: String): String {
        val out = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '\n' -> {
                    if (out.isNotEmpty()) {
                        while (out.isNotEmpty() && out[out.length - 1] == ' ') {
                            out.setLength(out.length - 1)
                        }
                        if (out.isNotEmpty() && out[out.length - 1] != '\n') out.append('\n')
                    }
                }
                '\u00A0', '\u3000', ' ', '\t', '\r', '\u000C' -> {
                    if (out.isNotEmpty() && out[out.length - 1] != ' ' && out[out.length - 1] != '\n') {
                        out.append(' ')
                    }
                }
                '\u200B', '\uFEFF' -> Unit
                else -> out.append(ch)
            }
        }
        while (out.isNotEmpty() && (out[out.length - 1] == ' ' || out[out.length - 1] == '\n')) {
            out.setLength(out.length - 1)
        }
        return out.toString()
    }

    /** SHA-256 前 16 字节 → 32 位小写 hex（Kotlin 统一计算，在线/离线/夹具一致）。 */
    fun contentHash(normText: String): String {
        val hash = digestOf(normText)
        // 单段长文末字校正：只保留版本与末字前全文的摘要，不留正文、不改变持久化格式。
        if (normText.length > 2 * MAX_CONTEXT_LENGTH && '\n' !in normText) {
            val head = digestOf(normText.substring(0, normText.offsetByCodePoints(normText.length, -1)))
            synchronized(singleParagraphHeads) { singleParagraphHeads[hash] = head }
        }
        return hash
    }

    private val singleParagraphHeads = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 16
    }

    private fun digestOf(normText: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(normText.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            val v = digest[i].toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    /**
     * FNV-1a 32-bit over UTF-16 code units（与 JS ENGINE_JS 的 fnv1a 完全一致）。
     * 仅用于渲染前确认“当前 DOM 规范正文 == 本次定位所依据的正文快照”，不用于安全摘要。
     */
    fun contentFingerprint(normText: String): String {
        var h = -0x7ee3623b // 0x811c9dc5 as signed Int
        for (ch in normText) {
            h = h xor ch.code
            h *= 0x01000193
        }
        return String.format(java.util.Locale.US, "%08x", h)
    }

    fun docOf(normText: String, ruleVersion: Int = TEXT_RULE_VERSION): CanonicalDoc =
        CanonicalDoc(normText = normText, contentHash = contentHash(normText), ruleVersion = ruleVersion)

    private val HEX = "0123456789abcdef".toCharArray()

    /**
     * 把任意 UTF-16 边界对齐到不拆复合字符的安全边界：
     * 代理对、组合附加符（Mn/Mc/Me）、变体选择符、ZWJ 连接序列与肤色修饰符均整体保留。
     * expandLeft=true 用于选区/区间起点（向左扩展），false 用于终点（向右扩展）。
     */
    fun alignUtf16Boundary(text: String, pos: Int, expandLeft: Boolean): Int {
        var p = pos.coerceIn(0, text.length)
        if (isSafeBoundary(text, p)) return p
        if (expandLeft) {
            while (p > 0 && !isSafeBoundary(text, p)) p--
        } else {
            while (p < text.length && !isSafeBoundary(text, p)) p++
        }
        return p
    }

    private fun isSafeBoundary(text: String, pos: Int): Boolean {
        if (pos <= 0 || pos >= text.length) return true
        val prev = text[pos - 1]
        val cur = text[pos]
        if (Character.isHighSurrogate(prev) && Character.isLowSurrogate(cur)) return false
        if (prev == '\u200D' || cur == '\u200D') return false
        if (isExtendableCodePoint(Character.codePointAt(text, pos))) return false
        return true
    }

    private fun isExtendableCodePoint(cp: Int): Boolean {
        if (cp == 0x200D || cp == 0xFE0E || cp == 0xFE0F || cp == 0x20E3) return true
        if (cp in 0x1F3FB..0x1F3FF) return true
        return when (Character.getType(cp)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            -> true
            else -> false
        }
    }

    /** 与 captureSelection 保持一致。窗口向内对齐，保留 LF 及窗口内的邻行证据。 */
    fun extractContext(text: String, start: Int, end: Int): Pair<String, String> {
        val left = alignUtf16Boundary(text, start - MAX_CONTEXT_LENGTH, false).coerceAtMost(start)
        val right = alignUtf16Boundary(text, end + MAX_CONTEXT_LENGTH, true).coerceAtLeast(end)
        return text.substring(left, start) to text.substring(end, right)
    }

    fun resolve(annotation: ArticleAnnotation, doc: CanonicalDoc): AnchorResult =
        resolveChecked(annotation, doc, null)

    private fun resolveChecked(
        annotation: ArticleAnnotation, doc: CanonicalDoc, previous: CanonicalDoc?,
    ): AnchorResult {
        val quote = annotation.quote
        val text = doc.normText
        if (quote.isEmpty() || text.isEmpty()) return AnchorResult.Unresolved(UnresolvedReason.CONTENT_CHANGED)
        // 新旧锚点均只用同段证据评分。邻行证据只在胜出后复核归属。
        val prefix = annotation.prefix.substringAfterLast('\n')
        val suffix = annotation.suffix.substringBefore('\n')
        val s = annotation.startOffset
        val e = annotation.endOffset
        val offsetQuoteMatches = s in 0 until e && e <= text.length && text.substring(s, e) == quote
        val sameVersion = annotation.contentHash == doc.contentHash &&
            annotation.textRuleVersion == doc.ruleVersion

        // L1 同版本快速路径：同哈希同规则版本且原偏移摘录逐字一致，仍必须通过 UTF-16 安全边界复核，
        // 绝不把组合字符/肤色修饰符/ZWJ 序列/代理对切开（P1-1）。
        if (offsetQuoteMatches && sameVersion && isSafeRange(text, s, e)) {
            return AnchorResult.Resolved(s, e, MatchLevel.L1)
        }

        // P0-2：改版后联合比较精确候选（L2）与允许的空格/换行变体候选（L3），
        // 不再 L2 提前返回而忽略上下文完全吻合的 L3 变体；所有候选都做 UTF-16 安全边界复核（P1-1）。
        val hits = safeHits(text, quote)
        val (exactHits, variantHits) = hits.partition { text.startsWith(quote, it) }
        val totalHits = exactHits.size + variantHits.size
        if (totalHits == 0) return AnchorResult.Unresolved(UnresolvedReason.CONTENT_CHANGED)
        val ctxLen = prefix.length + suffix.length
        // 正文哈希已变化时，没有任何上下文证据就无法证明原段身份：长句也不例外。
        if (ctxLen <= 0) {
            // 旧版跨段整篇摘录的兼容路径：仅当旧记录完整覆盖全文、全篇只变换空格/LF。
            // 不对相邻段打分，也不允许移动、裁剪或重复候选。
            if (totalHits == 1 && variantHits.singleOrNull() == s && '\n' in quote &&
                s == annotation.prefix.length && e == s + quote.length &&
                e + annotation.suffix.length == text.length &&
                (annotation.prefix + quote + annotation.suffix).replace('\n', ' ') == text.replace('\n', ' ')
            ) return AnchorResult.Resolved(s, e, MatchLevel.L3)
            return if (totalHits > 1) AnchorResult.Unresolved(UnresolvedReason.AMBIGUOUS)
            else AnchorResult.Unresolved(UnresolvedReason.CONTENT_CHANGED)
        }
        val candidates = ArrayList<Candidate>(totalHits)
        for (h in exactHits) {
            val eval = evaluateContext(text, h, h + quote.length, prefix, suffix) ?: continue
            val level = if (h == s && offsetQuoteMatches) MatchLevel.L1 else MatchLevel.L2
            candidates.add(Candidate(h, h + quote.length, level, eval.first, eval.second))
        }
        for (h in variantHits) {
            val eval = evaluateContext(text, h, h + quote.length, prefix, suffix) ?: continue
            candidates.add(Candidate(h, h + quote.length, MatchLevel.L3, eval.first, eval.second))
        }
        if (candidates.isEmpty()) {
            // 有同文候选但全部上下文证据不足/冲突：多候选按歧义保守不贴，单候选转未定位。
            return if (totalHits > 1) AnchorResult.Unresolved(UnresolvedReason.AMBIGUOUS)
            else AnchorResult.Unresolved(UnresolvedReason.CONTENT_CHANGED)
        }
        var best = -1
        val top = ArrayList<Candidate>(candidates.size)
        for (c in candidates) {
            val score = c.prefixScore + c.suffixScore
            if (score > best) {
                best = score
                top.clear()
                top.add(c)
            } else if (score == best) {
                top.add(c)
            }
        }
        if (top.size != 1) return AnchorResult.Unresolved(UnresolvedReason.AMBIGUOUS)
        val win = top[0]
        if (annotation.contentHash != doc.contentHash) {
            val old = previous?.takeIf { it.contentHash == annotation.contentHash }?.normText
            val duplicate = old != null && repeatedTemplate(old, quote, prefix, suffix)
            val competingLines = if (old == null && candidates.size > 1) {
                val first = candidates.minOf { it.start }
                text.indexOf('\n', first) in first until candidates.maxOf { it.start }
            } else false
            val hidden = hasHiddenContext(text, win.start, win.end, prefix, suffix)
            fun provenEdit(): Boolean {
                val delta = win.start - s
                return (delta > 0 && delta <= win.start && digestOf(text.substring(delta)) == annotation.contentHash) ||
                    (win.level == MatchLevel.L1 && verifiedSiblingEdit(annotation, text, win, exactHits, prefix, suffix))
            }
            val verified = when {
                // 旧文存在时，短侧通过只能入围，所有胜者都要与原段逐字核对。
                old != null -> identityVerified(annotation, text, win, old) && (
                    if (duplicate) sameUniqueNeighborhood(old, annotation, text, win, provenEdit())
                    else neighborsAgree(annotation, text, win, old, candidates.size == 1) || provenEdit()
                )
                hidden || competingLines -> provenEdit() || verifiedSingleParagraphEdit(annotation, text, win)
                else -> neighborsAgree(annotation, text, win, null, candidates.size == 1) || provenEdit()
            }
            if (!verified) return AnchorResult.Unresolved(UnresolvedReason.CONTENT_CHANGED)
        }
        return AnchorResult.Resolved(win.start, win.end, win.level)
    }

    /** 新旧正文共享命中、字符边界与短侧完整匹配规则，空格和换行等长。 */
    private fun safeHits(text: String, quote: String): List<Int> {
        val hits = if ('\n' in quote || ' ' in quote) findVariantHits(text, quote) else findAll(text, quote)
        return hits.filter { isSafeRange(text, it, it + quote.length) }
    }

    private fun repeatedTemplate(old: String, quote: String, prefix: String, suffix: String): Boolean =
        safeHits(old, quote).asSequence()
            .filter { evaluateContext(old, it, it + quote.length, prefix, suffix) != null }
            .take(2).count() == 2

    /** 相邻行单独比较，不能给正文加分。历史锚点未记录的邻行不凭空补齐。 */
    private fun neighborsAgree(
        a: ArticleAnnotation, text: String, hit: Candidate, old: String?, unique: Boolean,
    ): Boolean {
        val stable by lazy {
            unique && hit.level == MatchLevel.L1 && text.take(hit.start).count { it == '\n' } == a.blockIndex
        }
        fun agrees(left: Boolean): Boolean {
            val stored = if (left) a.prefix else a.suffix
            if (old == null && '\n' !in stored) return true
            fun adjacent(t: String, pos: Int): String {
                if (left) {
                    val end = t.lastIndexOf('\n', pos - 1)
                    if (end < 0) return ""
                    return t.substring(t.lastIndexOf('\n', end - 1) + 1, end)
                }
                val start = t.indexOf('\n', pos)
                if (start < 0) return ""
                val end = t.indexOf('\n', start + 1)
                return t.substring(start + 1, if (end < 0) t.length else end)
            }
            val original = if (old != null) adjacent(old, if (left) a.startOffset else a.endOffset)
                else adjacent(stored, if (left) stored.length else 0)
            val now = adjacent(text, if (left) hit.start else hit.end)
            val clipped = old == null && stored.length >= MAX_CONTEXT_LENGTH && stored.count { it == '\n' } == 1
            // 截到 LF 本身，或者标题只留下相同尾字，不能把残缺证据当作完整标题。
            if (clipped && original.length < now.length && !(unique && a.quote in now)) return false
            if (original.isEmpty()) return true
            if (now.isEmpty()) return unique &&
                (text.indexOf(a.quote, hit.end) >= 0 || text.lastIndexOf(a.quote, hit.start - a.quote.length) >= 0)
            val current = if (!clipped) now else if (left) now.takeLast(original.length) else now.take(original.length)
            if (original == current) return true
            // 唯一原位段的相邻同句允许局部修订；独立标题不能借局部相似度放行。
            return stable && a.quote in original && a.quote in current &&
                (original.substringBefore(a.quote) == current.substringBefore(a.quote) ||
                    original.substringAfter(a.quote) == current.substringAfter(a.quote))
        }
        return agrees(true) && agrees(false)
    }

    // 对齐代理对、组合字符后，截满的窗口也可能略短于 32 个单元。
    private fun hasHiddenContext(text: String, start: Int, end: Int, prefix: String, suffix: String): Boolean {
        // 即便候选恰在 LF 或全文边界，原锚也可能已截掉另一行结构或组名。
        if (prefix.length >= MAX_CONTEXT_LENGTH || suffix.length >= MAX_CONTEXT_LENGTH) return true
        val left = start - MAX_CONTEXT_LENGTH
        val right = end + MAX_CONTEXT_LENGTH
        return (left > 0 && text[left - 1] != '\n' &&
            start - alignUtf16Boundary(text, left, false) == prefix.length) ||
            (right < text.length && text[right] != '\n' &&
                alignUtf16Boundary(text, right, true) - end == suffix.length)
    }

    /**
     * 仅旧文模板重复时使用。完整段内文本已由 identityVerified 校验，另取紧邻的
     * 上、下各一行（各至多 128 单元），包括分隔 LF。相同邻域也重复则不能辨认。
     * 若修复另一段可严格复原全文哈希，该段的已验证编辑不污染目标邻域。
     */
    private fun sameUniqueNeighborhood(
        old: String, a: ArticleAnnotation, text: String, hit: Candidate, provenEdit: Boolean,
    ): Boolean {
        fun before(t: String, i: Int): String {
            val boundary = t.lastIndexOf('\n', i - 1)
            if (boundary < 0) return t.substring(0, i)
            val from = maxOf(boundary - 128, t.lastIndexOf('\n', boundary - 1) + 1)
            return t.substring(from, i)
        }
        fun after(t: String, i: Int): String {
            val boundary = t.indexOf('\n', i)
            if (boundary < 0) return t.substring(i)
            val next = t.indexOf('\n', boundary + 1).let { if (it < 0) t.length else it }
            return t.substring(i, minOf(boundary + 129, next))
        }
        val left = before(old, a.startOffset)
        val right = after(old, a.endOffset)
        // 首行或末行的一侧已由全文边界唯一确定。其余先检查段界，避免为长段内每个同句切出整段。
        if ('\n' in left && '\n' in right) {
            val prefixLength = left.length - left.lastIndexOf('\n') - 1
            val suffixLength = right.indexOf('\n')
            for (pos in safeHits(old, a.quote)) {
                val end = pos + a.quote.length
                if (pos == a.startOffset || old.getOrNull(pos - prefixLength - 1) != '\n' ||
                    old.getOrNull(end + suffixLength) != '\n') continue
                if (before(old, pos) == left && after(old, end) == right) return false
            }
        }
        return provenEdit || (left == before(text, hit.start) && right == after(text, hit.end))
    }

    /** 只允许修复另一段的可见窗口，不触碰目标段。整篇摘要复核排除删段、换段。 */
    private fun verifiedSiblingEdit(
        a: ArticleAnnotation, text: String, hit: Candidate, exactHits: List<Int>, prefix: String, suffix: String,
    ): Boolean {
        if (exactHits.size < 2) return false
        val targetLeft = text.lastIndexOf('\n', hit.start - 1) + 1
        val targetRight = text.indexOf('\n', hit.end).let { if (it < 0) text.length else it }
        // 允许还有低分同句，但只能有一个完整、可修复的其他窗口，最多重算一次全文摘要。
        val other = exactHits.singleOrNull { pos ->
            val left = pos - prefix.length
            val end = pos + a.quote.length
            val right = end + suffix.length
            left >= 0 && right <= text.length && (left >= targetRight || right <= targetLeft) &&
                '\n' !in text.substring(left, pos) && '\n' !in text.substring(end, right) &&
                (!text.startsWith(prefix, left) || !text.startsWith(suffix, end))
        } ?: return false
        val left = other - prefix.length
        val right = other + a.quote.length + suffix.length
        return digestOf(text.replaceRange(left, right, prefix + a.quote + suffix)) == a.contentHash
    }

    private fun identityVerified(
        a: ArticleAnnotation, text: String, hit: Candidate, old: String,
    ): Boolean {
        if (a.startOffset < 0 || a.endOffset != a.startOffset + a.quote.length ||
            a.endOffset > old.length || !old.startsWith(a.quote, a.startOffset)
        ) return false
        fun before(t: String, i: Int) = t.substring(t.lastIndexOf('\n', i - 1) + 1, i)
        fun after(t: String, i: Int) = t.substring(i, t.indexOf('\n', i).let { if (it < 0) t.length else it })
        return before(old, a.startOffset) == before(text, hit.start) &&
            after(old, a.endOffset) == after(text, hit.end)
    }

    private fun verifiedSingleParagraphEdit(a: ArticleAnnotation, text: String, hit: Candidate): Boolean {
        if (hit.level != MatchLevel.L1 || '\n' in text || hit.end + MAX_CONTEXT_LENGTH >= text.length) return false
        val head = synchronized(singleParagraphHeads) { singleParagraphHeads[a.contentHash] } ?: return false
        return head == digestOf(text.substring(0, text.offsetByCodePoints(text.length, -1)))
    }

    private data class Candidate(
        val start: Int,
        val end: Int,
        val level: MatchLevel,
        val prefixScore: Int,
        val suffixScore: Int,
    )

    /**
     * 身份上下文判定（P0-2，第三轮收紧）：
     * - 不再只比对每侧末尾连续吻合 min(长度, 固定常量) 字符；
     * - 改为在 MAX_CONTEXT_LENGTH 窗口内取候选侧的前/后缀，与所存前/后缀做完整可比比较
     *   （统一允许 `\n` ↔ 单空格变体），较短一侧必须整段吻合较长一侧的对应端
     *   （即候选侧上下文是所存侧上下文的完整后缀/前缀，段落前端删/增字符仍可命中）；
     * - 出现任何实质冲突（如“甲组：同一批次样品的检测结果为：”对“乙组：同一批次样品的检测结果为：”
     *   仅共享“组：同一批次样品的检测结果为：”）即整候选淘汰；所存有该侧上下文而候选缺失同样拒绝；
     * - 证据不足（无任何上下文或全部候选被淘汰）保守转未定位，绝不靠抬高常量敷衍。
     */
    private fun evaluateContext(
        normText: String,
        start: Int,
        end: Int,
        prefix: String,
        suffix: String,
    ): Pair<Int, Int>? {
        val candPrefix = normText.substring(maxOf(0, start - MAX_CONTEXT_LENGTH), start).substringAfterLast('\n')
        val p = if (prefix.isEmpty()) 0 else {
            val m = commonSuffixLengthVariant(candPrefix, prefix)
            if (!sideFullyMatches(m, prefix.length, candPrefix.length)) return null
            m
        }
        val candSuffix = normText.substring(end, minOf(normText.length, end + MAX_CONTEXT_LENGTH)).substringBefore('\n')
        val s = if (suffix.isEmpty()) 0 else {
            val m = commonPrefixLengthVariant(candSuffix, suffix)
            if (!sideFullyMatches(m, suffix.length, candSuffix.length)) return null
            m
        }
        return p to s
    }

    /** 较短一侧必须整段（变体感知）吻合较长一侧的对应端，否则视为明确冲突淘汰。 */
    private fun sideFullyMatches(matched: Int, storedLen: Int, candLen: Int): Boolean {
        if (storedLen <= 0) return true
        if (candLen <= 0) return false
        return matched >= minOf(storedLen, candLen)
    }

    /** UTF-16 安全边界复核：区间两端必须已是安全边界，否则拒绝（绝不拆组合字符/代理对/ZWJ）。 */
    private fun isSafeRange(text: String, start: Int, end: Int): Boolean {
        if (start < 0 || end <= start || end > text.length) return false
        return alignUtf16Boundary(text, start, expandLeft = true) == start &&
            alignUtf16Boundary(text, end, expandLeft = false) == end
    }

    /** 纯虚拟换行原子段：规范正文中 '\n' 一律来自块级/BR 虚拟分隔（无任何可见字符）。 */
    private fun isVirtualOnly(text: String, start: Int, end: Int): Boolean {
        for (i in start until end) {
            if (text[i] != '\n') return false
        }
        return true
    }

    private fun findAll(haystack: String, needle: String): List<Int> {
        if (needle.isEmpty() || needle.length > haystack.length) return emptyList()
        val out = ArrayList<Int>()
        var from = 0
        while (from <= haystack.length - needle.length) {
            val idx = haystack.indexOf(needle, from)
            if (idx < 0) break
            out.add(idx)
            from = idx + 1
        }
        return out
    }

    /** 仅当字符相等或二者分别为 `\n` 与 `' '` 时视为匹配。 */
    private fun findVariantHits(normText: String, quote: String): List<Int> {
        if (quote.isEmpty() || quote.length > normText.length) return emptyList()
        val out = ArrayList<Int>()
        val limit = normText.length - quote.length
        for (h in 0..limit) {
            if (!variantCharEquals(normText[h], quote[0])) continue
            var ok = true
            for (k in 1 until quote.length) {
                if (!variantCharEquals(normText[h + k], quote[k])) {
                    ok = false
                    break
                }
            }
            if (ok) out.add(h)
        }
        return out
    }

    private fun variantCharEquals(a: Char, b: Char): Boolean {
        if (a == b) return true
        return (a == '\n' && b == ' ') || (a == ' ' && b == '\n')
    }

    private fun commonSuffixLength(left: String, right: String): Int {
        var i = left.length - 1
        var j = right.length - 1
        var n = 0
        while (i >= 0 && j >= 0 && left[i] == right[j]) {
            n++
            i--
            j--
        }
        return n
    }

    private fun commonPrefixLength(left: String, right: String): Int {
        val max = minOf(left.length, right.length)
        var i = 0
        while (i < max && left[i] == right[i]) i++
        return i
    }

    private fun commonSuffixLengthVariant(left: String, right: String): Int {
        var i = left.length - 1
        var j = right.length - 1
        var n = 0
        while (i >= 0 && j >= 0 && variantCharEquals(left[i], right[j])) {
            n++
            i--
            j--
        }
        return n
    }

    private fun commonPrefixLengthVariant(left: String, right: String): Int {
        val max = minOf(left.length, right.length)
        var i = 0
        while (i < max && variantCharEquals(left[i], right[i])) i++
        return i
    }

    @JvmOverloads
    fun resolveAll(
        annotations: List<ArticleAnnotation>,
        doc: CanonicalDoc,
        rootFound: Boolean = true,
        loadFailed: Boolean = false,
        previousNorm: String? = null,
    ): ResolutionSnapshot {
        val previous = previousNorm?.let { docOf(it) }
        val results = LinkedHashMap<String, AnchorResult>()
        val located = ArrayList<ResolvedAnnotation>()
        var unresolved = 0
        for (a in annotations) {
            val rawResult = when {
                loadFailed -> AnchorResult.Unresolved(UnresolvedReason.LOAD_FAILED)
                !rootFound -> AnchorResult.Unresolved(UnresolvedReason.ROOT_MISSING)
                else -> resolveChecked(a, doc, previous)
            }
            // P1-1 兜底：任何恢复结果的分段端点必须通过 UTF-16 安全边界复核，否则保守转未定位。
            val result = if (rawResult is AnchorResult.Resolved && !isSafeRange(doc.normText, rawResult.start, rawResult.end)) {
                AnchorResult.Unresolved(UnresolvedReason.CONTENT_CHANGED)
            } else {
                rawResult
            }
            results[a.uuid] = result
            if (result is AnchorResult.Resolved) {
                located.add(
                    ResolvedAnnotation(
                        id = a.id,
                        uuid = a.uuid,
                        start = result.start,
                        end = result.end,
                        color = a.colorEnum,
                        note = a.note,
                        createdAt = a.createdAt,
                    ),
                )
            } else {
                unresolved++
            }
        }
        val segments = segment(located, doc.normText)
        return ResolutionSnapshot(
            results = results,
            located = located,
            segments = segments,
            unresolvedCount = unresolved,
        )
    }

    /**
     * H3 原子分段：端点扫描切分为互斥区间；owners 按持久顺序 createdAt ASC, id ASC 排序；
     * 显示色取最晚创建者（稳定不随导航变化）；hasNote 只要任一 owner 有批注即 true。
     */
    fun segment(resolved: List<ResolvedAnnotation>, normText: String? = null): List<AtomicSegment> {
        if (resolved.isEmpty()) return emptyList()
        val points = sortedSetOf<Int>()
        for (r in resolved) {
            if (r.start < r.end) {
                points.add(r.start)
                points.add(r.end)
            }
        }
        if (points.size < 2) return emptyList()
        val orderedPoints = points.toList()
        val out = ArrayList<AtomicSegment>()
        for (i in 0 until orderedPoints.size - 1) {
            val a = orderedPoints[i]
            val b = orderedPoints[i + 1]
            if (a >= b) continue
            if (normText != null) {
                // P1-2：双方按同一规则排除无可见字符的纯虚拟换行原子段（'\n'），保留可见段上的全部 owner。
                if (isVirtualOnly(normText, a, b)) continue
                // P1-1：分段端点复核，绝不产生切在组合字符/ZWJ/代理对内部的原子段。
                if (!isSafeRange(normText, a, b)) continue
            }
            val owners = resolved
                .filter { it.start < it.end && it.start <= a && it.end >= b }
                .sortedWith(compareBy<ResolvedAnnotation> { it.createdAt }.thenBy { it.id })
            if (owners.isEmpty()) continue
            val last = owners.last()
            out.add(
                AtomicSegment(
                    start = a,
                    end = b,
                    displayColor = last.color,
                    hasNote = owners.any { it.hasNote },
                    ownerIds = owners.map { it.id },
                ),
            )
        }
        return out
    }

    /**
     * 为当前导航生成一次性随机临时键（仅存内存，换页/重载/销毁即弃用）。
     * 采用 `h` + 5 位 base36 短键（6 字符）：500 条 dense overlap 的 owner 键表仍可完整下发，
     * 同时保持随机、与真实 DB id 无关。
     */
    fun generateEphemeralKeys(ids: Collection<Long>, random: Random = SecureRandom()): Map<Long, String> {
        val out = LinkedHashMap<Long, String>()
        val used = HashSet<String>()
        val space = 60_466_176 // 36^5
        for (id in ids) {
            var key: String
            do {
                key = "h" + random.nextInt(space).toString(36).padStart(5, '0')
            } while (!used.add(key))
            out[id] = key
        }
        return out
    }

    fun toRenderSegments(
        segments: List<AtomicSegment>,
        keyByOwnerId: Map<Long, String>,
    ): List<RenderSegment> = segments.mapNotNull { seg ->
        val keys = seg.ownerIds.mapNotNull { keyByOwnerId[it] }
        if (keys.isEmpty()) null else RenderSegment(
            s = seg.start,
            e = seg.end,
            c = seg.displayColor.key,
            n = if (seg.hasNote) 1 else 0,
            k = keys.joinToString(","),
        )
    }

    /** 列表展示排序：已定位按当前位置 start ASC, createdAt ASC, id ASC；未定位置后按 createdAt ASC, id ASC。 */
    fun sortForDisplay(
        annotations: List<ArticleAnnotation>,
        results: Map<String, AnchorResult>,
    ): List<ArticleAnnotation> = annotations.sortedWith { a, b ->
        val ra = results[a.uuid] as? AnchorResult.Resolved
        val rb = results[b.uuid] as? AnchorResult.Resolved
        when {
            ra != null && rb == null -> -1
            ra == null && rb != null -> 1
            ra != null && rb != null -> {
                var c = ra.start.compareTo(rb.start)
                if (c == 0) c = a.createdAt.compareTo(b.createdAt)
                if (c == 0) c = a.id.compareTo(b.id)
                c
            }
            else -> {
                var c = a.createdAt.compareTo(b.createdAt)
                if (c == 0) c = a.id.compareTo(b.id)
                c
            }
        }
    }

    /**
     * 导出排序：已定位按 start_offset ASC, createdAt ASC, id ASC；未定位置后按 createdAt ASC。
     * [resolvedUuids] 非空时以“与当前正文版本绑定的实际定位结果”为准；为空时退回存储区间判断（兼容旧调用）。
     */
    fun sortForExport(
        annotations: List<ArticleAnnotation>,
        resolvedUuids: Set<String>? = null,
    ): List<ArticleAnnotation> =
        annotations.sortedWith { a, b ->
            val la = if (resolvedUuids != null) a.uuid in resolvedUuids else a.hasStoredRange
            val lb = if (resolvedUuids != null) b.uuid in resolvedUuids else b.hasStoredRange
            when {
                la && !lb -> -1
                !la && lb -> 1
                la && lb -> {
                    var c = a.startOffset.compareTo(b.startOffset)
                    if (c == 0) c = a.createdAt.compareTo(b.createdAt)
                    if (c == 0) c = a.id.compareTo(b.id)
                    c
                }
                else -> {
                    var c = a.createdAt.compareTo(b.createdAt)
                    if (c == 0) c = a.id.compareTo(b.id)
                    c
                }
            }
        }
}
