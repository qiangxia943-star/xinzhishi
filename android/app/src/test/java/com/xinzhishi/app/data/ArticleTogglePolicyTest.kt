package com.xinzhishi.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ArticleTogglePolicyTest {
    private fun atomicFlipStar(state: AtomicBoolean) {
        while (true) {
            val current = state.get()
            if (state.compareAndSet(current, ArticleTogglePolicy.flipStarred(current))) return
        }
    }

    private fun atomicFlipRead(state: AtomicReference<ReadToggleState>, now: Long) {
        while (true) {
            val current = state.get()
            if (state.compareAndSet(current, ArticleTogglePolicy.flipRead(current, now))) return
        }
    }

    @Test
    fun flipSqlUsesAtomicIncrementFlipInsteadOfReadModifyWrite() {
        assertTrue(ArticleTogglePolicy.SQL_FLIP_STAR.contains("SET is_starred = 1 - is_starred"))
        assertTrue(ArticleTogglePolicy.SQL_FLIP_READ.contains("SET is_read = 1 - is_read"))
        assertTrue(ArticleTogglePolicy.SQL_FLIP_READ.contains("CASE WHEN is_read = 0 THEN ? ELSE NULL END"))
        // 必须单条 UPDATE，不包含先 SELECT 的读改写语句
        assertTrue(ArticleTogglePolicy.SQL_FLIP_STAR.startsWith("UPDATE articles "))
        assertTrue(ArticleTogglePolicy.SQL_FLIP_READ.startsWith("UPDATE articles "))
        assertFalse(ArticleTogglePolicy.SQL_FLIP_STAR.contains("SELECT"))
        assertFalse(ArticleTogglePolicy.SQL_FLIP_READ.contains("SELECT"))
    }

    @Test
    fun pureFlipRulesKeepParityAndReadAtSemantics() {
        assertFalse(ArticleTogglePolicy.flipStarred(true))
        assertTrue(ArticleTogglePolicy.flipStarred(false))
        assertTrue(ArticleTogglePolicy.finalStarredAfterFlips(initial = false, flips = 1))
        assertFalse(ArticleTogglePolicy.finalStarredAfterFlips(initial = false, flips = 2))
        assertTrue(ArticleTogglePolicy.finalStarredAfterFlips(initial = true, flips = 2))
        assertFalse(ArticleTogglePolicy.finalStarredAfterFlips(initial = true, flips = 3))
        assertEquals(false, ArticleTogglePolicy.finalStarredAfterFlips(initial = false, flips = -2))

        val unread = ReadToggleState(isRead = false, readAt = null)
        val now = 1_700_000_000_000L
        // 未读 → 已读：写 read_at = now
        val read = ArticleTogglePolicy.flipRead(unread, now)
        assertEquals(ReadToggleState(isRead = true, readAt = now), read)
        // 已读 → 未读：清空 read_at
        val unreadAgain = ArticleTogglePolicy.flipRead(read, now + 10)
        assertEquals(ReadToggleState(isRead = false, readAt = null), unreadAgain)
        // 快速双击（偶数次）回到初始状态，不会丢失一次切换
        assertEquals(unread, ArticleTogglePolicy.finalReadAfterFlips(unread, 2, now))
        assertEquals(read, ArticleTogglePolicy.finalReadAfterFlips(unread, 3, now))
        assertEquals(ReadToggleState(isRead = false, readAt = null), ArticleTogglePolicy.finalReadAfterFlips(unread, 0, now))
    }

    @Test
    fun rapidDoubleToggleParityIsCorrect() {
        // 快速双击标星：初始未星标 → 两次翻转最终仍未星标（若丢失一次切换会错误停在已星标）
        assertEquals(false, ArticleTogglePolicy.finalStarredAfterFlips(initial = false, flips = 2))
        assertEquals(true, ArticleTogglePolicy.finalStarredAfterFlips(initial = false, flips = 1))
        // 快速双击已读：初始未读 → 两次翻转最终仍未读且 read_at 为空
        val initial = ReadToggleState(isRead = false, readAt = null)
        assertEquals(initial, ArticleTogglePolicy.finalReadAfterFlips(initial, 2, 123L))
    }

    @Test
    fun concurrentAtomicStarFlipsNeverLoseAToggle() {
        val threads = 8
        val flipsPerThread = 50 // 总翻转 400 次（偶数）
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val state = AtomicBoolean(false)
        try {
            repeat(threads) {
                pool.submit {
                    start.await()
                    repeat(flipsPerThread) {
                        atomicFlipStar(state)
                    }
                    done.countDown()
                }
            }
            start.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
        // 原子翻转下偶数次并发翻转严格回到 false；若并发丢失任意一次会变为 true
        assertFalse(state.get())

        // 奇数次并发（99 次）必须得到 true
        val oddState = AtomicBoolean(false)
        val pool2 = Executors.newFixedThreadPool(3)
        val start2 = CountDownLatch(1)
        val done2 = CountDownLatch(3)
        try {
            repeat(3) {
                pool2.submit {
                    start2.await()
                    repeat(33) {
                        atomicFlipStar(oddState)
                    }
                    done2.countDown()
                }
            }
            start2.countDown()
            assertTrue(done2.await(10, TimeUnit.SECONDS))
        } finally {
            pool2.shutdownNow()
        }
        assertTrue(oddState.get())
    }

    @Test
    fun concurrentAtomicReadFlipsNeverLoseAToggle() {
        val now = 1_700_000_000_000L
        val initial = ReadToggleState(isRead = false, readAt = null)
        val state = AtomicReference(initial)
        val threads = 4
        val flipsPerThread = 25 // 总翻转 100 次（偶数）
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        try {
            repeat(threads) {
                pool.submit {
                    start.await()
                    repeat(flipsPerThread) {
                        atomicFlipRead(state, now)
                    }
                    done.countDown()
                }
            }
            start.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
        assertEquals(initial, state.get())
        assertNull(state.get().readAt)

        // 单次翻转再翻转回未读，read_at 清除
        val read = ArticleTogglePolicy.flipRead(initial, now)
        assertEquals(now, read.readAt)
        assertEquals(initial, ArticleTogglePolicy.flipRead(read, now + 5))
    }
}
