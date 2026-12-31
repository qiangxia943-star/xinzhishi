package com.xinzhishi.app.data

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** 星图节点类型：文章（蓝）/ 标签（青）/ 文件夹主题（紫） */
enum class StarNodeType { ARTICLE, TAG, FOLDER }

/** 星图连线类型：标签-文章归属 / 标签共现 / 文件夹归属 / 文章相似（共同标签） */
enum class StarEdgeType { TAG_RELATION, CO_OCCURRENCE, FOLDER_RELATION, SIMILARITY }

/**
 * 星图节点（蓝图 StarNode 结构，坐标使用归一化 [-1, 1] 空间，
 * Canvas 按画布尺寸/缩放平移映射到屏幕，便于手势与单测）。
 */
data class StarNode(
    val id: String,
    val type: StarNodeType,
    val label: String,
    val frequency: Int,
    var x: Float = 0f,
    var y: Float = 0f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    val radius: Float = 10f,
    val articleId: Long? = null,
    val tag: String? = null,
    val folderName: String? = null,
)

data class StarEdge(
    val from: String,
    val to: String,
    val weight: Float,
    val type: StarEdgeType,
)

data class StarGraph(
    val nodes: List<StarNode>,
    val edges: List<StarEdge>,
    val generatedAt: Long = 0L,
) {
    fun nodeById(id: String): StarNode? = nodes.firstOrNull { it.id == id }

    /** 1 度邻居节点（用于点击高亮关联簇） */
    fun neighborsOf(id: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (e in edges) {
            if (e.from == id) out.add(e.to)
            if (e.to == id) out.add(e.from)
        }
        return out
    }
}

/**
 * 知识星图构建（纯 Kotlin，JVM 单测直接运行）：
 * - 文章节点：id = "article:<id>"，最近/星标文章优先，最多 MAX_ARTICLES；
 * - 标签节点：id = "tag:<标签>"，出现频次决定半径与大小；
 * - 文件夹主题节点：id = "folder:<名称>"（排除默认「未分类」）；
 * - 连线：
 *   1) 标签-文章 TAG_RELATION 权重 0.6；
 *   2) 文件夹-文章 FOLDER_RELATION 权重 0.45；
 *   3) 标签-标签 CO_OCCURRENCE 权重 = 共现次数 / min(两标签频次)（重叠系数，∈[0.15,1]）；
 *   4) 文章-文章 SIMILARITY 权重 = 共同标签 Jaccard = |交集| / |并集|，仅保留共同标签 ≥ 2 且权重 ≥ 0.34 的前 24 条。
 * 节点总数不超过 maxNodes（默认 80），防止极端数据量导致 Canvas OOM 或卡顿。
 */
object StarGraphBuilder {
    const val MAX_NODES = 80
    const val MAX_ARTICLES = 48
    const val MAX_TAGS = 40
    const val MAX_FOLDERS = 8
    const val MAX_SIMILARITY_EDGES = 24
    const val TAG_ARTICLE_WEIGHT = 0.6f
    const val FOLDER_ARTICLE_WEIGHT = 0.45f

    fun build(
        articles: List<Article>,
        folders: List<Folder>,
        now: Long = 0L,
        maxNodes: Int = MAX_NODES,
    ): StarGraph {
        if (articles.isEmpty() || maxNodes <= 0) return StarGraph(emptyList(), emptyList(), now)
        val folderNameById = folders.associate { it.id to it.name }

        val articleLimit = min(MAX_ARTICLES, (maxNodes - 8).coerceAtLeast(1))
        val selectedArticles = articles
            .sortedWith(
                compareByDescending<Article> { it.isStarred }
                    .thenByDescending { it.createdAt }
                    .thenByDescending { it.id },
            )
            .take(articleLimit)

        val nodes = ArrayList<StarNode>()
        val articleNodes = selectedArticles.map { a ->
            StarNode(
                id = "article:${a.id}",
                type = StarNodeType.ARTICLE,
                label = a.title.trim().ifBlank { "文章" }.take(16),
                frequency = 1,
                radius = 10f + if (a.isStarred) 1.4f else 0f,
                articleId = a.id,
            )
        }
        nodes.addAll(articleNodes)
        val articleIds = articleNodes.map { it.id }.toSet()

        // 文件夹主题节点（排除默认未分类）
        val folderCounts = LinkedHashMap<String, Int>()
        for (a in selectedArticles) {
            val name = folderNameById[a.folderId] ?: continue
            if (name.isBlank() || name == DatabaseSchema.DEFAULT_FOLDER_NAME) continue
            folderCounts[name] = (folderCounts[name] ?: 0) + 1
        }
        val folderNodes = folderCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_FOLDERS)
            .map { (name, count) ->
                StarNode(
                    id = "folder:$name",
                    type = StarNodeType.FOLDER,
                    label = name.take(12),
                    frequency = count,
                    radius = 11f + min(count, 8) * 0.85f,
                    folderName = name,
                )
            }
        nodes.addAll(folderNodes)
        val folderIds = folderNodes.map { it.id }.toSet()

