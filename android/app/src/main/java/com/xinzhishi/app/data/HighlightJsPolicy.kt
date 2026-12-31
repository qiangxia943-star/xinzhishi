package com.xinzhishi.app.data

import java.net.URI

/**
 * 阅读页高亮样式与 ES5 运行时脚本策略（v3.3.0）。
 *
 * 信任边界：
 * - JS 只接收渲染段 {s,e,c,n,k} 与命令参数；永不接触 note/uuid/真实 DB id/前缀后缀/其它文章；
 * - DOM 渲染仅使用 createElement/splitText/appendChild 与 textContent，绝不拼接 innerHTML；
 * - 上行只发送 4 种白名单信号，参数与频率由原生二次校验。
 */
object HighlightJsPolicy {
    const val STYLE_ID = "xzs-hl-css"
    const val ENGINE_VERSION = 1
    const val SIGNAL_OBJECT = "XinZhiShiHL"
    const val FALLBACK_SIGNAL_OBJECT = "XinZhiShiHLSignal"
    const val OFFLINE_ORIGIN = "https://offline.xinzhishi.local"
    const val MAX_SIGNAL_BYTES = 2048
    const val MAX_FALLBACK_SIGNAL_CHARS = 32
    const val MAX_NORM_TEXT_LENGTH = 2 * 1024 * 1024
    const val MAX_SNAPSHOT_HTML_LENGTH = 4 * 1024 * 1024
    const val MAX_RENDER_SEGMENTS = 4000
    const val MAX_RENDER_JSON_LENGTH = 2 * 1024 * 1024
    const val MAX_KEY_LIST_LENGTH = HighlightAnchorEngine.MAX_RENDER_KEY_LIST_LENGTH

    /**
     * Unicode Mn/Mc/Me 码点区间（与 Kotlin Character.getType 同源），供 ES5 引擎在
     * 无正则属性转义的环境下与原生 alignUtf16Boundary 采用完全一致的边界表。
     */
    private val UNICODE_EXTEND_RANGES_JS: String = run {
        val sb = StringBuilder()
        var start = -1
        var prev = -1
        var first = true
        fun flush() {
            if (start < 0) return
            if (!first) sb.append(',')
            first = false
            sb.append(start).append(',').append(prev)
            start = -1
        }
        for (cp in 0..0x10FFFF) {
            val t = Character.getType(cp)
            val ext = t == Character.NON_SPACING_MARK.toInt() ||
                t == Character.COMBINING_SPACING_MARK.toInt() ||
                t == Character.ENCLOSING_MARK.toInt()
            if (ext) {
                if (start < 0) start = cp
                prev = cp
            } else {
                flush()
            }
        }
        flush()
        sb.toString()
    }

    val VALID_SIGNALS: Set<String> = linkedSetOf(
        "sel_changed", "sel_cleared", "mark_tap", "dom_mutated",
    )

    /** 独立高亮样式表（置于 <head> 末尾，后于 xzs-reader-dark），四色浅/深与批注虚线规则。 */
    val HIGHLIGHT_CSS: String = """
#js_content, #js_content p, #js_content span, #js_content section,
.rich_media_content, .rich_media_content p, .rich_media_content span {
  -webkit-user-select: text !important;
  user-select: text !important;
}
mark.xzs-hl {
  background-color: rgba(250, 204, 21, 0.34) !important;
  color: inherit;
  border-radius: 2px;
  -webkit-box-decoration-break: clone;
  box-decoration-break: clone;
}
mark.xzs-hl[data-xzs-c="green"] { background-color: rgba(11, 150, 130, 0.22) !important; }
mark.xzs-hl[data-xzs-c="blue"]  { background-color: rgba(31, 115, 208, 0.20) !important; }
mark.xzs-hl[data-xzs-c="pink"]  { background-color: rgba(225, 75, 100, 0.20) !important; }
mark.xzs-hl[data-xzs-n="1"] {
  text-decoration: underline dashed;
  text-decoration-thickness: 1.5px;
  text-underline-offset: 3px;
  text-decoration-color: rgba(16, 21, 28, 0.55);
}
html.xzs-dark mark.xzs-hl { background-color: rgba(240, 180, 41, 0.26) !important; color: #E6E9EE !important; }
html.xzs-dark mark.xzs-hl[data-xzs-c="green"] { background-color: rgba(63, 217, 198, 0.22) !important; }
html.xzs-dark mark.xzs-hl[data-xzs-c="blue"]  { background-color: rgba(124, 196, 255, 0.22) !important; }
html.xzs-dark mark.xzs-hl[data-xzs-c="pink"]  { background-color: rgba(255, 123, 138, 0.24) !important; }
html.xzs-dark mark.xzs-hl[data-xzs-n="1"] { text-decoration-color: rgba(230, 233, 238, 0.60); }
html.xzs-dark mark.xzs-hl a, html.xzs-dark mark.xzs-hl a * { color: #3FD9C6 !important; }
mark.xzs-hl.xzs-flash { animation: xzs-flash 0.45s ease-in-out 2 alternate; }
@keyframes xzs-flash {
  from { outline: 0 solid rgba(63, 217, 198, 0); }
  to   { outline: 2px solid rgba(63, 217, 198, 0.85); }
}
@media (prefers-reduced-motion: reduce) {
  mark.xzs-hl.xzs-flash { animation: none; outline: 2px solid rgba(63, 217, 198, 0.85); }
}
    """.trimIndent()

    /**
     * 转义为安全 JS 双引号字符串字面量：反斜线、引号、换行、\u2028/\u2029 与 `<`（\u003c）
     * 全部编码，防止任何用户字面文本破坏脚本或形成 `</script>`。
     */
    fun jsStringLiteral(text: String): String =
        ReaderThemePolicy.jsStringLiteral(text).replace("<", "\\u003c")

    fun ensureCssScript(): String =
        "(function(){try{var id='" + STYLE_ID + "';var s=document.getElementById(id);" +
            "if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}" +
            "s.textContent=" + jsStringLiteral(HIGHLIGHT_CSS) + ";" +
            "return 'ok';}catch(e){return 'err:'+e;}})()"

