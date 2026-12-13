package dev.musealert.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/**
 * 通信経路に入った攻撃者が、信頼された認証局の発行した「別のホスト名の証明書」を出してきても、
 * アプリパスワードを送らないことを確かめる。
 *
 * サーバーの証明書は evil.example 用で、クライアントからは信頼されている。接続先は localhost なので、
 * ホスト名を確かめていれば、ログインの前に接続をやめるはず。
 */
class MailClientTlsTest {
    private lateinit var keyStoreFile: File
    private lateinit var keyStore: KeyStore
    private lateinit var originalContext: SSLContext

    @Before
    fun trustCertificateOfAnotherHost() {
        keyStoreFile = File.createTempFile("evil", ".p12").apply { delete() }
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val exit = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "evil", "-keyalg", "RSA", "-keysize", "2048",
            "-dname", "CN=evil.example", "-ext", "SAN=dns:evil.example", "-validity", "2",
            "-keystore", keyStoreFile.path, "-storetype", "PKCS12", "-storepass", PASSWORD, "-keypass", PASSWORD,
        ).redirectErrorStream(true).start().apply { inputStream.readBytes() }.waitFor()
        assertEquals("keytool failed", 0, exit)
        keyStore = KeyStore.getInstance("PKCS12").apply { keyStoreFile.inputStream().use { load(it, PASSWORD.toCharArray()) } }

        // javax.mail は既定の SSLContext を使う。その証明書を「信頼された認証局のもの」として扱わせる。
        originalContext = SSLContext.getDefault()
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keyStore) }
        SSLContext.setDefault(SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) })
    }

    @After
    fun restore() {
        SSLContext.setDefault(originalContext)
        keyStoreFile.delete()
    }

    @Test
    fun `IMAP login is not sent to a server with a certificate for another host`() {
        val server = FakeServer("* OK fake IMAP")
        val result = runCatching { client(server.port).checkLogin() }
        server.join()

        assertTrue("login must fail", result.isFailure)
        assertEquals("nothing may be sent to the server", emptyList<String>(), server.received)
    }

    @Test
    fun `SMTP login is not sent to a server with a certificate for another host`() {
        val server = FakeServer("220 fake SMTP")
        val result = runCatching { client(server.port).sendToSelf("subject", "body") }
        server.join()

        assertTrue("send must fail", result.isFailure)
        assertEquals("nothing may be sent to the server", emptyList<String>(), server.received)
    }

    private fun client(port: Int) =
        MailClient(ADDRESS, "secret-app-password", MailClient.Server("localhost", port, "localhost", port))

    /** 挨拶を返し、クライアントが最初に送ってきた 1 行を記録して切る。 */
    private inner class FakeServer(greeting: String) {
        val received = CopyOnWriteArrayList<String>()

        private val socket = run {
            val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, PASSWORD.toCharArray()) }
            val context = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
            context.serverSocketFactory.createServerSocket(0, 1, InetAddress.getByName("localhost")) as SSLServerSocket
        }
        val port: Int = socket.localPort

        private val worker = thread {
            runCatching {
                socket.use {
                    it.accept().use { connection ->
                        connection.soTimeout = 10_000
                        connection.getOutputStream().apply { write("$greeting\r\n".toByteArray()); flush() }
                        connection.getInputStream().bufferedReader().readLine()?.let(received::add)
                    }
                }
            }
        }

        fun join() = worker.join(15_000)
    }

    private companion object {
        const val ADDRESS = "user@example.com"
        const val PASSWORD = "changeit"
    }
}
