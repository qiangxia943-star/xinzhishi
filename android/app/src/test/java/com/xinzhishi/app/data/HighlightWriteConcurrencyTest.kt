package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * P1-9 确定性并发测试：
 * 用 latch 把写入线程暂停在“进入仓库 mutationLock 之前”，主线程触发 onPageStarted
 * （navigation++ / navAtomic / writeEpoch++）后放行；仓库锁内、DB 写入前的 guard 必须拒绝写入，
 * 断言 DB 零写入且 UI 列表零污染。生产 ArticleRepository 与 ArticleViewActivity 使用同一
 * GuardedMutationLock + HighlightWriteGate 组合。
 */
class HighlightWriteConcurrencyTest {
    @Test
    fun queuedWriteRejectedInsideLockAfterPageStartedAndUiNotPolluted() {
        val lock = GuardedMutationLock()
        val epoch = AtomicLong(5L)
        val nav = AtomicLong(3L)
        val articleId = AtomicLong(9L)
        val dbWrites = AtomicInteger(0)
        val denied = AtomicReference<String?>(null)
        val uiList = Collections.synchronizedList(ArrayList<String>())
        val writerPaused = CountDownLatch(1)
        val releaseWriter = CountDownLatch(1)
        val expectedEpoch = 5L
        val expectedNav = 3L
        val expectedArticle = 9L

        val writer = Thread {
            // 已在 Activity 主线程通过过闸门与延迟捕获，正排队等待仓库锁
            writerPaused.countDown()
            releaseWriter.await(5, TimeUnit.SECONDS)
            val result = lock.locked(
                guard = {
                    HighlightWriteGate.denyReasonForMutation(
                        expectedArticleId = expectedArticle,
                        currentArticleId = articleId.get(),
                        expectedEpoch = expectedEpoch,
                        currentEpoch = epoch.get(),
                    ) ?: if (expectedNav != nav.get()) "页面已变化，请重新选择文字" else null
                },
                denied = { reason ->
                    denied.set(reason)
                    -1
                },
                block = {
                    dbWrites.incrementAndGet()
                    1
                },
            )
            // 回调更新 UI 列表前先校验 epoch（与生产 persistNewHighlight / changeHighlightColor 顺序一致）
            if (result > 0 && epoch.get() == expectedEpoch) {
                uiList.add("created")
            }
        }
        writer.start()
        assertTrue("writer must reach pre-lock pause", writerPaused.await(3, TimeUnit.SECONDS))
        // 主线程触发 onPageStarted：navigation++ / navAtomic 更新 / resetHighlightPageState 递增 writeEpoch
        nav.set(4L)
        epoch.incrementAndGet()
        releaseWriter.countDown()
        writer.join(3000)

        assertEquals("DB must receive zero writes", 0, dbWrites.get())
        assertNotNull("guard must deny inside repository lock", denied.get())
        assertTrue("UI list must stay clean", uiList.isEmpty())
    }

    @Test
    fun writeProceedsWhenEpochAndNavigationUnchanged() {
        val lock = GuardedMutationLock()
        val epoch = AtomicLong(7L)
        val nav = AtomicLong(2L)
        val dbWrites = AtomicInteger(0)
        val uiList = ArrayList<String>()
        val result = lock.locked(
            guard = {
                HighlightWriteGate.denyReasonForMutation(
                    expectedArticleId = 9L,
                    currentArticleId = 9L,
                    expectedEpoch = 7L,
                    currentEpoch = epoch.get(),
                ) ?: if (nav.get() != 2L) "页面已变化，请重新选择文字" else null
            },
            denied = { -1 },
            block = {
                dbWrites.incrementAndGet()
                1
            },
        )
        if (result > 0 && epoch.get() == 7L) uiList.add("created")
        assertEquals(1, dbWrites.get())
        assertEquals(listOf("created"), uiList)
    }

    @Test
    fun guardedLockSerializesWritersAndRunsGuardInsideCriticalSection() {
        val lock = GuardedMutationLock()
        val order = Collections.synchronizedList(ArrayList<String>())
        val firstInside = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val t1 = Thread {
            lock.locked(
                guard = { order.add("guard1"); null },
                denied = { -1 },
                block = {
                    order.add("write1-start")
                    firstInside.countDown()
                    releaseFirst.await(3, TimeUnit.SECONDS)
                    order.add("write1-end")
                },
            )
        }
        val t2 = Thread {
            firstInside.await(3, TimeUnit.SECONDS)
            lock.locked(
                guard = { order.add("guard2"); null },
                denied = { -1 },
                block = { order.add("write2") },
            )
        }
        t1.start()
        t2.start()
        assertTrue(firstInside.await(3, TimeUnit.SECONDS))
        // 第二线程的 guard 必须在第一线程释放锁后才执行
        Thread.sleep(80)
        assertTrue("guard2 must wait for lock", !order.contains("guard2"))
        releaseFirst.countDown()
        t1.join(3000)
        t2.join(3000)
        assertEquals(listOf("guard1", "write1-start", "write1-end", "guard2", "write2"), order)
    }

    @Test
    fun staleCallbackAfterWritePausedThenEpochAndArticleChangedDoesNotPolluteUi() {
        // P1-9：DB 写完成返回后、主线程 UI 回调消费前切换代次/导航 → 旧回调不污染列表（生产 isCallbackCurrent）
        val epoch = AtomicLong(4L)
        val articleId = AtomicLong(7L)
        val uiList = Collections.synchronizedList(ArrayList<String>())
        val writeDone = CountDownLatch(1)
        val releaseCallback = CountDownLatch(1)
        val writer = Thread {
            // 仓库写完成（返回成功）后、UI 回调消费前暂停
            writeDone.countDown()
            releaseCallback.await(3, TimeUnit.SECONDS)
            if (HighlightWriteGate.isCallbackCurrent(4L, epoch.get(), 7L, articleId.get())) {
                uiList.add("deleted")
            } else {
                uiList.add("stale-skipped")
            }
        }
        writer.start()
        assertTrue("write must complete", writeDone.await(3, TimeUnit.SECONDS))
        epoch.incrementAndGet()
        articleId.set(99L)
        releaseCallback.countDown()
        writer.join(3000)
        assertEquals("stale callback must not mutate UI", listOf("stale-skipped"), uiList)
    }

    @Test
    fun currentCallbackAfterWriteAppliesUiNormally() {
        val epoch = AtomicLong(4L)
        val articleId = AtomicLong(7L)
        val uiList = ArrayList<String>()
        val writeDone = CountDownLatch(1)
        val releaseCallback = CountDownLatch(1)
        val writer = Thread {
            writeDone.countDown()
            releaseCallback.await(3, TimeUnit.SECONDS)
            if (HighlightWriteGate.isCallbackCurrent(4L, epoch.get(), 7L, articleId.get())) {
                uiList.add("deleted")
            }
        }
        writer.start()
        assertTrue(writeDone.await(3, TimeUnit.SECONDS))
        releaseCallback.countDown()
        writer.join(3000)
        assertEquals(listOf("deleted"), uiList)
    }
}
