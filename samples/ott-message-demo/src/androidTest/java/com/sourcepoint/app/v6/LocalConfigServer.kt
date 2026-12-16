package com.sourcepoint.app.v6

import android.content.Context
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread

/**
 * A minimal HTTPS server on the loopback interface. Didomi only accepts an https `sdkPath`, and the demo app trusts the
 * certificate in `local_server.p12` in its debug build. It answers the requests for Didomi's `didomi_config.json` with
 * [configJson], the ones for the TCF vendor list with [vendorListJson] and everything else with a 404.
 * Didomi accepts only its remote configuration on a TV, and this is how the tests give it a TV notice without depending
 * on a notice published in the Didomi console.
 */
class LocalConfigServer(
    testContext: Context,
    private val configJson: String,
    private val vendorListJson: String,
) : AutoCloseable {

    private val socket = serverSocket(testContext)

    /** Base URL to give Didomi as `sdkPath`. */
    val baseUrl: String get() = "https://127.0.0.1:${socket.localPort}/"

    val requests = java.util.Collections.synchronizedList(mutableListOf<String>())

    init {
        thread(isDaemon = true, name = "LocalConfigServer") {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching { client.use { answer(it) } }
            }
        }
    }

    private fun answer(client: Socket) {
        val requestLine = client.getInputStream().bufferedReader().readLine().orEmpty()
        requests += requestLine
        val body = when {
            requestLine.contains("didomi_config.json") -> configJson
            requestLine.contains("vendor-list.json") -> vendorListJson
            else -> null
        }?.toByteArray()
        val status = if (body != null) "200 OK" else "404 Not Found"
        client.getOutputStream().apply {
            write(
                (
                    "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body?.size ?: 0}\r\n" +
                        "Connection: close\r\n\r\n"
                    ).toByteArray()
            )
            body?.let { write(it) }
            flush()
        }
    }

    private fun serverSocket(context: Context): SSLServerSocket {
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            context.assets.open("local_server.p12").use { load(it, PASSWORD.toCharArray()) }
        }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keyStore, PASSWORD.toCharArray()) }.keyManagers
        val sslContext = SSLContext.getInstance("TLS").apply { init(keyManagers, null, null) }
        return sslContext.serverSocketFactory.createServerSocket(0, 10, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
    }

    override fun close() = socket.close()

    private companion object {
        const val PASSWORD = "changeit"
    }
}
