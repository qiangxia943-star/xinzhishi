package com.xinzhishi.app.data

/**
 * 推荐卡「已收藏」标记（recommendations.imported_to_library）与收藏库真实状态的同步 SQL 策略：
 * 以「收藏库 articles 中是否存在同 URL 文章」为唯一事实来源，存在标记为 1，否则复位为 0。
 *
 * 用于：
 * - 兼容 3.0-rc1 升级残留：旧版删除文章未复位推荐标记，读取入口先自愈再返回卡片状态；
 * - 删除文章后复位标记；
 * - 撤销删除恢复文章后重新恢复标记。
 */
object RecommendImportedSync {
    const val URL_EXISTS_SQL =
        "EXISTS (SELECT 1 FROM articles a WHERE a.url = recommendations.url)"

    private const val DESIRED_SQL = "CASE WHEN $URL_EXISTS_SQL THEN 1 ELSE 0 END"

    /** 全表同步：仅更新与收藏库真实状态不一致的行 */
    const val SYNC_ALL_SQL =
        "UPDATE recommendations SET imported_to_library = $DESIRED_SQL " +
            "WHERE imported_to_library != $DESIRED_SQL"

    /** 按 URL 精确同步（绑定参数 1：文章 URL） */
    const val SYNC_BY_URL_SQL = "$SYNC_ALL_SQL AND url = ?"
}