        // 标签节点（受节点预算约束）
        val tagCounts = LinkedHashMap<String, Int>()
        for (a in selectedArticles) {
            for (t in a.tags) {
                val tag = t.trim()
                if (tag.isEmpty()) continue
                tagCounts[tag] = (tagCounts[tag] ?: 0) + 1
            }
        }
        val tagBudget = (maxNodes - nodes.size).coerceAtLeast(0)
        val chosenTags = tagCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(min(MAX_TAGS, tagBudget))
            .map { it.key }
        val tagSet = chosenTags.toSet()
        val tagNodes = chosenTags.map { tag ->
            val count = tagCounts[tag] ?: 1
            StarNode(
                id = "tag:$tag",
                type = StarNodeType.TAG,
                label = tag.take(16),
                frequency = count,
                radius = 10f + min(count, 8) * 1.15f,
                tag = tag,
            )
        }
        nodes.addAll(tagNodes)

        val edges = ArrayList<StarEdge>()
        val edgeKeys = HashSet<String>()
        fun addEdge(from: String, to: String, weight: Float, type: StarEdgeType) {
            if (from == to) return
            val key = if (from < to) "$from|$to|$type" else "$to|$from|$type"
            if (!edgeKeys.add(key)) return
            edges.add(StarEdge(from, to, weight.coerceIn(0f, 1f), type))
        }

        // 标签-文章 / 文件夹-文章
        for (a in selectedArticles) {
            val aid = "article:${a.id}"
            for (t in a.tags) {
                val tag = t.trim()
                if (tag in tagSet) addEdge("tag:$tag", aid, TAG_ARTICLE_WEIGHT, StarEdgeType.TAG_RELATION)
            }
            val fname = folderNameById[a.folderId]
            if (fname != null && "folder:$fname" in folderIds) {
                addEdge("folder:$fname", aid, FOLDER_ARTICLE_WEIGHT, StarEdgeType.FOLDER_RELATION)
            }
        }

        // 标签共现（同文章出现）
        val pairCounts = HashMap<String, Int>()
        for (a in selectedArticles) {
            val tags = a.tags.map { it.trim() }.filter { it.isNotEmpty() && it in tagSet }.distinct().sorted()
            for (i in tags.indices) {
                for (j in i + 1 until tags.size) {
                    val key = tags[i] + "\u0000" + tags[j]
                    pairCounts[key] = (pairCounts[key] ?: 0) + 1
                }
            }
        }
        for ((key, count) in pairCounts) {
            val parts = key.split("\u0000")
            if (parts.size != 2) continue
            val a = parts[0]
            val b = parts[1]
            val freqA = tagCounts[a] ?: 1
            val freqB = tagCounts[b] ?: 1
            val denom = min(freqA, freqB).coerceAtLeast(1)
            val weight = (count.toFloat() / denom).coerceIn(0.15f, 1f)
            addEdge("tag:$a", "tag:$b", weight, StarEdgeType.CO_OCCURRENCE)
        }

        // 文章相似（共同标签 ≥ 2）
        val similarity = ArrayList<StarEdge>()
        for (i in selectedArticles.indices) {
            val tagsI = selectedArticles[i].tags.map { it.trim() }.filter { it.isNotEmpty() && it in tagSet }.toSet()
            if (tagsI.size < 2) continue
            for (j in i + 1 until selectedArticles.size) {
                val tagsJ = selectedArticles[j].tags.map { it.trim() }.filter { it.isNotEmpty() && it in tagSet }.toSet()
                if (tagsJ.size < 2) continue
                val inter = tagsI.count { it in tagsJ }
                if (inter < 2) continue
                val union = tagsI.size + tagsJ.size - inter
                val weight = inter.toFloat() / union.coerceAtLeast(1)
                if (weight < 0.34f) continue
                val from = "article:${selectedArticles[i].id}"
                val to = "article:${selectedArticles[j].id}"
                if (from in articleIds && to in articleIds) {
                    similarity.add(StarEdge(from, to, weight.coerceIn(0f, 1f), StarEdgeType.SIMILARITY))
                }
            }
        }
        similarity.sortedWith(compareByDescending<StarEdge> { it.weight }.thenBy { it.from }.thenBy { it.to })
            .take(MAX_SIMILARITY_EDGES)
            .forEach { addEdge(it.from, it.to, it.weight, StarEdgeType.SIMILARITY) }

