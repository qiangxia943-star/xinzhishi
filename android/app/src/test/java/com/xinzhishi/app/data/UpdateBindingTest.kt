package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateBindingTest {
    private val sha = "a".repeat(64)

    private fun manifest(
        versionCode: Int = 9,
        versionName: String = "3.0-beta-test",
        apkUrl: String = "app.apk",
    ) = UpdateManifest(
        versionCode = versionCode,
        versionName = versionName,
        apkUrl = apkUrl,
        apkSize = 12_300_000L,
        apkSha256 = sha,
        changelog = "测试清单",
    )

    @Test
    fun checkBindsManifestToCheckedUrlAndComputesDecision() {
        val bound = UpdateManifestBindingPolicy.bindAfterCheck(
            inputUrl = " http://10.0.2.2:8786 ",
            manifest = manifest(versionCode = 9),
            currentVersionCode = 8,
        )!!
        assertEquals("http://10.0.2.2:8786", bound.checkedBaseUrl)
        assertEquals("http://10.0.2.2:8786", bound.checkedInput)
        assertEquals(UpdateDecision.UPDATE_AVAILABLE, bound.decision)
        assertEquals("http://10.0.2.2:8786", UpdateManifestBindingPolicy.downloadBaseUrl(bound))

        // 缺省协议自动补 http://
        val bound2 = UpdateManifestBindingPolicy.bindAfterCheck("10.0.2.2:8786", manifest(versionCode = 8), 8)!!
        assertEquals("http://10.0.2.2:8786", bound2.checkedBaseUrl)
        assertEquals("10.0.2.2:8786", bound2.checkedInput)
        assertEquals(UpdateDecision.UP_TO_DATE, bound2.decision)

        val bound3 = UpdateManifestBindingPolicy.bindAfterCheck("http://10.0.2.2:8786", manifest(versionCode = 7), 8)
        assertEquals(UpdateDecision.OLDER, bound3!!.decision)

        // 非法地址无法绑定清单
        assertNull(UpdateManifestBindingPolicy.bindAfterCheck("", manifest(), 8))
        assertNull(UpdateManifestBindingPolicy.bindAfterCheck("   ", manifest(), 8))
        assertNull(UpdateManifestBindingPolicy.bindAfterCheck("http://", manifest(), 8))
        assertNull(UpdateManifestBindingPolicy.bindAfterCheck("http://user:pw@10.0.2.2:8786", manifest(), 8))
    }

    @Test
    fun editingDeliveryUrlImmediatelyInvalidatesOldManifestAndDownloadBinding() {
        val bound = UpdateManifestBindingPolicy.bindAfterCheck(
            inputUrl = "http://10.0.2.2:8786",
            manifest = manifest(),
            currentVersionCode = 8,
        )!!
        // 未编辑：绑定有效
        assertTrue(UpdateManifestBindingPolicy.remainsValid(bound, "http://10.0.2.2:8786"))
        assertTrue(UpdateManifestBindingPolicy.remainsValid(bound, "  http://10.0.2.2:8786  "))
        // 手动改址（端口 / 主机 / 路径 / 协议 / 任意编辑）：原清单与已下载状态立即作废
        assertFalse(UpdateManifestBindingPolicy.remainsValid(bound, "http://10.0.2.2:8787"))
        assertFalse(UpdateManifestBindingPolicy.remainsValid(bound, "http://10.0.2.2:8786/"))
        assertFalse(UpdateManifestBindingPolicy.remainsValid(bound, "http://127.0.0.1:8786"))
        assertFalse(UpdateManifestBindingPolicy.remainsValid(bound, "https://10.0.2.2:8786"))
        assertFalse(UpdateManifestBindingPolicy.remainsValid(bound, "http://10.0.2.2:87860"))
        assertFalse(UpdateManifestBindingPolicy.remainsValid(bound, ""))
        // 清单已作废（null）时不认为有效
        assertFalse(UpdateManifestBindingPolicy.remainsValid(null, "http://10.0.2.2:8786"))

        // 下载永远使用检查时绑定的 URL，而非编辑后的输入值
        val editedInput = "http://10.0.2.2:8787"
        assertEquals("http://10.0.2.2:8786", UpdateManifestBindingPolicy.downloadBaseUrl(bound))
        assertEquals(
            "http://10.0.2.2:8786/app.apk",
            UpdatePolicy.resolveApkUrl(UpdateManifestBindingPolicy.downloadBaseUrl(bound), bound.manifest.apkUrl),
        )
        // 若误把编辑后的地址当清单源，apk 会解析到另一台服务器；绑定策略确保不会发生
        assertFalse(
            UpdatePolicy.resolveApkUrl(editedInput, bound.manifest.apkUrl) ==
                UpdatePolicy.resolveApkUrl(UpdateManifestBindingPolicy.downloadBaseUrl(bound), bound.manifest.apkUrl),
        )
    }

    @Test
    fun brandCopyAndModelsCarryWeChatResearchBranding() {
        assertEquals("微信公众号科研", ShareCopy.BRAND)
        val share = ShareCopy.articleShareText("K-MnO₂ 缺陷工程", "https://mp.weixin.qq.com/s/demo")
        assertEquals("【微信公众号科研】K-MnO₂ 缺陷工程\nhttps://mp.weixin.qq.com/s/demo", share)
        assertEquals("【微信公众号科研】微信公众号文章", ShareCopy.articleShareText("  ", ""))
        assertEquals("【微信公众号科研】标题", ShareCopy.articleShareText("标题", "  "))

        // item_type 枚举与 DB 默认值一致（Phase A 文章，预留 PDF / Word / 视频）
        assertEquals(4, ItemType.entries.size)
        assertEquals(ItemType.ARTICLE, ItemType.fromKey(null))
        assertEquals(ItemType.ARTICLE, ItemType.fromKey(""))
        assertEquals(ItemType.ARTICLE, ItemType.fromKey("article"))
        assertEquals(ItemType.ARTICLE, ItemType.fromKey("unknown-type"))
        assertEquals(ItemType.PDF, ItemType.fromKey("PDF"))
        assertEquals(ItemType.WORD, ItemType.fromKey("word"))
        assertEquals(ItemType.VIDEO, ItemType.fromKey("video"))
        assertEquals("article", ItemType.ARTICLE.key)
        assertEquals("图文", ItemType.ARTICLE.badge)

        // 首页视图偏好：默认横条，可切换卡片并记住
        assertEquals(LibraryViewMode.LIST, LibraryViewMode.DEFAULT_MODE)
        assertEquals(LibraryViewMode.LIST, LibraryViewMode.fromKey(null))
        assertEquals(LibraryViewMode.LIST, LibraryViewMode.fromKey("bogus"))
        assertEquals(LibraryViewMode.LIST, LibraryViewMode.fromKey("list"))
        assertEquals(LibraryViewMode.CARD, LibraryViewMode.fromKey("CARD"))
        assertEquals("横条", LibraryViewMode.LIST.label)
        assertEquals("卡片", LibraryViewMode.CARD.label)
    }
}
