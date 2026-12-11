package dev.magnusv.venuslocal.driver.marstek

import org.junit.Assert.assertEquals
import java.io.File

/**
 * Compares [actual] with `src/test/resources/snapshots/<name>.txt`. Run the tests with
 * `UPDATE_SNAPSHOTS=1` to write the file instead; review the diff before committing it.
 */
fun assertSnapshot(name: String, actual: String) = assertSnapshot(File("src/test/resources/snapshots/$name.txt"), actual)

/** Same for any file, e.g. a generated page under `docs/`. */
fun assertSnapshot(file: File, actual: String) {
    val name = file.name
    if (System.getenv("UPDATE_SNAPSHOTS") == "1" || !file.exists()) {
        file.parentFile.mkdirs()
        file.writeText(actual)
        return
    }
    assertEquals("Snapshot $name differs (UPDATE_SNAPSHOTS=1 rewrites it)", file.readText(), actual)
}
