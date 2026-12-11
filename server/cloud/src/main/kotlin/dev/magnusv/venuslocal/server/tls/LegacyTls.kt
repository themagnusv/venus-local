package dev.magnusv.venuslocal.server.tls

import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket

/**
 * TLS for the battery's embedded mbedTLS client, which pins an older protocol range. The container
 * enables TLS 1.0–1.2 (see docker/legacy-tls.security). LAN only: never expose this port publicly.
 */
object LegacyTls {
    private val PROTOCOLS = listOf("TLSv1.2", "TLSv1.1", "TLSv1")

    fun serverSocket(port: Int, keyStore: Path, password: CharArray): SSLServerSocket {
        val store = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(keyStore).use { load(it, password) } }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, password) }
        val context = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
        val socket = context.serverSocketFactory.createServerSocket(port) as SSLServerSocket
        socket.enabledProtocols = PROTOCOLS.filter { it in socket.supportedProtocols }.toTypedArray()
        socket.enabledCipherSuites = socket.supportedCipherSuites
        socket.needClientAuth = false
        return socket
    }
}