    fun scriptExtractDoc(): String = "window.__xzsHL.extractDoc()"

    fun scriptCaptureSelection(): String = "window.__xzsHL.captureSelection()"

    fun scriptClearSelection(): String = "window.__xzsHL.clearSelection()"

    fun scriptConsumeLastTap(): String = "window.__xzsHL.consumeLastTap()"

    fun scriptClearMarks(): String = "window.__xzsHL.clearMarks()"

    fun scriptApplySegments(json: String, docLen: Int? = null, docFp: String? = null): String {
        val sb = StringBuilder("window.__xzsHL.applySegments(").append(jsStringLiteral(json))
        if (docLen != null) sb.append(',').append(docLen)
        if (docFp != null) sb.append(',').append(jsStringLiteral(docFp))
        return sb.append(')').toString()
    }

    fun scriptScrollToKey(key: String, expectedFp: String? = null): String {
        val sb = StringBuilder("window.__xzsHL.scrollToKey(").append(jsStringLiteral(key))
        if (!expectedFp.isNullOrEmpty()) sb.append(',').append(jsStringLiteral(expectedFp))
        return sb.append(')').toString()
    }

    fun scriptDocVersion(): String = "window.__xzsHL.docVersion()"

    fun scriptSetWatchMutations(on: Boolean): String =
        "window.__xzsHL.setWatchMutations(" + (if (on) "true" else "false") + ")"

    fun scriptCaptureSnapshotHtml(): String = "window.__xzsHL.captureSnapshotHtml()"

