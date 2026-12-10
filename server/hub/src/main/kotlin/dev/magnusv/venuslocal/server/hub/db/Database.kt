package dev.magnusv.venuslocal.server.hub.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.flywaydb.core.Flyway
import java.sql.Connection
import java.sql.SQLException
import javax.sql.DataSource

/** Connection pool plus schema migrations (`resources/db/migration`), applied at start-up. */
class Database private constructor(val dataSource: HikariDataSource) : AutoCloseable {

    fun <T> connection(block: (Connection) -> T): T = dataSource.connection.use(block)

    override fun close() = dataSource.close()

    companion object {
        fun connect(url: String, user: String, password: String): Database {
            val pool = HikariDataSource(
                HikariConfig().apply {
                    jdbcUrl = url
                    username = user
                    this.password = password
                    maximumPoolSize = 4
                    poolName = "venus-hub"
                    // Started together with the database (an update, the host's start): wait for it below.
                    initializationFailTimeout = -1
                },
            )
            awaitUp(pool)
            migrate(pool)
            return Database(pool)
        }

        /** Returns once the database takes a connection; each try waits up to the pool's 30 s. */
        private fun awaitUp(pool: HikariDataSource) {
            var said = false
            while (true) {
                try {
                    pool.connection.use { }
                    return
                } catch (e: SQLException) {
                    if (!said) println("hub: waiting for the database (${e.message})")
                    said = true
                }
            }
        }

        private fun migrate(dataSource: DataSource) {
            Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()
        }
    }
}
