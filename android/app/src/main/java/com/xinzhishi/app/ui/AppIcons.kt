package com.xinzhishi.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** 额外图标（不引入体积庞大的 material-icons-extended） */
object AppIcons {
    private fun build(name: String, pathData: String): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = PathParser().parsePathString(pathData).toNodes(),
                fill = SolidColor(Color.Black),
            )
        }.build()
    }

    val Folder: ImageVector by lazy {
        build(
            "Folder",
            "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z",
        )
    }

    val FolderOpen: ImageVector by lazy {
        build(
            "FolderOpen",
            "M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zm0 12H4V8h16v10z",
        )
    }

    val MoreHoriz: ImageVector by lazy {
        build(
            "MoreHoriz",
            "M6 10c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm12 0c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm-6 0c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z",
        )
    }

    val Link: ImageVector by lazy {
        build(
            "Link",
            "M3.9 12c0-1.71 1.39-3.1 3.1-3.1h4V7H7c-2.76 0-5 2.24-5 5s2.24 5 5 5h4v-1.9H7c-1.71 0-3.1-1.39-3.1-3.1zM8 13h8v-2H8v2zm9-6h-4v1.9h4c1.71 0 3.1 1.39 3.1 3.1s-1.39 3.1-3.1 3.1h-4V17h4c2.76 0 5-2.24 5-5s-2.24-5-5-5z",
        )
    }

    val StarOutline: ImageVector by lazy {
        build(
            "StarOutline",
            "M22 9.24l-7.19-.62L12 2 9.19 8.63 2 9.24l5.46 4.73L5.82 21 12 17.27 18.18 21l-1.63-7.03L22 9.24zM12 15.4l-3.76 2.27 1-4.28-3.32-2.88 4.38-.38L12 6.1l1.71 4.04 4.38.38-3.32 2.88 1 4.28L12 15.4z",
        )
    }

    val Edit: ImageVector by lazy {
        build(
            "Edit",
            "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04a.996.996 0 000-1.41l-2.34-2.34a.996.996 0 00-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z",
        )
    }

    val Label: ImageVector by lazy {
        build(
            "Label",
            "M17.63 5.84C17.27 5.33 16.67 5 16 5L5 5.01C3.9 5.01 3 5.9 3 7v10c0 1.1.9 1.99 2 1.99L16 19c.67 0 1.27-.33 1.63-.84L22 12l-4.37-6.16z",
        )
    }

    val Undo: ImageVector by lazy {
        build(
            "Undo",
            "M12.5 8c-2.65 0-4.15.99-6 2.6L5 7v9h9l-3.62-3.62c1.39-1.16 3.16-1.88 5.12-1.88 3.54 0 6.55 2.31 7.6 5.5l2.37-.78C21.08 11.03 17.15 8 12.5 8z",
        )
    }

    /** 时间线（日历） */
    val Timeline: ImageVector by lazy {
        build(
            "Timeline",
            "M9 11H7v2h2v-2zm4 0h-2v2h2v-2zm4 0h-2v2h2v-2zm2-7h-1V2h-2v2H8V2H6v2H5c-1.11 0-1.99.9-1.99 2L3 20c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 16H5V9h14v11z",
        )
    }

    /** 知识星图（星芒星群） */
    val StarMap: ImageVector by lazy {
        build(
            "StarMap",
            "M19 9l1.25-2.75L23 5l-2.75-1.25L19 1l-1.25 2.75L15 5l2.75 1.25L19 9zm-7.5.5L9 4 6.5 9.5 1 12l5.5 2.5L9 20l2.5-5.5L17 12l-5.5-2.5zM19 15l-1.25 2.75L15 19l2.75 1.25L19 23l1.25-2.75L23 19l-2.75-1.25L19 15z",
        )
    }

    /** 我的（人物） */
    val Profile: ImageVector by lazy {
        build(
            "Profile",
            "M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z",
        )
    }

    /** 每日推荐（指南针 / 探索） */
    val Compass: ImageVector by lazy {
        build(
            "Compass",
            "M12 10.9c-.61 0-1.1.49-1.1 1.1s.49 1.1 1.1 1.1 1.1-.49 1.1-1.1-.49-1.1-1.1-1.1zM12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm2.19 12.19L6 18l3.81-8.19L18 6l-3.81 8.19z",
        )
    }

    /** 收藏（书签） */
    val Bookmark: ImageVector by lazy {
        build(
            "Bookmark",
            "M17 3H7c-1.1 0-1.99.9-1.99 2L5 21l7-3 7 3V5c0-1.1-.9-2-2-2z",
        )
    }

    /** AI 帮读 / 星芒 */
    val Sparkle: ImageVector by lazy {
        build(
            "Sparkle",
            "M19 9l1.25-2.75L23 5l-2.75-1.25L19 1l-1.25 2.75L15 5l2.75 1.25L19 9zm-7.5.5L9 4 6.5 9.5 1 12l5.5 2.5L9 20l2.5-5.5L17 12l-5.5-2.5zM19 15l-1.25 2.75L15 19l2.75 1.25L19 23l1.25-2.75L23 19l-2.75-1.25L19 15z",
        )
    }

    /** 金句引号 */
    val Quote: ImageVector by lazy {
        build(
            "Quote",
            "M6 17h3l2-4V7H5v6h3zm8 0h3l2-4V7h-6v6h3z",
        )
    }

    /** 发送提问 */
    val Send: ImageVector by lazy {
        build(
            "Send",
            "M2.01 21L23 12 2.01 3 2 10l15 2-15 2z",
        )
    }

    /** 本地升级 / 下载 */
    val Download: ImageVector by lazy {
        build(
            "Download",
            "M19 9h-4V3H9v6H5l7 7 7-7zM5 18v2h14v-2H5z",
        )
    }

    /** 分享 */
    val Share: ImageVector by lazy {
        build(
            "Share",
            "M18 16.08c-.76 0-1.44.3-1.96.77L8.91 12.7c.05-.23.09-.46.09-.7s-.04-.47-.09-.7l7.05-4.11c.54.5 1.25.81 2.04.81 1.66 0 3-1.34 3-3s-1.34-3-3-3-3 1.34-3 3c0 .24.04.47.09.7L8.04 9.81C7.5 9.31 6.79 9 6 9c-1.66 0-3 1.34-3 3s1.34 3 3 3c.79 0 1.5-.31 2.04-.81l7.12 4.16c-.05.21-.08.43-.08.65 0 1.61 1.31 2.92 2.92 2.92s2.92-1.31 2.92-2.92-1.31-2.92-2.92-2.92z",
        )
    }

    /** 时钟 */
    val Clock: ImageVector by lazy {
        build(
            "Clock",
            "M11.99 2C6.47 2 2 6.48 2 12s4.47 10 9.99 10C17.52 22 22 17.52 22 12S17.52 2 11.99 2zM12 20c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8zm.5-13H11v6l5.25 3.15.75-1.23-4.5-2.67z",
        )
    }

    /** 右箭头 */
    val ChevronRight: ImageVector by lazy {
        build(
            "ChevronRight",
            "M10 6L8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z",
        )
    }

    /** 文件 / 文档 */
    val Article: ImageVector by lazy {
        build(
            "Article",
            "M19 3H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2zm-5 14H7v-2h7v2zm3-4H7v-2h10v2zm0-4H7V7h10v2z",
        )
    }

    /** 云 / 局域网 */
    val Cloud: ImageVector by lazy {
        build(
            "Cloud",
            "M19.35 10.04C18.67 6.59 15.64 4 12 4 9.11 4 6.6 5.64 5.35 8.04 2.34 8.36 0 10.91 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96z",
        )
    }

    val Minus: ImageVector by lazy {
        build("Minus", "M19 13H5v-2h14v2z")
    }

    /** 横条列表视图（三条横条） */
    val RowList: ImageVector by lazy {
        build(
            "RowList",
            "M3 5h18v3.2H3V5zm0 5.4h18v3.2H3v-3.2zM3 15.8h18V19H3v-3.2z",
        )
    }

    /** 卡片视图（圆角方卡） */
    val CardSquare: ImageVector by lazy {
        build(
            "CardSquare",
            "M5 3h14c1.1 0 2 .9 2 2v14c0 1.1-.9 2-2 2H5c-1.1 0-2-.9-2-2V5c0-1.1.9-2 2-2zm0 2v14h14V5H5z",
        )
    }

    // -----------------------------------------------------------------------
    // v3.2.0 底部导航 Filled / Outlined 双态图标 + 星图 GraphNodes
    // -----------------------------------------------------------------------

    val BookmarkOutline: ImageVector by lazy {
        build(
            "BookmarkOutline",
            "M17 3H7c-1.1 0-1.99.9-1.99 2L5 21l7-3 7 3V5c0-1.1-.9-2-2-2zm0 15l-5-2.18L7 18V5h10v13z",
        )
    }

    val TimelineOutline: ImageVector by lazy {
        build(
            "TimelineOutline",
            "M19 4h-1V2h-2v2H8V2H6v2H5c-1.11 0-1.99.9-1.99 2L3 20c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zm0 16H5V9h14v11zM5 7V6h14v1H5z",
        )
    }

    val CompassOutline: ImageVector by lazy {
        build(
            "CompassOutline",
            "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8zm3.19-12.19L6 18l3.81-8.19L18 6l-2.81 8.19z",
        )
    }

    /** 知识星图：节点连线（不再与星标 Sparkle 撞图） */
    val GraphNodes: ImageVector by lazy {
        build(
            "GraphNodes",
            "M12 2a4 4 0 100 8 4 4 0 000-8zm-6 11a3 3 0 100 6 3 3 0 000-6zm12 1a3 3 0 100 6 3 3 0 000-6zM10.1 9.2l1.8-1 .9 1.6-1.8 1-.9-1.6zm-2.2 5.2l1.9 1.5-1.2 1.5-1.9-1.5 1.2-1.5zm6.7-1l2.1 2.4-1.5 1.3-2.1-2.4 1.5-1.3z",
        )
    }

    val GraphNodesOutline: ImageVector by lazy {
        build(
            "GraphNodesOutline",
            "M12 4a3 3 0 100 6 3 3 0 000-6zm0 1.6a1.4 1.4 0 110 2.8 1.4 1.4 0 010-2.8zM6 14a2.5 2.5 0 100 5 2.5 2.5 0 000-5zm0 1.5a1 1 0 110 2 1 1 0 010-2zM18 15a2.5 2.5 0 100 5 2.5 2.5 0 000-5zm0 1.5a1 1 0 110 2 1 1 0 010-2zM10.5 9.2l1.7-1 .8 1.5-1.7 1-.8-1.5zm-3.4 4.6l2.1 1.6-1 1.3-2.1-1.6 1-1.3zm7.4-1.1l1.8 2.4-1.3 1-1.8-2.4 1.3-1z",
        )
    }

    val ProfileOutline: ImageVector by lazy {
        build(
            "ProfileOutline",
            "M12 4a4 4 0 100 8 4 4 0 000-8zm0 2a2 2 0 110 4 2 2 0 010-4zm0 6c-3.31 0-6 1.79-7.5 4.2L6 17.5c1.2-1.6 3.3-2.5 6-2.5s4.8.9 6 2.5l1.5-1.3C18 13.79 15.31 12 12 12z",
        )
    }

    val Settings: ImageVector by lazy {
        build(
            "Settings",
            "M19.14 12.94c.04-.3.06-.61.06-.94s-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94L14.4 2.81c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41L9.25 5.35c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z",
        )
    }

    val SettingsOutline: ImageVector by lazy {
        build(
            "SettingsOutline",
            "M12 8.5a3.5 3.5 0 100 7 3.5 3.5 0 000-7zm0 2a1.5 1.5 0 110 3 1.5 1.5 0 010-3zM9.7 3l-.5 2.1c-.5.2-.97.47-1.4.78L5.75 5.3 3.1 9.9l1.7 1.35c-.04.3-.06.5-.06.75s.02.45.06.75L3.1 14.1l2.65 4.6 2.05-.58c.43.31.9.58 1.4.78l.5 2.1h5.3l.5-2.1c.5-.2.97-.47 1.4-.78l2.05.58 2.65-4.6-1.7-1.35c.04-.3.06-.5.06-.75s-.02-.45-.06-.75l1.7-1.35-2.65-4.6-2.05.58c-.43-.31-.9-.58-1.4-.78L15 3H9.7z",
        )
    }

    /** 视频播放 */
    val Play: ImageVector by lazy {
        build("Play", "M8 5v14l11-7z")
    }

    /** 标为未读（空心圆，与已读对勾语义区分） */
    val Unread: ImageVector by lazy {
        build(
            "Unread",
            "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.42 0-8-3.58-8-8s3.58-8 8-8 8 3.58 8 8-3.58 8-8 8z",
        )
    }

    /** 划线高亮与批注入口（荧光笔） */
    val Highlight: ImageVector by lazy {
        build(
            "Highlight",
            "M15 4l5 5-9 9H6v-5l9-9zm-1.41 1.41L9.17 9.83l3 3 4.42-4.42-3-3zM6 17h12v2H6z",
        )
    }
}