        return StarGraph(nodes = nodes, edges = edges, generatedAt = now)
    }
}

/**
 * 力导向布局（纯 Kotlin，确定性、JVM 可单测）：
 * - 初始位置：黄金角螺旋均匀分布；
 * - 斥力：节点间库仑斥力（repulsion 系数 0.8）；
 * - 引力：边连接节点互相吸引（Hooke 弹簧，attraction 系数 0.3，权重影响强度）；
 * - 阻尼：速度每轮乘以 damping（0.6），带速度上限；
 * - 结束后归一化到 [-0.88, 0.88] 并居中，便于 Canvas 映射与手势缩放。
 */
object ForceDirectedLayout {
    const val DEFAULT_ITERATIONS = 300
    const val DEFAULT_REPULSION = 0.8f
    const val DEFAULT_ATTRACTION = 0.3f
    const val DEFAULT_DAMPING = 0.6f
    private const val IDEAL_DISTANCE = 0.28f
    private const val MAX_SPEED = 0.07f

    fun layout(
        nodes: List<StarNode>,
        edges: List<StarEdge>,
        iterations: Int = DEFAULT_ITERATIONS,
        repulsion: Float = DEFAULT_REPULSION,
        attraction: Float = DEFAULT_ATTRACTION,
        damping: Float = DEFAULT_DAMPING,
    ) {
        val n = nodes.size
        if (n == 0) return
        if (n == 1) {
            nodes[0].x = 0f
            nodes[0].y = 0f
            nodes[0].vx = 0f
            nodes[0].vy = 0f
            return
        }
        // 确定性初始布局：黄金角螺旋
        val goldenAngle = 2.3999632f
        for (i in 0 until n) {
            val r = 0.72f * sqrt((i + 1f) / n)
            val a = i * goldenAngle
            nodes[i].x = r * cos(a)
            nodes[i].y = r * sin(a)
            nodes[i].vx = 0f
            nodes[i].vy = 0f
        }
        val index = HashMap<String, Int>(n * 2)
        for (i in 0 until n) index[nodes[i].id] = i
        val edgeList = ArrayList<IntArray>(edges.size)
        val edgeWeights = ArrayList<Float>(edges.size)
        for (e in edges) {
            val a = index[e.from] ?: continue
            val b = index[e.to] ?: continue
            if (a == b) continue
            edgeList.add(intArrayOf(a, b))
            edgeWeights.add(e.weight.coerceIn(0.05f, 1f))
        }

        val fx = FloatArray(n)
        val fy = FloatArray(n)
        val iters = iterations.coerceAtLeast(1)
        val repulsionK = repulsion * 0.0027f
        val attractionK = attraction * 0.24f
        val gravity = 0.012f

        for (step in 0 until iters) {
            fx.fill(0f)
            fy.fill(0f)

            // 1) 斥力
            for (i in 0 until n) {
                val xi = nodes[i].x
                val yi = nodes[i].y
                for (j in i + 1 until n) {
                    var dx = nodes[j].x - xi
                    var dy = nodes[j].y - yi
                    var d2 = dx * dx + dy * dy
                    if (d2 < 1e-4f) {
                        dx = 0.011f * ((i + j) % 3 + 1)
                        dy = 0.009f * ((i + 2 * j) % 3 + 1)
                        d2 = dx * dx + dy * dy
                    }
                    val dist = sqrt(d2)
                    val force = min(repulsionK / d2, 0.22f)
                    val ux = dx / dist
                    val uy = dy / dist
                    fx[i] -= ux * force
                    fy[i] -= uy * force
                    fx[j] += ux * force
                    fy[j] += uy * force
                }
            }

            // 2) 边弹簧引力
            for (ei in edgeList.indices) {
                val e = edgeList[ei]
                val i = e[0]
                val j = e[1]
                var dx = nodes[j].x - nodes[i].x
                var dy = nodes[j].y - nodes[i].y
                var dist = hypot(dx, dy)
                if (dist < 1e-4f) {
                    dx = 0.01f
                    dy = 0.01f
                    dist = hypot(dx, dy)
                }
                val ux = dx / dist
                val uy = dy / dist
                val spring = attractionK * edgeWeights[ei] * (dist - IDEAL_DISTANCE)
                fx[i] += ux * spring
                fy[i] += uy * spring
                fx[j] -= ux * spring
                fy[j] -= uy * spring
            }

            // 3) 向心引力 + 阻尼积分
            val cooling = 1f - 0.45f * (step.toFloat() / iters)
            for (i in 0 until n) {
                fx[i] -= nodes[i].x * gravity
                fy[i] -= nodes[i].y * gravity
                var vx = (nodes[i].vx + fx[i] * cooling) * damping
                var vy = (nodes[i].vy + fy[i] * cooling) * damping
                val speed = hypot(vx, vy)
                if (speed > MAX_SPEED) {
                    val s = MAX_SPEED / speed
                    vx *= s
                    vy *= s
                }
                nodes[i].vx = vx
                nodes[i].vy = vy
                nodes[i].x = (nodes[i].x + vx).coerceIn(-1.15f, 1.15f)
                nodes[i].y = (nodes[i].y + vy).coerceIn(-1.15f, 1.15f)
            }
        }

        normalize(nodes)
    }

