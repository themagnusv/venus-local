package dev.magnusv.venuslocal.server.hub

import dev.magnusv.venuslocal.server.hub.db.Database
import dev.magnusv.venuslocal.server.hub.db.HistoryRepository
import dev.magnusv.venuslocal.server.hub.db.PostgresHistoryRepository
import org.junit.Assume.assumeTrue
import org.testcontainers.DockerClientFactory
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

/**
 * A real TimescaleDB in Docker, started once per test run and shared by every test that needs it;
 * Testcontainers removes it when the run ends.
 */
object TestDatabase {
    private val repository: HistoryRepository? by lazy {
        if (!runCatching { DockerClientFactory.instance().isDockerAvailable }.getOrDefault(false)) return@lazy null
        val image = DockerImageName.parse("timescale/timescaledb:latest-pg17").asCompatibleSubstituteFor("postgres")
        val container = PostgreSQLContainer(image).also { it.start() }
        PostgresHistoryRepository(Database.connect(container.jdbcUrl, container.username, container.password))
    }

    /** The shared repository; skips the calling test where Docker isn't available. */
    fun repository(): HistoryRepository {
        assumeTrue("Docker not available", repository != null)
        return repository!!
    }
}
