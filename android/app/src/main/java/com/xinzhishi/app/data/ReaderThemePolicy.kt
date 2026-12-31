package com.xinzhishi.app.data

/**
 * 阅读页 WebView 深色正文主题策略（v3.2.1）：
 * - 不依赖网页自身是否适配 prefers-color-scheme: dark；
 * - 通过 `html.xzs-dark` 作用域注入 CSS，只覆盖配色/背景，不动图片、视频、Canvas、SVG 等媒体内容；
 * - 浅色主题移除 style 与 class，恢复网页原样式；
 * - 保留代码块、表格、引用块的可读层级。
 */
object ReaderThemePolicy {
    const val STYLE_ID = "xzs-reader-dark"
    const val DARK_CLASS = "xzs-dark"

    const val DARK_BG = "#0C0D10"
    const val DARK_SURFACE = "#16181D"
    const val DARK_TEXT = "#E6E9EE"
    const val DARK_LINK = "#3FD9C6"
    const val DARK_BORDER = "#3A434F"

    const val LIGHT_BG = "#F5F6F8"

    val DARK_CSS: String = """
html.xzs-dark { color-scheme: dark; }
html.xzs-dark, html.xzs-dark body {
  background-color: #0C0D10 !important;
  background-image: none !important;
  color: #E6E9EE !important;
}
html.xzs-dark body :where(:not(img):not(video):not(canvas):not(svg):not(iframe):not(svg *):not(.xzs-hl)) {
  color: #E6E9EE !important;
}
html.xzs-dark body :where(:not(img):not(video):not(canvas):not(svg):not(iframe):not(pre):not(code):not(table):not(thead):not(tbody):not(tr):not(td):not(th):not(.xzs-hl)) {
  background-color: transparent !important;
  box-shadow: none !important;
}
html.xzs-dark body a, html.xzs-dark body a * {
  color: #3FD9C6 !important;
}
html.xzs-dark body pre, html.xzs-dark body pre *, html.xzs-dark body code, html.xzs-dark body code * {
  background-color: #16181D !important;
  color: #E6E9EE !important;
}
html.xzs-dark body table, html.xzs-dark body thead, html.xzs-dark body tbody,
html.xzs-dark body tr, html.xzs-dark body td, html.xzs-dark body th {
  background-color: transparent !important;
  color: #E6E9EE !important;
  border-color: #3A434F !important;
}
html.xzs-dark body blockquote {
  background-color: #16181D !important;
  border-left-color: #3FD9C6 !important;
}
html.xzs-dark body img, html.xzs-dark body video, html.xzs-dark body canvas,
html.xzs-dark body svg, html.xzs-dark body iframe {
  filter: none !important;
}
    """.trimIndent()

    /** 将任意文本转成 JS 双引号字符串字面量。 */
    fun jsStringLiteral(text: String): String {
        val sb = StringBuilder(text.length + 16)
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                else -> sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** 注入/切换深色正文 CSS 的幂等 JS（单行、无外部依赖）。 */
    fun applyScript(dark: Boolean): String {
        return if (dark) {
            "(function(){try{var id='" + STYLE_ID + "';var s=document.getElementById(id);" +
                "if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}" +
                "s.textContent=" + jsStringLiteral(DARK_CSS) + ";" +
                "document.documentElement.classList.add('" + DARK_CLASS + "');return 'dark';}catch(e){return 'err:'+e;}})()"
        } else {
            "(function(){try{var s=document.getElementById('" + STYLE_ID + "');if(s&&s.parentNode)s.parentNode.removeChild(s);" +
                "document.documentElement.classList.remove('" + DARK_CLASS + "');return 'light';}catch(e){return 'err:'+e;}})()"
        }
    }

    /** WebView 容器底色（页面加载前/透明区域与主题一致，避免白闪）。 */
    fun webViewBackgroundArgb(dark: Boolean): Int =
        if (dark) 0xFF0C0D10.toInt() else 0xFFF5F6F8.toInt()
}
