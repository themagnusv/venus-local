package dev.magnusv.venuslocal.server.hub

import dev.magnusv.venuslocal.server.hub.db.Database
import dev.magnusv.venuslocal.server.hub.db.HistoryRepository
import dev.magnusv.venuslocal.server.hub.db.PostgresHistoryRepository
import org.junit.Assume.assumeTrue
import org.testcontainers.DockerClientFactory
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.sql.DriverManager

/**
 * A real TimescaleDB in Docker, started once per test run and shared by every test that needs it;
 * Testcontainers removes it when the run ends.
 */
object TestDatabase {
    private val container: PostgreSQLContainer? by lazy {
        if (!runCatching { DockerClientFactory.instance().isDockerAvailable }.getOrDefault(false)) return@lazy null
        val image = DockerImageName.parse("timescale/timescaledb:latest-pg17").asCompatibleSubstituteFor("postgres")
        PostgreSQLContainer(image).also { it.start() }
    }

    private val repository: HistoryRepository? by lazy {
        container?.let { PostgresHistoryRepository(Database.connect(it.jdbcUrl, it.username, it.password)) }
    }

    /** The shared repository; skips the calling test where Docker isn't available. */
    fun repository(): HistoryRepository {
        assumeTrue("Docker not available", repository != null)
        return repository!!
    }

    /** A plain connection to a new, empty database next to the shared one; skips the test without Docker. */
    fun emptyDatabase(name: String): TestAccess {
        assumeTrue("Docker not available", container != null)
        val c = container!!
        DriverManager.getConnection(c.jdbcUrl, c.username, c.password).use { it.createStatement().execute("CREATE DATABASE $name") }
        return TestAccess(c.jdbcUrl.replace("/${c.databaseName}", "/$name"), c.username, c.password)
    }
}

data class TestAccess(val url: String, val user: String, val password: String)
