package dev.musealert.core

/**
 * 外部のアドレス (AI 用のメールアドレス) から届いたメールが、本当にそのドメインから送られたかを判定する。
 *
 * From は誰でも書けるので、受信したサーバー (Gmail) が付ける Authentication-Results を見る。
 * 送信者も同じ名前のヘッダーを書き込めるため、受信サーバーが最後に付けた一番上のものだけを渡すこと。
 * 次のどちらかなら認証済みとする。
 *
 * - dmarc=pass で、header.from が From のドメインと一致する
 * - dkim=pass で、署名のドメイン (header.d、または header.i の @ 以降) が From のドメインと一致する
 *
 * 確かめられるのはドメインまで。同じドメインの別のユーザーが From を偽れないことは、送信側のサービスに任せる。
 */
object SenderAuthentication {
    const val GMAIL = "mx.google.com"

    private val COMMENT = Regex("""\([^()]*\)""")
    private val SPACE = Regex("""\s+""")

    fun isAuthentic(topHeader: String?, fromAddress: String, authServId: String = GMAIL): Boolean {
        val domain = fromAddress.substringAfterLast('@', "").lowercase()
        if (topHeader == null || domain.isEmpty()) return false
        val parts = topHeader.replace(COMMENT, " ").replace(SPACE, " ").split(';').map { it.trim() }
        if (!parts.first().substringBefore(' ').equals(authServId, ignoreCase = true)) return false
        return parts.drop(1).any { result ->
            val fields = result.split(' ').filter { it.isNotEmpty() }
            val method = fields.firstOrNull()?.lowercase() ?: return@any false
            val props = fields.drop(1)
                .map { it.split('=', limit = 2) }
                .filter { it.size == 2 }
                .associate { (key, value) -> key.lowercase() to value.trim('"').lowercase() }
            when (method) {
                "dmarc=pass" -> props["header.from"] == domain
                "dkim=pass" -> props["header.d"] == domain || props["header.i"]?.substringAfterLast('@') == domain
                else -> false
            }
        }
    }
}
