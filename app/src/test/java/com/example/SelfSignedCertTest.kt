package com.example

import com.example.data.SelfSignedCertGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class SelfSignedCertTest {

    @Test
    fun generatesValidX509CertificateAndCompletesTlsHandshake() {
        val identity = SelfSignedCertGenerator.create("192.168.1.42")
        assertTrue(identity.sha256Fingerprint.contains(":"))

        val serverSocket = identity.sslContext.serverSocketFactory
            .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        val port = serverSocket.localPort

        var serverReceived = ""
        val serverThread = Thread {
            serverSocket.accept().use { client ->
                val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                serverReceived = reader.readLine().orEmpty()
                client.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nOK".toByteArray())
                client.getOutputStream().flush()
            }
            serverSocket.close()
        }
        serverThread.start()

        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                chain[0].checkValidity()
                chain[0].verify(chain[0].publicKey)
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val clientCtx = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
        (clientCtx.socketFactory.createSocket("127.0.0.1", port) as SSLSocket).use { socket ->
            socket.startHandshake()
            socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            socket.getOutputStream().flush()
            val responseLine = BufferedReader(InputStreamReader(socket.getInputStream())).readLine()
            assertEquals("HTTP/1.1 200 OK", responseLine)
        }

        serverThread.join(5_000)
        assertEquals("GET / HTTP/1.1", serverReceived)
    }
}
