package com.xinzhishi.app.data

import java.sql.Connection
import java.sql.DriverManager

/** JVM 测试用 JDBC 事务适配器。 */
internal class JdbcSqlTransaction(private val conn: Connection) : SqlTransaction {
    override fun queryLong(sql: String, args: List<Any?>): Long? {
        conn.prepareStatement(sql).use { ps ->
            args.forEachIndexed { i, v -> ps.setObject(i + 1, v) }
            ps.executeQuery().use { rs ->
                if (rs.next()) {
                    val v = rs.getLong(1)
                    return if (rs.wasNull()) null else v
                }
            }
        }
        return null
    }

    override fun execute(sql: String, args: List<Any?>) {
        conn.prepareStatement(sql).use { ps ->
            args.forEachIndexed { i, v -> ps.setObject(i + 1, v) }
            ps.executeUpdate()
        }
    }

    override fun insert(table: String, values: List<Pair<String, Any?>>): Long {
        val cols = values.joinToString(",") { it.first }
        val marks = values.joinToString(",") { "?" }
        conn.prepareStatement("INSERT INTO $table ($cols) VALUES ($marks)").use { ps ->
            values.forEachIndexed { i, (_, v) -> ps.setObject(i + 1, v) }
            ps.executeUpdate()
        }
        conn.prepareStatement("SELECT last_insert_rowid()").use { ps ->
            ps.executeQuery().use { rs ->
                rs.next()
                return rs.getLong(1)
            }
        }
    }

    override fun <T> transaction(block: () -> T): T {
        val old = conn.autoCommit
        conn.autoCommit = false
        try {
            val result = block()
            conn.commit()
            return result
        } catch (e: Throwable) {
            try {
                conn.rollback()
            } catch (_: Exception) {
            }
            throw e
        } finally {
            conn.autoCommit = old
        }
    }
}

/** 故障注入包装：按条件在真实 SQL 前后抛出异常，用于验证整组事务回滚。 */
internal class FailingSqlTransaction(
    private val delegate: SqlTransaction,
    private val failExecuteWhen: (sql: String, args: List<Any?>) -> Boolean = { _, _ -> false },
    private val failInsertWhen: (table: String, values: List<Pair<String, Any?>>) -> Boolean = { _, _ -> false },
) : SqlTransaction {
    override fun queryLong(sql: String, args: List<Any?>): Long? = delegate.queryLong(sql, args)

    override fun execute(sql: String, args: List<Any?>) {
        if (failExecuteWhen(sql, args)) throw IllegalStateException("injected execute failure: $sql")
        delegate.execute(sql, args)
    }

    override fun insert(table: String, values: List<Pair<String, Any?>>): Long {
        if (failInsertWhen(table, values)) throw IllegalStateException("injected insert failure: $table")
        return delegate.insert(table, values)
    }

    override fun <T> transaction(block: () -> T): T = delegate.transaction(block)
}

internal object TestSqliteFactory {
    fun openInMemory(): Connection {
        val conn = DriverManager.getConnection("jdbc:sqlite::memory:")
        conn.createStatement().use { st ->
            st.execute("PRAGMA foreign_keys = ON")
            for (sql in DatabaseSchema.createStatements()) st.execute(sql)
        }
        return conn
    }
}
