package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class StarGraphTest {
    private fun article(
        id: Long,
        tags: List<String>,
        folderId: Long = 1L,
        starred: Boolean = false,
        createdAt: Long = 1_700_000_000_000L + id * 1000,
        title: String = "文章标题$id",
    ) = Article(
        id = id,
        url = "https://mp.weixin.qq.com/s/s-$id",
        title = title,
        account = "测试号",
        publishTime = createdAt,
        coverPath = null,
        summary = "摘要",
        tags = tags,
        folderId = folderId,
        createdAt = createdAt,
        isStarred = starred,
    )

    private val folders = listOf(
        Folder(1L, "未分类", 0L, 0),
        Folder(2L, "电池", 0L, 1),
        Folder(3L, "表征", 0L, 2),
    )

    private val sampleArticles = listOf(
        article(1L, listOf("锂硫电池", "MnO2"), folderId = 2L, starred = true),
        article(2L, listOf("锂硫电池", "MnO2", "表征"), folderId = 2L),
        article(3L, listOf("固态电池", "表征"), folderId = 3L),
        article(4L, listOf("锂硫电池", "正极"), folderId = 1L),
    )

    @Test
    fun buildsArticleTagFolderNodesWithExpectedIdsAndRadii() {
        val g = StarGraphBuilder.build(sampleArticles, folders, now = 123L)
        assertEquals(123L, g.generatedAt)
        val articles = g.nodes.filter { it.type == StarNodeType.ARTICLE }
        val tags = g.nodes.filter { it.type == StarNodeType.TAG }
        val folderNodes = g.nodes.filter { it.type == StarNodeType.FOLDER }
        assertEquals(4, articles.size)
        assertEquals(5, tags.size) // 锂硫电池、MnO2、表征、固态电池、正极全部保留
        // 文件夹主题节点排除默认「未分类」
        assertEquals(setOf("folder:电池", "folder:表征"), folderNodes.map { it.id }.toSet())
        assertFalse(folderNodes.any { it.id == "folder:未分类" })

        val liS = g.nodeById("tag:锂硫电池")
        assertNotNull(liS)
        assertEquals(3, liS!!.frequency)
        assertTrue(liS.radius > g.nodeById("tag:固态电池")!!.radius) // 频次高半径大
        assertNotNull(g.nodeById("article:1"))
        assertEquals(1L, g.nodeById("article:1")!!.articleId)
        // 星标文章节点略大
        assertTrue(g.nodeById("article:1")!!.radius > g.nodeById("article:2")!!.radius)
    }

    @Test
    fun tagArticleAndFolderEdgesHaveDocumentedWeights() {
        val g = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        val tagEdges = g.edges.filter { it.type == StarEdgeType.TAG_RELATION }
        assertEquals(9, tagEdges.size) // 2 + 3 + 2 + 2
        assertTrue(tagEdges.all { it.weight == StarGraphBuilder.TAG_ARTICLE_WEIGHT && it.weight == 0.6f })
        assertTrue(tagEdges.any { it.from == "tag:锂硫电池" && it.to == "article:1" })
        assertTrue(tagEdges.any { it.from == "tag:MnO2" && it.to == "article:2" })

        val folderEdges = g.edges.filter { it.type == StarEdgeType.FOLDER_RELATION }
        assertEquals(3, folderEdges.size) // article 1/2 在电池、article 3 在表征；article 4 未分类不建边
        assertTrue(folderEdges.all { it.weight == StarGraphBuilder.FOLDER_ARTICLE_WEIGHT && it.weight == 0.45f })
        assertTrue(folderEdges.any { it.from == "folder:电池" && it.to == "article:1" })
        assertFalse(folderEdges.any { it.to == "article:4" }) // 未分类不建文件夹边
    }

    @Test
    fun tagCoOccurrenceWeightIsOverlapCoefficient() {
        val g = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        val co = g.edges.filter { it.type == StarEdgeType.CO_OCCURRENCE }
        fun edge(a: String, b: String): StarEdge? =
            co.firstOrNull { (it.from == a && it.to == b) || (it.from == b && it.to == a) }

        // 锂硫电池(x3) 与 MnO2(x2) 共现 2 次 → 2 / min(3,2) = 1.0
        val liMn = edge("tag:锂硫电池", "tag:MnO2")
        assertNotNull(liMn)
        assertEquals(1.0f, liMn!!.weight, 0.0001f)
        // MnO2(x2) 与 表征(x2) 共现 1 次 → 1 / 2 = 0.5
        val mnChar = edge("tag:MnO2", "tag:表征")
        assertNotNull(mnChar)
        assertEquals(0.5f, mnChar!!.weight, 0.0001f)
        // 锂硫电池(x3) 与 正极(x1) 共现 1 次 → 1 / min(3,1) = 1.0
        val liPos = edge("tag:锂硫电池", "tag:正极")
        assertNotNull(liPos)
        assertEquals(1.0f, liPos!!.weight, 0.0001f)
        // 固态电池(x1) 与 表征(x2) 共现 1 次 → 1.0
        val solidChar = edge("tag:固态电池", "tag:表征")
        assertNotNull(solidChar)
        assertEquals(1.0f, solidChar!!.weight, 0.0001f)
        // 无共现的标签对不应连线
        assertNull(edge("tag:固态电池", "tag:MnO2"))
    }

    @Test
    fun articleSimilarityEdgeUsesJaccardForTwoSharedTags() {
        val g = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        val sim = g.edges.filter { it.type == StarEdgeType.SIMILARITY }
        assertEquals(1, sim.size)
        val e = sim[0]
        assertEquals(setOf("article:1", "article:2"), setOf(e.from, e.to))
        // 共同 {锂硫电池, MnO2} 2 个 / 并集 3 个
        assertEquals(2f / 3f, e.weight, 0.0001f)
    }

    @Test
    fun edgesAreUniqueNoSelfLoopsAndEndpointsExist() {
        val g = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        val ids = g.nodes.map { it.id }.toSet()
        val seen = HashSet<String>()
        for (e in g.edges) {
            assertTrue("self loop ${e.from}", e.from != e.to)
            assertTrue("missing endpoint ${e.from}", e.from in ids)
            assertTrue("missing endpoint ${e.to}", e.to in ids)
            assertTrue("weight out of range ${e.weight}", e.weight in 0f..1f)
            val key = if (e.from < e.to) "${e.from}|${e.to}|${e.type}" else "${e.to}|${e.from}|${e.type}"
            assertTrue("duplicate edge $key", seen.add(key))
        }
        // 邻居查询（1 度）
        val neighbors = g.neighborsOf("tag:锂硫电池")
        assertTrue("article:1" in neighbors)
        assertTrue("article:4" in neighbors)
        assertFalse("article:3" in neighbors)
    }

    @Test
    fun nodeCapLimitsLargeGraphAndKeepsAllEdgeEndpoints() {
        val many = (1..100).map { i ->
            article(
                id = i.toLong(),
                tags = listOf("标签${i % 15}", "标签${(i * 3) % 15}", "标签${(i * 7) % 20}"),
                folderId = 1L + (i % 5),
                title = "很长很长的文章标题用于截断测试$i",
                starred = i <= 5,
            )
        }
        val manyFolders = (0..5).map { Folder(1L + it, if (it == 0) "未分类" else "目录$it", 0L, it) }
        val g = StarGraphBuilder.build(many, manyFolders, now = 1L, maxNodes = 40)
        assertTrue("nodes=${g.nodes.size}", g.nodes.size <= 40)
        assertTrue(g.nodes.isNotEmpty())
        val ids = g.nodes.map { it.id }.toSet()
        for (e in g.edges) {
            assertTrue(e.from in ids && e.to in ids)
        }
        assertTrue(g.nodes.filter { it.type == StarNodeType.ARTICLE }.all { it.label.length <= 16 })
        // 默认空数据
        val empty = StarGraphBuilder.build(emptyList(), manyFolders, now = 5L)
        assertTrue(empty.nodes.isEmpty() && empty.edges.isEmpty())
    }

    @Test
    fun forceDirectedLayoutIsDeterministicFiniteAndSpreadsNodes() {
        val g1 = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        val g2 = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        ForceDirectedLayout.layout(g1.nodes, g1.edges)
        ForceDirectedLayout.layout(g2.nodes, g2.edges)
        assertEquals(g1.nodes.size, g2.nodes.size)
        for (i in g1.nodes.indices) {
            val a = g1.nodes[i]
            val b = g2.nodes[i]
            assertTrue(a.x.isFinite() && a.y.isFinite())
            assertEquals(a.x, b.x, 0.0001f)
            assertEquals(a.y, b.y, 0.0001f)
            assertTrue(a.x in -0.9f..0.9f)
            assertTrue(a.y in -0.9f..0.9f)
        }
        // 节点不应全部重叠，且应占据足够画幅
        var minDist = Float.MAX_VALUE
        for (i in g1.nodes.indices) {
            for (j in i + 1 until g1.nodes.size) {
                val d = hypot(g1.nodes[i].x - g1.nodes[j].x, g1.nodes[i].y - g1.nodes[j].y)
                if (d < minDist) minDist = d
            }
        }
        assertTrue("min pairwise distance=$minDist", minDist > 0.03f)
        val spanX = g1.nodes.maxOf { it.x } - g1.nodes.minOf { it.x }
        val spanY = g1.nodes.maxOf { it.y } - g1.nodes.minOf { it.y }
        assertTrue("layout span too small: $spanX x $spanY", maxOf(spanX, spanY) > 1.2f)
    }

    @Test
    fun forceDirectedLayoutConvergesAndHandlesEdgeCases() {
        val g = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        val gShort = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        ForceDirectedLayout.layout(g.nodes, g.edges, iterations = 150)
        ForceDirectedLayout.layout(gShort.nodes, gShort.edges, iterations = 400)
        var maxDelta = 0f
        for (i in g.nodes.indices) {
            val d = hypot(g.nodes[i].x - gShort.nodes[i].x, g.nodes[i].y - gShort.nodes[i].y)
            if (d > maxDelta) maxDelta = d
        }
        // 150 与 400 次迭代结果差异应较小（已趋于稳定）
        assertTrue("layout not converged, maxDelta=$maxDelta", maxDelta < 0.35f)

        // 单节点 / 空图 / 0 迭代不崩溃
        val single = StarNode("article:1", StarNodeType.ARTICLE, "单", 1)
        ForceDirectedLayout.layout(listOf(single), emptyList())
        assertEquals(0f, single.x, 0.0001f)
        ForceDirectedLayout.layout(emptyList(), emptyList())
        val zeroIters = StarGraphBuilder.build(sampleArticles, folders, now = 1L)
        ForceDirectedLayout.layout(zeroIters.nodes, zeroIters.edges, iterations = 0)
        assertTrue(zeroIters.nodes.all { it.x.isFinite() && it.y.isFinite() })
    }

    @Test
    fun forceDirectedLayoutFiftyNodesUnderTwoHundredMilliseconds() {
        val arts = (1..30).map { i ->
            article(id = i.toLong(), tags = listOf("T${i % 8}", "T${(i + 3) % 8}", "T${(i * 2) % 11}"), folderId = 1L + i % 3)
        }
        val graph = StarGraphBuilder.build(arts, folders, now = 1L, maxNodes = 60)
        // 预热
        val warm = StarGraphBuilder.build(arts.take(5), folders, now = 1L)
        ForceDirectedLayout.layout(warm.nodes, warm.edges)
        val start = System.nanoTime()
        ForceDirectedLayout.layout(graph.nodes, graph.edges)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000.0
        println("ForceDirectedLayout ${graph.nodes.size} nodes x 300 iterations: %.3f ms".format(elapsedMs))
        assertTrue(graph.nodes.size >= 40)
        assertTrue("layout took ${elapsedMs}ms", elapsedMs < 200.0)
    }

    @Test
    fun viewportZoomAndPanAreClamped() {
        val base = 400f
        var vp = StarViewport()
        vp = vp.zoomBy(10f, base)
        assertEquals(StarMapMath.MAX_ZOOM, vp.zoom, 0.0001f)
        vp = vp.zoomBy(0.001f, base)
        assertEquals(StarMapMath.MIN_ZOOM, vp.zoom, 0.0001f)
        assertEquals(0f, vp.panX, 0.0001f)

        // 拖拽平移在缩放 1 时受限
        val dragged = vp.applyGesture(
            zoomChange = 1f,
            centroidRelX = 0f,
            centroidRelY = 0f,
            panDeltaX = 10_000f,
            panDeltaY = -10_000f,
            baseRadiusPx = base,
        )
        assertEquals(1f, dragged.zoom, 0.0001f)
        val maxP = StarMapMath.maxPan(base, 1f)
        assertEquals(maxP, dragged.panX, 0.0001f)
        assertEquals(-maxP, dragged.panY, 0.0001f)

        // 双指放大到 2.0x，围绕中心缩放时 pan 不变
        val zoomed = StarViewport().applyGesture(
            zoomChange = 2f,
            centroidRelX = 0f,
            centroidRelY = 0f,
            panDeltaX = 0f,
            panDeltaY = 0f,
            baseRadiusPx = base,
        )
        assertEquals(2f, zoomed.zoom, 0.0001f)
        assertEquals(0f, zoomed.panX, 0.0001f)

        // 围绕偏离中心的锚点缩放会调整 pan
        val anchored = StarViewport().applyGesture(
            zoomChange = 2f,
            centroidRelX = 100f,
            centroidRelY = 0f,
            panDeltaX = 0f,
            panDeltaY = 0f,
            baseRadiusPx = base,
        )
        assertEquals(2f, anchored.zoom, 0.0001f)
        assertEquals(-100f, anchored.panX, 0.001f)
    }

    @Test
    fun screenMappingInverseAndHitTest() {
        val nodes = listOf(
            StarNode("a", StarNodeType.TAG, "A", 2, x = 0.5f, y = -0.25f, radius = 14f),
            StarNode("b", StarNodeType.ARTICLE, "B", 1, x = -0.6f, y = 0.4f, radius = 11f),
        )
        val vp = StarViewport(zoom = 1.5f, panX = 20f, panY = -15f)
        val cx = 300f
        val cy = 400f
        val base = 350f
        val sx = StarMapMath.toScreenX(nodes[0].x, cx, base, vp)
        val sy = StarMapMath.toScreenY(nodes[0].y, cy, base, vp)
        // 反算回归一化坐标
        val gx = (sx - cx - vp.panX) / (base * vp.zoom)
        val gy = (sy - cy - vp.panY) / (base * vp.zoom)
        assertEquals(nodes[0].x, gx, 0.0001f)
        assertEquals(nodes[0].y, gy, 0.0001f)

        val hit = StarMapMath.hitTest(
            nodes = nodes,
            tapX = sx,
            tapY = sy,
            centerX = cx,
            centerY = cy,
            baseRadiusPx = base,
            viewport = vp,
            density = 2.75f,
        )
        assertEquals("a", hit?.id)
        val miss = StarMapMath.hitTest(
            nodes = nodes,
            tapX = sx + 200f,
            tapY = sy + 200f,
            centerX = cx,
            centerY = cy,
            baseRadiusPx = base,
            viewport = vp,
            density = 2.75f,
        )
        assertNull(miss)
    }
}