    /** 归一化到 [-0.88, 0.88] 并居中（保持纵横比） */
    private fun normalize(nodes: List<StarNode>) {
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (n in nodes) {
            if (n.x < minX) minX = n.x
            if (n.x > maxX) maxX = n.x
            if (n.y < minY) minY = n.y
            if (n.y > maxY) maxY = n.y
        }
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f
        val span = maxOf(maxX - minX, maxY - minY, 0.01f)
        val scale = 1.76f / span
        for (n in nodes) {
            n.x = ((n.x - cx) * scale).coerceIn(-0.88f, 0.88f)
            n.y = ((n.y - cy) * scale).coerceIn(-0.88f, 0.88f)
        }
    }
}

/** 星图视口状态（纯数据，方便单测手势缩放/平移限制与坐标映射） */
data class StarViewport(
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    /**
     * 应用一次双指缩放 + 拖拽手势：以双指中心（相对画布中心）为锚点缩放，
     * 缩放限制 [1.0, 3.0]，平移范围随缩放受限避免图形飞出屏幕。
     */
    fun applyGesture(
        zoomChange: Float,
        centroidRelX: Float,
        centroidRelY: Float,
        panDeltaX: Float,
        panDeltaY: Float,
        baseRadiusPx: Float,
    ): StarViewport {
        val newZoom = StarMapMath.clampZoom(zoom * zoomChange)
        val ratio = newZoom / zoom.coerceAtLeast(0.0001f)
        val newPanX = panDeltaX + centroidRelX - (centroidRelX - panX) * ratio
        val newPanY = panDeltaY + centroidRelY - (centroidRelY - panY) * ratio
        return StarMapMath.clampViewport(StarViewport(newZoom, newPanX, newPanY), baseRadiusPx)
    }

    fun zoomBy(factor: Float, baseRadiusPx: Float): StarViewport =
        StarMapMath.clampViewport(copy(zoom = StarMapMath.clampZoom(zoom * factor)), baseRadiusPx)
}

object StarMapMath {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 3f

    fun clampZoom(zoom: Float): Float = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

    fun maxPan(baseRadiusPx: Float, zoom: Float): Float {
        val z = clampZoom(zoom)
        return baseRadiusPx * (0.35f + (z - 1f) * 0.85f)
    }

    fun clampViewport(viewport: StarViewport, baseRadiusPx: Float): StarViewport {
        val z = clampZoom(viewport.zoom)
        val maxP = maxPan(baseRadiusPx, z).coerceAtLeast(0f)
        return viewport.copy(
            zoom = z,
            panX = viewport.panX.coerceIn(-maxP, maxP),
            panY = viewport.panY.coerceIn(-maxP, maxP),
        )
    }

    fun toScreenX(nodeX: Float, centerX: Float, baseRadiusPx: Float, viewport: StarViewport): Float =
        centerX + nodeX * baseRadiusPx * viewport.zoom + viewport.panX

    fun toScreenY(nodeY: Float, centerY: Float, baseRadiusPx: Float, viewport: StarViewport): Float =
        centerY + nodeY * baseRadiusPx * viewport.zoom + viewport.panY

    fun nodeRadiusPx(node: StarNode, density: Float, zoom: Float): Float =
        node.radius * density * (0.82f + 0.18f * zoom)

    /** 命中测试：返回点击位置最近且在触摸阈值内的节点 */
    fun hitTest(
        nodes: List<StarNode>,
        tapX: Float,
        tapY: Float,
        centerX: Float,
        centerY: Float,
        baseRadiusPx: Float,
        viewport: StarViewport,
        density: Float,
        minTouchPx: Float = 22f * density,
    ): StarNode? {
        var best: StarNode? = null
        var bestDist = Float.MAX_VALUE
        for (node in nodes) {
            val sx = toScreenX(node.x, centerX, baseRadiusPx, viewport)
            val sy = toScreenY(node.y, centerY, baseRadiusPx, viewport)
            val d = hypot(tapX - sx, tapY - sy)
            val r = maxOf(nodeRadiusPx(node, density, viewport.zoom) * 1.45f, minTouchPx)
            if (d <= r && d < bestDist) {
                best = node
                bestDist = d
            }
        }
        return best
    }
}
