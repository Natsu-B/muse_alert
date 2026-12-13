package dev.musealert.app

import com.sun.mail.imap.IMAPFolder
import dev.musealert.core.SenderAuthentication
import java.util.Date
import java.util.Properties
import javax.mail.Folder
import javax.mail.Message
import javax.mail.Session
import javax.mail.Store
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.search.AndTerm
import javax.mail.search.ComparisonTerm
import javax.mail.search.MessageIDTerm
import javax.mail.search.ReceivedDateTerm
import javax.mail.search.SubjectTerm

/**
 * 専用 Gmail とのやりとり。SMTP で送り、IMAP でリクエストを探す。
 * 送り先は自分か、設定した AI 用のアドレス (aiAddress) だけ。
 * 認証は Google アカウントの「アプリパスワード」。ブロッキング処理なので IO スレッドで呼ぶ。
 */
class MailClient(
    private val address: String,
    private val appPassword: String,
    private val server: Server = Server.GMAIL,
    private val aiAddress: String? = null,
) {

    /** replyTo は自分か aiAddress のどちらか。リクエストのヘッダーからは決めない。 */
    data class Request(val messageId: String, val subject: String, val replyTo: String)

    /** 接続先。通常は Gmail。デバッグビルドではテスト用サーバーに差し替えられる。 */
    data class Server(
        val smtpHost: String,
        val smtpPort: Int,
        val imapHost: String,
        val imapPort: Int,
        val ssl: Boolean = true,
    ) {
        companion object {
            val GMAIL = Server("smtp.gmail.com", 465, "imap.gmail.com", 993)
        }
    }

    private val imapProtocol = if (server.ssl) "imaps" else "imap"

    private val session: Session = Session.getInstance(
        Properties().apply {
            put("mail.smtp.host", server.smtpHost)
            put("mail.smtp.port", server.smtpPort.toString())
            put("mail.smtp.auth", "true")
            put("mail.smtp.ssl.enable", server.ssl.toString())
            // javax.mail 1.6 は既定では証明書のホスト名を確かめない。確かめないと、通信経路に入った攻撃者が
            // 別のドメインの正規の証明書を出すだけで、アプリパスワードを受け取れてしまう。
            put("mail.smtp.ssl.checkserveridentity", "true")
            put("mail.$imapProtocol.ssl.checkserveridentity", "true")
            put("mail.$imapProtocol.host", server.imapHost)
            put("mail.$imapProtocol.port", server.imapPort.toString())
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "15000")
            put("mail.$imapProtocol.connectiontimeout", "15000")
            put("mail.$imapProtocol.timeout", "15000")
        },
    )

    fun sendToSelf(subject: String, body: String, inReplyTo: String? = null) = send(address, subject, body, inReplyTo)

    /** 宛先は自分か aiAddress だけ。リクエストの Reply-To などには従わない。 */
    fun send(to: String, subject: String, body: String, inReplyTo: String? = null) {
        require(to.equals(address, ignoreCase = true) || to.equals(aiAddress, ignoreCase = true)) { "送信先が許可されていません: $to" }
        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(address))
            setRecipient(Message.RecipientType.TO, InternetAddress(to))
            setSubject(subject, "UTF-8")
            setText(body, "UTF-8")
            if (inReplyTo != null) {
                setHeader("In-Reply-To", inReplyTo)
                setHeader("References", inReplyTo)
            }
        }
        Transport.send(message, address, appPassword)
    }

    /**
     * 受信箱から subjectTag を含むメールを探す。From は偽装できるので、送り主ごとに次のことを確かめる。
     *
     * - 自分: 同じ Message-ID が「送信済み」にもあること、つまりこのアカウント自身が送ったこと。
     * - aiAddress: Gmail が受信時に付けた Authentication-Results で、そのドメインからの送信と認証されたこと。
     */
    fun findRequests(subjectTag: String, since: Date): List<Request> = withStore { store ->
        val sent = findSentFolder(store) ?: error("送信済みフォルダが見つかりません")
        val inbox = store.getFolder("INBOX")
        inbox.open(Folder.READ_ONLY)
        sent.open(Folder.READ_ONLY)
        try {
            inbox.search(AndTerm(SubjectTerm(subjectTag), ReceivedDateTerm(ComparisonTerm.GE, since)))
                .mapNotNull { message ->
                    val id = (message as MimeMessage).messageID ?: return@mapNotNull null
                    // From が複数あるものは、誰からのリクエストか決められないので受け付けない。
                    val from = (message.from?.singleOrNull() as? InternetAddress)?.address ?: return@mapNotNull null
                    val replyTo = when {
                        from.equals(address, ignoreCase = true) ->
                            address.takeIf { sent.search(MessageIDTerm(id)).isNotEmpty() }
                        aiAddress != null && from.equals(aiAddress, ignoreCase = true) ->
                            // 一番上が Gmail の付けたもの。それより下は送信者が書き込める。
                            aiAddress.takeIf { SenderAuthentication.isAuthentic(message.getHeader("Authentication-Results")?.firstOrNull(), aiAddress) }
                        else -> null
                    } ?: return@mapNotNull null
                    Request(id, message.subject.orEmpty(), replyTo)
                }
        } finally {
            inbox.close(false)
            sent.close(false)
        }
    }

    /** 接続とログインだけを試す。設定画面の確認用。 */
    fun checkLogin() = withStore { }

    private fun <T> withStore(block: (Store) -> T): T {
        val store = session.getStore(imapProtocol)
        store.connect(address, appPassword)
        try {
            return block(store)
        } finally {
            store.close()
        }
    }

    /** Gmail の送信済みフォルダは表示言語で名前が変わるので、SPECIAL-USE 属性で探す。 */
    private fun findSentFolder(store: Store): Folder? =
        store.defaultFolder.list("*").firstOrNull { folder ->
            (folder as? IMAPFolder)?.attributes?.any { it.equals("\\Sent", ignoreCase = true) } == true
        }
}