    /**
     * 上游信号校验：类型白名单 + 字节长度上限。
     * 降级桥额外限制 32 字符、只接受无数据参数的白名单信号。
     */
    fun validateSignal(raw: String?, fallbackBridge: Boolean = false): String? {
        if (raw == null) return null
        if (raw !in VALID_SIGNALS) return null
        if (fallbackBridge && raw.length > MAX_FALLBACK_SIGNAL_CHARS) return null
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_SIGNAL_BYTES) return null
        return raw
    }

    /** 生成精确来源规则 `scheme://host[:port]`；离线固定为 OFFLINE_ORIGIN。非法输入返回 null。 */
    fun originRuleForUrl(rawUrl: String?): String? {
        val text = rawUrl?.trim().orEmpty()
        if (text.isEmpty()) return null
        return try {
            val uri = URI(text)
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.lowercase() ?: return null
            if (host.isBlank()) return null
            if (uri.port > 0) "$scheme://$host:${uri.port}" else "$scheme://$host"
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 下行渲染段严格校验（Kotlin 侧预检，与 JS 侧 applySegments 校验保持一致）：
     * 仅允许 s/e/c/n/k 五字段；颜色枚举合法；区间落在 [0, docLen) 且 s < e；临时键逗号分隔且字符集受限。
     */
    fun validateSegmentsJson(json: String?, docLen: Int): Boolean {
        if (json == null || json.length > MAX_RENDER_JSON_LENGTH) return false
        val parsed = try {
            MiniJson.parse(json)
        } catch (_: Exception) {
            return false
        }
        val list = parsed as? List<*> ?: return false
        if (list.size > MAX_RENDER_SEGMENTS) return false
        val keyRegex = Regex("^[A-Za-z0-9_]{1,24}(?:,[A-Za-z0-9_]{1,24})*$")
        for (item in list) {
            val m = item as? Map<*, *> ?: return false
            val keys = m.keys
            if (keys.any { it !in setOf("s", "e", "c", "n", "k") }) return false
            val s = intOf(m["s"]) ?: return false
            val e = intOf(m["e"]) ?: return false
            if (s < 0 || e > docLen || s >= e) return false
            val c = m["c"] as? String ?: return false
            if (c !in HighlightColor.KEYS) return false
            val n = intOf(m["n"]) ?: return false
            if (n != 0 && n != 1) return false
            val k = m["k"] as? String ?: return false
            if (k.length > MAX_KEY_LIST_LENGTH || !keyRegex.matches(k)) return false
            if (k.split(',').size > HighlightAnchorEngine.MAX_ANNOTATIONS_PER_ARTICLE) return false
        }
        return true
    }

    private fun intOf(v: Any?): Int? {
        val n = v as? Number ?: return null
        val d = n.toDouble()
        val i = n.toInt()
        return if (d == i.toDouble()) i else null
    }

    /**
     * 运行时脚本（ES5 兼容：仅 var/function，无箭头函数、模板字符串、可选链、replaceAll、.at）。
     * 加载后检测 `window.__xzsHLVersion === 1` 幂等；所有 DOM 文本包裹均基于 textNode + splitText。
     */
    val ENGINE_JS: String = """
(function () {
  if (window.__xzsHLVersion === 1 && window.__xzsHL) return 'ready';
  window.__xzsHLVersion = 1;
  var EXCLUDED = {
    SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, SVG: 1, MATH: 1, IFRAME: 1,
    OBJECT: 1, EMBED: 1, TEXTAREA: 1, INPUT: 1, SELECT: 1, BUTTON: 1, CANVAS: 1,
    VIDEO: 1, AUDIO: 1, 'MP-COMMON-PROFILE': 1, 'MP-COMMON-VIDEOSNAP': 1, 'MP-STYLE-TYPE': 1
  };
  var BLOCK = {
    P: 1, H1: 1, H2: 1, H3: 1, H4: 1, H5: 1, H6: 1, LI: 1, BLOCKQUOTE: 1,
    DIV: 1, SECTION: 1, TR: 1, PRE: 1, FIGCAPTION: 1
  };
  var COLORS = { yellow: 1, green: 1, blue: 1, pink: 1 };
  var _lastTap = null;
  var _observer = null;
  var _obsDebounce = null;
  var _watchedRoot = null;
  var _rootObserver = null;
  var _selChangedTimer = null;
  var _selClearedTimer = null;
  var _lastSelectionActive = false;
  var EXTEND_RANGES = [$UNICODE_EXTEND_RANGES_JS];
  var _selfRender = 0;
  var _appliedFp = '';
  var _appliedLen = 0;

  function fnv1a(str) {
    var h = 0x811c9dc5;
    for (var i = 0; i < str.length; i++) {
      var x = (h ^ str.charCodeAt(i)) >>> 0;
      h = (x + ((x << 1) >>> 0) + ((x << 4) >>> 0) + ((x << 7) >>> 0) +
        ((x << 8) >>> 0) + ((x << 24) >>> 0)) >>> 0;
    }
    var s = h.toString(16);
    while (s.length < 8) s = '0' + s;
    return s;
  }

  function isHigh(c) {
    return c >= 0xd800 && c <= 0xdbff;
  }

  function isLow(c) {
    return c >= 0xdc00 && c <= 0xdfff;
  }

  function codePointAt(text, idx) {
    if (idx < 0 || idx >= text.length) return -1;
    var first = text.charCodeAt(idx);
    if (first >= 0xd800 && first <= 0xdbff && idx + 1 < text.length) {
      var second = text.charCodeAt(idx + 1);
      if (second >= 0xdc00 && second <= 0xdfff) {
        return (first - 0xd800) * 0x400 + (second - 0xdc00) + 0x10000;
      }
    }
    return first;
  }

  function signal(type) {
    try {
      if (window.XinZhiShiHL && typeof window.XinZhiShiHL.postMessage === 'function') {
        window.XinZhiShiHL.postMessage(type);
      } else if (window.XinZhiShiHLSignal && typeof window.XinZhiShiHLSignal.signal === 'function') {
        window.XinZhiShiHLSignal.signal(type);
      }
    } catch (e) {}
  }

  function contentRoot() {
    var el = document.querySelector('#js_content');
    if (el) return el;
    el = document.querySelector('.rich_media_content');
    if (el) return el;
    el = document.querySelector('article');
    if (el) return el;
    return document.body || null;
  }

  function isHidden(el) {
    if (!el || el.nodeType !== 1) return false;
    try {
      if (el.hasAttribute('hidden')) return true;
      if (el.getAttribute('aria-hidden') === 'true') return true;
      if (el.hasAttribute('data-xzs-ui')) return true;
      var cs = window.getComputedStyle ? window.getComputedStyle(el) : null;
      if (cs && (cs.display === 'none' || cs.visibility === 'hidden')) return true;
    } catch (e) {}
    return false;
  }

  function isExcluded(el) {
    if (!el || el.nodeType !== 1) return false;
    var tag = el.tagName ? el.tagName.toUpperCase() : '';
    if (EXCLUDED[tag]) return true;
    return isHidden(el);
  }

  function findMarkAncestor(node) {
    var cur = node;
    while (cur) {
      if (cur.nodeType === 1) {
        var cls = cur.className;
        if (cls && typeof cls === 'object' && cls.baseVal) cls = cls.baseVal;
        if (cur.tagName && cur.tagName.toUpperCase() === 'MARK' && (' ' + String(cls || '') + ' ').indexOf(' xzs-hl ') >= 0) {
          return cur;
        }
      }
      cur = cur.parentNode;
    }
    return null;
  }

  function findAncestorTag(node, tagName) {
    var want = tagName.toUpperCase();
    var cur = node;
    while (cur) {
      if (cur.nodeType === 1 && cur.tagName && cur.tagName.toUpperCase() === want) return cur;
      cur = cur.parentNode;
    }
    return null;
  }

  function isNodeInside(node, root) {
    if (!node || !root) return false;
    if (node === root) return true;
    try {
      if (root.contains) return root.contains(node);
    } catch (e) {}
    return false;
  }

  function beginSelfRender() {
    _selfRender++;
  }

  function endSelfRender() {
    if (_selfRender > 0) _selfRender--;
    if (_observer) {
      try { _observer.takeRecords(); } catch (e) {}
    }
  }

  function clearAppliedVersion() {
    _appliedFp = '';
    _appliedLen = 0;
    _lastTap = null;
  }

  // 外部正文变化或版本失配时：立即撤掉旧 mark（不让旧色块继续包裹已变化的文字），
  // 并清空已应用版本与点击缓存，随后由原生重算。
  function invalidateMarks() {
    beginSelfRender();
    try { unwrapMarks(); } catch (e) {}
    endSelfRender();
    clearAppliedVersion();
  }

  function buildDoc() {
    var root = contentRoot();
    if (!root) return { rootFound: false, root: null, norm: '', fp: '', flat: [], starts: [], ends: [], totalRaw: 0 };
    var flat = [];
    var out = [];
    var outStart = [];
    var outEnd = [];
    var rawTotal = 0;

    function pushChar(ch, s, e) {
      out.push(ch);
      outStart.push(s);
      outEnd.push(e);
    }

    function emitBreak() {
      while (out.length > 0 && out[out.length - 1] === ' ') {
        out.pop();
        outStart.pop();
        outEnd.pop();
      }
      if (out.length > 0 && out[out.length - 1] !== '\n') pushChar('\n', -1, -1);
    }

    function emitText(node) {
      var text = node.nodeValue || '';
      if (text.length === 0) return;
      var base = rawTotal;
      flat.push({ node: node, base: base, len: text.length });
      rawTotal += text.length;
      for (var i = 0; i < text.length; i++) {
        var ch = text.charAt(i);
        var raw = base + i;
        if (ch === '\u200b' || ch === '\ufeff') continue;
        if (ch === '\u00a0' || ch === '\u3000' || ch === ' ' || ch === '\t' || ch === '\r' || ch === '\f' || ch === '\n') {
          if (out.length > 0 && out[out.length - 1] === ' ') {
            if (raw + 1 > outEnd[outEnd.length - 1]) outEnd[outEnd.length - 1] = raw + 1;
          } else if (out.length > 0 && out[out.length - 1] !== '\n') {
            pushChar(' ', raw, raw + 1);
          }
        } else {
          pushChar(ch, raw, raw + 1);
        }
      }
    }

    function visit(node, isRoot) {
      if (!node) return;
      if (node.nodeType === 3) {
        emitText(node);
        return;
      }
      if (node.nodeType !== 1) return;
      var tag = node.tagName ? node.tagName.toUpperCase() : '';
      if (!isRoot) {
        if (EXCLUDED[tag] || isHidden(node)) return;
      }
      if (tag === 'BR') {
        emitBreak();
        return;
      }
      var block = !isRoot && BLOCK[tag];
      if (block) emitBreak();
      var child = node.firstChild;
      while (child) {
        visit(child, false);
        child = child.nextSibling;
      }
      if (block) emitBreak();
    }

    visit(root, true);
    while (out.length > 0 && (out[out.length - 1] === ' ' || out[out.length - 1] === '\n')) {
      out.pop();
      outStart.pop();
      outEnd.pop();
    }
    var normText = out.join('');
    return {
      rootFound: true,
      root: root,
      norm: normText,
      fp: fnv1a(normText),
      flat: flat,
      starts: outStart,
      ends: outEnd,
      totalRaw: rawTotal
    };
  }

  function findFlatIndex(flat, node) {
    for (var i = 0; i < flat.length; i++) {
      if (flat[i].node === node) return i;
    }
    return -1;
  }

  function domBoundaryToRaw(doc, container, offset) {
    if (!container) return -1;
    if (container.nodeType === 3) {
      var idx = findFlatIndex(doc.flat, container);
      if (idx < 0) return -1;
      var len = doc.flat[idx].len;
      var off = offset < 0 ? 0 : (offset > len ? len : offset);
      return doc.flat[idx].base + off;
    }
    try {
      var probe = document.createRange();
      probe.setStart(container, offset);
      probe.collapse(true);
      for (var i = 0; i < doc.flat.length; i++) {
        var cmp = probe.comparePoint(doc.flat[i].node, 0);
        if (cmp > 0) return doc.flat[i].base;
      }
    } catch (e) {}
    return doc.totalRaw;
  }

  function rawToDomStart(doc, raw) {
    for (var i = 0; i < doc.flat.length; i++) {
      var f = doc.flat[i];
      if (raw >= f.base && raw < f.base + f.len) return { idx: i, offset: raw - f.base };
    }
    if (doc.flat.length === 0) return null;
    return { idx: doc.flat.length - 1, offset: doc.flat[doc.flat.length - 1].len };
  }

  function rawToDomEnd(doc, rawExclusive) {
    for (var i = 0; i < doc.flat.length; i++) {
      var f = doc.flat[i];
      if (rawExclusive > f.base && rawExclusive <= f.base + f.len) {
        return { idx: i, offset: rawExclusive - f.base };
      }
    }
    if (doc.flat.length === 0) return null;
    return { idx: 0, offset: 0 };
  }

  function alignBoundary(text, pos, expandLeft) {
    var p = pos < 0 ? 0 : (pos > text.length ? text.length : pos);
    if (isSafeBoundary(text, p)) return p;
    if (expandLeft) {
      while (p > 0 && !isSafeBoundary(text, p)) p--;
    } else {
      while (p < text.length && !isSafeBoundary(text, p)) p++;
    }
    return p;
  }

  function isExtendCode(code) {
    if (code === 0x200d || code === 0xfe0e || code === 0xfe0f || code === 0x20e3) return true;
    if (code >= 0x1f3fb && code <= 0x1f3ff) return true;
    if (code >= 0x20d0 && code <= 0x20ff) return true;
    var lo = 0;
    var hi = EXTEND_RANGES.length / 2 - 1;
    while (lo <= hi) {
      var mid = (lo + hi) >> 1;
      var a = EXTEND_RANGES[mid * 2];
      var b = EXTEND_RANGES[mid * 2 + 1];
      if (code < a) hi = mid - 1;
      else if (code > b) lo = mid + 1;
      else return true;
    }
    return false;
  }

  function isSafeBoundary(text, p) {
    if (p <= 0 || p >= text.length) return true;
    var prev = text.charCodeAt(p - 1);
    var cur = text.charCodeAt(p);
    if (isHigh(prev) && isLow(cur)) return false;
    if (isLow(cur)) return false;
    var prevStart = p - 1;
    if (isLow(prev) && p >= 2 && isHigh(text.charCodeAt(p - 2))) prevStart = p - 2;
    var prevCp = codePointAt(text, prevStart);
    var curCp = codePointAt(text, p);
    if (prevCp === 0x200d || curCp === 0x200d) return false;
    if (isExtendCode(curCp)) return false;
    return true;
  }

  function selectionToAnchor(doc, sel) {
    if (!sel || sel.rangeCount === 0 || sel.isCollapsed) return null;
    var range = sel.getRangeAt(0);
    if (!isNodeInside(range.startContainer, doc.root) || !isNodeInside(range.endContainer, doc.root)) return null;
    var rawStart = domBoundaryToRaw(doc, range.startContainer, range.startOffset);
    var rawEnd = domBoundaryToRaw(doc, range.endContainer, range.endOffset);
    if (rawStart < 0 || rawEnd < 0 || rawEnd <= rawStart) return null;
    var norm = doc.norm;
    var first = -1;
    var last = -1;
    for (var i = 0; i < norm.length; i++) {
      var ch = norm.charAt(i);
      if (ch === ' ' || ch === '\n') continue;
      var s = doc.starts[i];
      var e = doc.ends[i];
      if (s < 0 || e < 0) continue;
      if (first < 0 && e > rawStart) first = i;
      if (s < rawEnd) last = i;
    }
    if (first < 0 || last < 0) return null;
    var start = alignBoundary(norm, first, true);
    var end = alignBoundary(norm, last + 1, false);
    while (start < end && (norm.charAt(start) === ' ' || norm.charAt(start) === '\n')) start++;
    while (end > start && (norm.charAt(end - 1) === ' ' || norm.charAt(end - 1) === '\n')) end--;
    if (start >= end) return null;
    var quote = norm.slice(start, end);
    if (!/\S/.test(quote)) return null;
    if (quote.length > 4000) return { tooLong: true };
    var ps = start > 32 ? start - 32 : 0;
    ps = alignBoundary(norm, ps, false);
    var se = end + 32 < norm.length ? end + 32 : norm.length;
    se = alignBoundary(norm, se, true);
    if (ps > start) ps = start;
    if (se < end) se = end;
    var blockIndex = 0;
    for (var k = 0; k < start; k++) {
      if (norm.charAt(k) === '\n') blockIndex++;
    }
    return {
      text: quote,
      normStart: start,
      normEnd: end,
      prefix: norm.slice(ps, start),
      suffix: norm.slice(end, se),
      blockIndex: blockIndex,
      docLen: norm.length
    };
  }

  function captureSelection() {
    var doc = buildDoc();
    if (!doc.rootFound) return { ok: false, reason: 'root_missing' };
    var sel = window.getSelection ? window.getSelection() : null;
    if (!sel || sel.rangeCount === 0 || sel.isCollapsed) return { ok: false, reason: 'no_selection' };
    var out = selectionToAnchor(doc, sel);
    if (!out) return { ok: false, reason: 'no_selection' };
    if (out.tooLong) return { ok: false, reason: 'too_long' };
    if (doc.norm.length > 2097152) return { ok: false, reason: 'too_large' };
    return {
      ok: true,
      text: out.text,
      normStart: out.normStart,
      normEnd: out.normEnd,
      prefix: out.prefix,
      suffix: out.suffix,
      blockIndex: out.blockIndex,
      docLen: doc.norm.length,
      fp: doc.fp,
      normText: doc.norm
    };
  }

  function unwrapMarks() {
    var root = contentRoot();
    if (!root) return false;
    try {
      var marks = root.querySelectorAll('mark.xzs-hl');
      for (var i = marks.length - 1; i >= 0; i--) {
        var m = marks[i];
        if (!m.parentNode) continue;
        while (m.firstChild) m.parentNode.insertBefore(m.firstChild, m);
        m.parentNode.removeChild(m);
      }
      if (root.normalize) root.normalize();
    } catch (e) {
      return false;
    }
    return true;
  }

  function clearMarks() {
    stopWatch();
    beginSelfRender();
    var ok = false;
    try { ok = unwrapMarks(); } catch (e) {}
    endSelfRender();
    clearAppliedVersion();
    return { ok: ok };
  }

  function wrapRange(doc, domStart, domEnd, seg) {
    if (!domStart || !domEnd) return false;
    if (domStart.idx > domEnd.idx) return false;
    if (domStart.idx === domEnd.idx && domStart.offset >= domEnd.offset) return false;
    for (var ni = domEnd.idx; ni >= domStart.idx; ni--) {
      var f = doc.flat[ni];
      if (!f || !f.node || !f.node.parentNode) continue;
      var tn = f.node;
      var localStart = ni === domStart.idx ? domStart.offset : 0;
      var localEnd = ni === domEnd.idx ? domEnd.offset : tn.nodeValue.length;
      if (localStart < 0) localStart = 0;
      if (localEnd > tn.nodeValue.length) localEnd = tn.nodeValue.length;
      if (localStart >= localEnd) continue;
      // P1-1：文本节点内切点同样必须为 UTF-16 安全边界；否则视为真实失败，整批回滚，绝不拆组合字符。
      if (!isSafeBoundary(tn.nodeValue, localStart) || !isSafeBoundary(tn.nodeValue, localEnd)) return false;
      if (localEnd < tn.nodeValue.length) tn.splitText(localEnd);
      var mid = localStart > 0 ? tn.splitText(localStart) : tn;
      var mark = document.createElement('mark');
      mark.className = 'xzs-hl';
      mark.setAttribute('data-xzs-c', seg.c);
      mark.setAttribute('data-xzs-n', seg.n === 1 ? '1' : '0');
      mark.setAttribute('data-xzs-k', seg.k);
      mid.parentNode.insertBefore(mark, mid);
      mark.appendChild(mid);
    }
    return true;
  }

  function isValidKeyList(keys) {
    if (typeof keys !== 'string' || keys.length < 1 || keys.length > 8192) return false;
    var parts = keys.split(',');
    if (parts.length > 500) return false;
    for (var i = 0; i < parts.length; i++) {
      if (!/^[A-Za-z0-9_]{1,24}$/.test(parts[i])) return false;
    }
    return true;
  }

  function visibleSpan(doc, s, e) {
    var first = s;
    while (first < e && doc.starts[first] < 0) first++;
    var last = e - 1;
    while (last >= first && doc.starts[last] < 0) last--;
    if (first > last) return null;
    var rawS = doc.starts[first];
    var rawE = doc.ends[last];
    if (rawS < 0 || rawE < 0 || rawE <= rawS) return null;
    return { rawS: rawS, rawE: rawE };
  }

  function isVirtualOnlySegment(doc, s, e) {
    for (var i = s; i < e; i++) {
      if (doc.starts[i] >= 0) return false;
    }
    return true;
  }

  function applySegments(jsonStr, expectLen, expectFp) {
    if (typeof jsonStr !== 'string' || jsonStr.length > 2097152) {
      return { ok: false, painted: 0, docLen: 0, fp: '', segCount: 0, failed: 0, reason: 'bad_input' };
    }
    var segs;
    try {
      segs = JSON.parse(jsonStr);
    } catch (e) {
      return { ok: false, painted: 0, docLen: 0, fp: '', segCount: 0, failed: 0, reason: 'json' };
    }
    if (!segs || typeof segs.length !== 'number' || segs.length > 4000) {
      return { ok: false, painted: 0, docLen: 0, fp: '', segCount: 0, failed: 0, reason: 'segments' };
    }
    var pre = buildDoc();
    if (!pre.rootFound) {
      return { ok: false, painted: 0, docLen: 0, fp: '', segCount: 0, failed: 0, reason: 'root_missing' };
    }
    var valid = [];
    for (var i = 0; i < segs.length; i++) {
      var g = segs[i];
      if (!g || typeof g !== 'object') {
        return { ok: false, painted: 0, docLen: pre.norm.length, fp: pre.fp, segCount: segs.length, failed: segs.length, reason: 'shape' };
      }
      var s = g.s;
      var e = g.e;
      var c = g.c;
      var n = g.n;
      var k = g.k;
      if (typeof s !== 'number' || typeof e !== 'number' || s !== Math.floor(s) || e !== Math.floor(e)) {
        return { ok: false, painted: 0, docLen: pre.norm.length, fp: pre.fp, segCount: segs.length, failed: segs.length, reason: 'shape' };
      }
      if (s < 0 || e > pre.norm.length || s >= e) {
        return { ok: false, painted: 0, docLen: pre.norm.length, fp: pre.fp, segCount: segs.length, failed: segs.length, reason: 'range' };
      }
      if (typeof c !== 'string' || !COLORS[c]) {
        return { ok: false, painted: 0, docLen: pre.norm.length, fp: pre.fp, segCount: segs.length, failed: segs.length, reason: 'color' };
      }
      if (n !== 0 && n !== 1) {
        return { ok: false, painted: 0, docLen: pre.norm.length, fp: pre.fp, segCount: segs.length, failed: segs.length, reason: 'note' };
      }
      if (!isValidKeyList(k)) {
        return { ok: false, painted: 0, docLen: pre.norm.length, fp: pre.fp, segCount: segs.length, failed: segs.length, reason: 'keys' };
      }
      valid.push({ s: s, e: e, c: c, n: n, k: k });
    }
    if (typeof expectLen === 'number' && pre.norm.length !== expectLen) {
      invalidateMarks();
      return {
        ok: false, painted: 0, skipped: 0, docLen: pre.norm.length, fp: pre.fp,
        segCount: valid.length, failed: valid.length, reason: 'stale_len'
      };
    }
    if (typeof expectFp === 'string' && expectFp.length > 0 && pre.fp !== expectFp) {
      invalidateMarks();
      return {
        ok: false, painted: 0, skipped: 0, docLen: pre.norm.length, fp: pre.fp,
        segCount: valid.length, failed: valid.length, reason: 'stale_fp'
      };
    }
    valid.sort(function (a, b) {
      if (a.s !== b.s) return b.s - a.s;
      return b.e - a.e;
    });
    beginSelfRender();
    try {
      // 只有内容指纹与本次定位快照一致时才移除旧标记；随后以合并后的文本节点重新建表。
      if (contentRoot().querySelectorAll('mark.xzs-hl').length > 0) unwrapMarks();
      var doc = buildDoc();
      if (!doc.rootFound) {
        clearAppliedVersion();
        return { ok: false, painted: 0, skipped: 0, docLen: 0, fp: '', segCount: valid.length, failed: valid.length, reason: 'root_missing' };
      }
      if (doc.norm.length !== pre.norm.length || doc.fp !== pre.fp) {
        clearAppliedVersion();
        return {
          ok: false, painted: 0, skipped: 0, docLen: doc.norm.length, fp: doc.fp,
          segCount: valid.length, failed: valid.length, reason: 'stale_fp'
        };
      }
      var painted = 0;
      var skipped = 0;
      var failed = 0;
      for (var j = 0; j < valid.length; j++) {
        var seg = valid[j];
        // P1-1：分段端点必须是 UTF-16 安全边界；不安全按真实失败处理（整批回滚）。
        if (!isSafeBoundary(doc.norm, seg.s) || !isSafeBoundary(doc.norm, seg.e)) {
          failed++;
          continue;
        }
        // P1-2：与 Kotlin 同一规则排除无可见字符的纯虚拟换行原子段（不计失败，也不着色）。
        if (isVirtualOnlySegment(doc, seg.s, seg.e)) {
          skipped++;
          continue;
        }
        var span = visibleSpan(doc, seg.s, seg.e);
        if (!span) {
          failed++;
          continue;
        }
        var domStart = rawToDomStart(doc, span.rawS);
        var domEnd = rawToDomEnd(doc, span.rawE);
        try {
          if (wrapRange(doc, domStart, domEnd, seg)) painted++;
          else failed++;
        } catch (err) {
          failed++;
        }
      }
      if (failed > 0) {
        // P1-2：发生真实渲染失败时回滚全部已画标记，绝不留可见但不可交互的死色块。
        try { unwrapMarks(); } catch (e) {}
        clearAppliedVersion();
        return {
          ok: false, painted: 0, skipped: skipped, docLen: doc.norm.length, fp: doc.fp,
          segCount: valid.length, failed: failed, reason: 'partial'
        };
      }
      _appliedFp = doc.fp;
      _appliedLen = doc.norm.length;
      return {
        ok: true,
        painted: painted,
        skipped: skipped,
        docLen: doc.norm.length,
        fp: doc.fp,
        segCount: valid.length,
        failed: 0,
        reason: 'ok'
      };
    } finally {
      endSelfRender();
    }
  }

  function extractDoc() {
    var doc = buildDoc();
    if (!doc.rootFound) return { ok: false, rootFound: false, textLen: 0, normText: '', fp: '' };
    if (doc.norm.length > 2097152) {
      return { ok: false, rootFound: true, textLen: doc.norm.length, normText: '', fp: '', tooLarge: true };
    }
    return { ok: true, rootFound: true, textLen: doc.norm.length, normText: doc.norm, fp: doc.fp };
  }

  function docVersion() {
    var doc = buildDoc();
    if (!doc.rootFound) return { ok: false, rootFound: false, len: 0, fp: '', appliedFp: _appliedFp, appliedLen: _appliedLen };
    return { ok: true, rootFound: true, len: doc.norm.length, fp: doc.fp, appliedFp: _appliedFp, appliedLen: _appliedLen };
  }

  function consumeLastTap() {
    var t = _lastTap;
    _lastTap = null;
    if (!t) return { ok: false, keys: [], linkHref: null, trusted: false, ageMs: -1 };
    var age = (new Date()).getTime() - t.time;
    return { ok: true, keys: t.keys, linkHref: t.linkHref, trusted: t.trusted, ageMs: age, fp: t.fp || '' };
  }

  function scrollToKey(keyStr, expectFp) {
    if (typeof keyStr !== 'string' || !/^[A-Za-z0-9_]{1,24}$/.test(keyStr)) {
      return { ok: false, found: false, stale: false, fp: '' };
    }
    var root = contentRoot();
    if (!root) return { ok: false, found: false, stale: true, fp: '' };
    var doc = buildDoc();
    if (!doc.rootFound) return { ok: false, found: false, stale: true, fp: '' };
    var expected = (typeof expectFp === 'string' && expectFp.length > 0) ? expectFp : _appliedFp;
    if (!expected || doc.fp !== expected || (_appliedLen > 0 && doc.norm.length !== _appliedLen)) {
      // P0-1：DOM 正文版本/指纹与键表所依据的版本失配时，绝不用旧键错跳；先失效并交原生重算。
      invalidateMarks();
      return { ok: false, found: false, stale: true, fp: doc.fp };
    }
    var marks = root.querySelectorAll('mark.xzs-hl');
    var hits = [];
    for (var i = 0; i < marks.length; i++) {
      var k = marks[i].getAttribute('data-xzs-k') || '';
      var parts = k.split(',');
      for (var j = 0; j < parts.length; j++) {
        if (parts[j] === keyStr) {
          hits.push(marks[i]);
          break;
        }
      }
    }
    if (hits.length === 0) return { ok: true, found: false, stale: false, fp: doc.fp };
    var first = hits[0];
    try {
      var rect = first.getBoundingClientRect();
      var y = (window.pageYOffset || document.documentElement.scrollTop || 0) + rect.top - 72;
      if (y < 0) y = 0;
      try {
        // 直接定位保证目标首段稳定落在视口顶 ~72px，避免平滑滚动在长文/WebView 中被节流或中途停止
        window.scrollTo(0, y);
      } catch (e) {
        try {
          window.scrollTo({ top: y });
        } catch (e2) {}
      }
    } catch (e) {}
    for (var m = 0; m < hits.length; m++) {
      (function (el) {
        try {
          el.classList.add('xzs-flash');
        } catch (e) {}
        setTimeout(function () {
          try {
            el.classList.remove('xzs-flash');
          } catch (e) {}
        }, 1200);
      })(hits[m]);
    }
    return { ok: true, found: true, stale: false, fp: doc.fp };
  }

  function clearSelection() {
    try {
      var sel = window.getSelection ? window.getSelection() : null;
      if (sel) {
        if (sel.removeAllRanges) sel.removeAllRanges();
        if (sel.removeRange && sel.rangeCount > 0) sel.removeAllRanges();
      }
      _lastSelectionActive = false;
      _lastTap = null;
      return { ok: true };
    } catch (e) {
      return { ok: false };
    }
  }

  function stopWatch() {
    if (_obsDebounce) {
      clearTimeout(_obsDebounce);
      _obsDebounce = null;
    }
    if (_observer) {
      try {
        _observer.disconnect();
      } catch (e) {}
      _observer = null;
    }
    if (_rootObserver) {
      try {
        _rootObserver.disconnect();
      } catch (e) {}
      _rootObserver = null;
    }
    _watchedRoot = null;
  }

  // 正文变更观察器：任何外部变更（含 <mark> 内文本节点原位改字）立即失效旧标记并清版本。
  function installContentObserver(root) {
    if (!root || !window.MutationObserver) return false;
    if (_observer) {
      try {
        _observer.disconnect();
      } catch (e) {}
      _observer = null;
    }
    _watchedRoot = root;
    try {
      _observer = new MutationObserver(function (muts) {
        if (_selfRender > 0) return;
        var relevant = false;
        for (var i = 0; i < muts.length; i++) {
          if (muts[i] && muts[i].type) {
            relevant = true;
            break;
          }
        }
        if (!relevant) return;
        // P0-1：任何外部正文变更（包括 <mark> 内部文本节点原位改字）都立即失效旧标记与已应用版本，
        // 不再盲目忽略 mark 内部变化；自身渲染只通过 _selfRender 标志与 takeRecords 屏蔽。
        invalidateMarks();
        if (_obsDebounce) clearTimeout(_obsDebounce);
        _obsDebounce = setTimeout(function () {
          _obsDebounce = null;
          signal('dom_mutated');
        }, 120);
      });
      _observer.observe(root, { childList: true, subtree: true, characterData: true });
      return true;
    } catch (e) {
      stopWatch();
      return false;
    }
  }

  // 根身份追踪：在稳定祖先（documentElement，childList+subtree，不含 characterData 以免过噪）
  // 监听 #js_content 引用被整体替换（replaceWith(cloneNode(true))）。根替换发生在旧根父级，
  // 旧正文观察器不会触发，必须由此追踪器捕获并重绑到新根。
  function installRootObserver() {
    if (_rootObserver || !window.MutationObserver) return false;
    var anchor = document.documentElement || document.body;
    if (!anchor) return false;
    try {
      _rootObserver = new MutationObserver(function () {
        if (_selfRender > 0) return;
        var cur = contentRoot();
        if (cur === _watchedRoot) return;
        handleRootChanged(cur);
      });
      _rootObserver.observe(anchor, { childList: true, subtree: true });
      return true;
    } catch (e) {
      return false;
    }
  }

  // 根节点被整体替换：解绑旧正文观察器、失效旧键表与克隆带入的 <mark>、重绑新根并主动触发重算。
  function handleRootChanged(newRoot) {
    if (_observer) {
      try {
        _observer.disconnect();
      } catch (e) {}
      _observer = null;
    }
    _watchedRoot = null;
    // 失效当前文档内（克隆带入的）旧 mark，并清空已应用版本与点击缓存。
    invalidateMarks();
    if (newRoot) installContentObserver(newRoot);
    if (_obsDebounce) clearTimeout(_obsDebounce);
    _obsDebounce = setTimeout(function () {
      _obsDebounce = null;
      signal('dom_mutated');
    }, 120);
  }

  function setWatchMutations(on) {
    if (!on) {
      stopWatch();
      return { ok: true };
    }
    if (!window.MutationObserver) return { ok: false };
    var root = contentRoot();
    if (!root) return { ok: false };
    if (!installContentObserver(root)) return { ok: false };
    installRootObserver();
    return { ok: true };
  }

  function unwrapCloneMark(cloneMark) {
    var parent = cloneMark.parentNode;
    if (!parent) return;
    while (cloneMark.firstChild) parent.insertBefore(cloneMark.firstChild, cloneMark);
    parent.removeChild(cloneMark);
  }

  function mirrorClean(live, clone) {
    if (!live || !clone) return;
    if (live.nodeType !== 1) return;
    var tag = live.tagName ? live.tagName.toUpperCase() : '';
    var cls = live.className;
    if (cls && typeof cls === 'object' && cls.baseVal) cls = cls.baseVal;
    if (tag === 'MARK' && (' ' + String(cls || '') + ' ').indexOf(' xzs-hl ') >= 0) {
      var liveKids = live.childNodes;
      var cloneKids = clone.childNodes;
      var pairs = [];
      var i;
      for (i = 0; i < liveKids.length && i < cloneKids.length; i++) pairs.push([liveKids[i], cloneKids[i]]);
      for (i = 0; i < pairs.length; i++) mirrorClean(pairs[i][0], pairs[i][1]);
      unwrapCloneMark(clone);
      return;
    }
    var lc = live.childNodes;
    var cc = clone.childNodes;
    var pairList = [];
    var k;
    for (k = 0; k < lc.length && k < cc.length; k++) pairList.push([lc[k], cc[k]]);
    for (k = 0; k < pairList.length; k++) {
      var ln = pairList[k][0];
      var cn = pairList[k][1];
      if (ln.nodeType !== 1) continue;
      if (isExcluded(ln)) {
        if (cn.parentNode) cn.parentNode.removeChild(cn);
        continue;
      }
      mirrorClean(ln, cn);
    }
  }

  function captureSnapshotHtml() {
    var root = contentRoot();
    if (!root) return { ok: false, title: '', html: '' };
    var title = '';
    try {
      var titleEl = document.querySelector('#activity-name');
      if (titleEl && titleEl.textContent) title = String(titleEl.textContent).replace(/\s+/g, ' ').trim();
      if (!title && document.title) title = String(document.title).trim();
    } catch (e) {}
    try {
      var clone = root.cloneNode(true);
      mirrorClean(root, clone);
      var html = clone.innerHTML || '';
      if (html.length > 4194304) return { ok: false, title: title, html: '' };
      return { ok: true, title: title, html: html };
    } catch (e) {
      return { ok: false, title: title, html: '' };
    }
  }

  function hasActiveSelection() {
    var root = contentRoot();
    if (!root) return false;
    var sel = window.getSelection ? window.getSelection() : null;
    if (!sel || sel.rangeCount === 0 || sel.isCollapsed) return false;
    var r = sel.getRangeAt(0);
    if (!isNodeInside(r.startContainer, root) || !isNodeInside(r.endContainer, root)) return false;
    var text = sel.toString ? sel.toString() : '';
    return /\S/.test(text);
  }

  function onSelectionChange() {
    if (_selChangedTimer) clearTimeout(_selChangedTimer);
    if (_selClearedTimer) clearTimeout(_selClearedTimer);
    var active = hasActiveSelection();
    if (active) {
      _lastSelectionActive = true;
      _selChangedTimer = setTimeout(function () {
        _selChangedTimer = null;
        if (hasActiveSelection()) signal('sel_changed');
      }, 150);
    } else if (_lastSelectionActive) {
      _selClearedTimer = setTimeout(function () {
        _selClearedTimer = null;
        if (!hasActiveSelection()) {
          _lastSelectionActive = false;
          signal('sel_cleared');
        }
      }, 80);
    }
  }

  function onClickCapture(ev) {
    if (!ev || ev.isTrusted !== true) return;
    if (hasActiveSelection()) return;
    var target = ev.target;
    if (target && target.nodeType === 3) target = target.parentNode;
    var mark = findMarkAncestor(target);
    if (!mark) return;
    // P0-1：点击前校验当前 DOM 版本与已应用版本一致；失配则失效标记并通知原生重算，绝不按旧键错显。
    var doc = buildDoc();
    if (!doc.rootFound) return;
    if (!_appliedFp || doc.fp !== _appliedFp || (_appliedLen > 0 && doc.norm.length !== _appliedLen)) {
      invalidateMarks();
      signal('dom_mutated');
      return;
    }
    var rawKeys = mark.getAttribute('data-xzs-k') || '';
    if (!isValidKeyList(rawKeys)) return;
    var linkHref = null;
    var a = findAncestorTag(target, 'A');
    if (!a) a = findAncestorTag(mark, 'A');
    if (a && typeof a.href === 'string' && /^https?:\/\//i.test(a.href)) linkHref = a.href;
    _lastTap = {
      keys: rawKeys.split(','),
      linkHref: linkHref,
      trusted: true,
      time: (new Date()).getTime(),
      fp: _appliedFp
    };
    try {
      ev.preventDefault();
      if (ev.stopPropagation) ev.stopPropagation();
      if (ev.stopImmediatePropagation) ev.stopImmediatePropagation();
    } catch (e) {}
    signal('mark_tap');
  }

  function onSelectStart(ev) {
    try {
      var root = contentRoot();
      if (!root || !ev || !ev.target) return;
      var t = ev.target;
      if (isNodeInside(t, root)) {
        if (ev.stopPropagation) ev.stopPropagation();
      }
    } catch (e) {}
  }

  document.addEventListener('selectionchange', onSelectionChange, false);
  window.addEventListener('click', onClickCapture, true);
  window.addEventListener('selectstart', onSelectStart, true);

  window.__xzsHL = {
    version: 1,
    extractDoc: extractDoc,
    docVersion: docVersion,
    captureSelection: captureSelection,
    applySegments: applySegments,
    clearMarks: clearMarks,
    consumeLastTap: consumeLastTap,
    scrollToKey: scrollToKey,
    clearSelection: clearSelection,
    setWatchMutations: setWatchMutations,
    captureSnapshotHtml: captureSnapshotHtml
  };
  return 'installed';
})()
    """.trimIndent()
}
