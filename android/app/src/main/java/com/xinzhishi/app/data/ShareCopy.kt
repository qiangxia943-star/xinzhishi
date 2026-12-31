package com.xinzhishi.app.data

/** 品牌与默认分享文案（统一出口，便于单测校验品牌名） */
object ShareCopy {
    const val BRAND = "微信公众号科研"

    fun articleShareText(title: String, url: String): String {
        val t = title.trim().ifBlank { "微信公众号文章" }
        val u = url.trim()
        return if (u.isEmpty()) "【$BRAND】$t" else "【$BRAND】$t\n$u"
    }
}
