package com.akenory.planovo.server

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet

/**
 * База PostgreSQL: пул соединений и транзакции. Запросы — обычный JDBC: их немного, и так видно,
 * что именно уходит в базу. Всё в транзакции: либо целиком, либо ничего.
 */
class Db(url: String, user: String, password: String, poolSize: Int = 8) : AutoCloseable {
    private val pool = HikariDataSource(
        HikariConfig().apply {
            jdbcUrl = url
            username = user
            this.password = password
            maximumPoolSize = poolSize
            isAutoCommit = false
            poolName = "planovo"
        },
    )

    /** Транзакция в текущем потоке. Ошибка — откат. */
    fun <T> tx(
        isolation: Int = Connection.TRANSACTION_READ_COMMITTED,
        readOnly: Boolean = false,
        block: (Connection) -> T,
    ): T = pool.connection.use { c ->
        c.transactionIsolation = isolation
        c.isReadOnly = readOnly
        val result = try {
            block(c)
        } catch (e: Throwable) {
            c.rollback()
            throw e
        }
        c.commit()
        result
    }

    /** Транзакция вне потоков сервера: JDBC блокирует поток. */
    suspend fun <T> io(
        isolation: Int = Connection.TRANSACTION_READ_COMMITTED,
        readOnly: Boolean = false,
        block: (Connection) -> T,
    ): T = withContext(Dispatchers.IO) { tx(isolation, readOnly, block) }

    /** Довести схему базы до последней версии (см. [Migrations]). */
    fun migrate(): List<Int> = Migrations.run(this)

    override fun close() = pool.close()
}

/** Запрос с параметрами по порядку. */
fun Connection.prepare(sql: String, vararg params: Any?): PreparedStatement {
    val ps = prepareStatement(sql)
    params.forEachIndexed { i, p -> ps.setObject(i + 1, p) }
    return ps
}

/** Все строки ответа. */
fun <T> Connection.query(sql: String, vararg params: Any?, row: (ResultSet) -> T): List<T> =
    prepare(sql, *params).use { ps ->
        ps.executeQuery().use { rs ->
            val out = ArrayList<T>()
            while (rs.next()) out += row(rs)
            out
        }
    }

/** Первая строка ответа или null. */
fun <T> Connection.queryOne(sql: String, vararg params: Any?, row: (ResultSet) -> T): T? =
    query(sql, *params, row = row).firstOrNull()

/** Изменить строки; ответ — сколько изменено. */
fun Connection.update(sql: String, vararg params: Any?): Int = prepare(sql, *params).use { it.executeUpdate() }

/** Число из столбца, где может быть NULL. */
fun ResultSet.longOrNull(column: String): Long? = getLong(column).takeUnless { wasNull() }
