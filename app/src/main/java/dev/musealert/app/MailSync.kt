package dev.musealert.app

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.musealert.core.DailyReport
import dev.musealert.core.UsageRequest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * 専用 Gmail とのやりとりをまとめて行う。リクエストへの返信、前日分の日次レポート、手動送信、警告メール。
 *
 * 電力を最も使うのは通信なので、自前のタイマーでは回さず WorkManager に任せる。
 * 画面 OFF の間は 15 分ごとの定期実行（OS が他の処理とまとめ、Doze 中は待たせる）、
 * 画面 ON になったときは前回から間隔が空いていればすぐ実行する。
 */
class MailSync(private val context: Context, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val settings = Settings(context)
    private val reports = UsageReports(context, zone)

    suspend fun run(sendToday: Boolean) = lock.withLock {
        // メールを設定していなくても記録する。しないと、画面 ON のたびに何もしないジョブを積むことになる。
        settings.lastMailCheckMillis = System.currentTimeMillis()
        val config = settings.load()
        if (!settings.mailConfigured(config)) return@withLock
        val client = settings.mailClient(config)
        try {
            val today = LocalDate.now(zone)
            var sent = false
            if (sendToday) sent = send(client, today, inReplyTo = null)

            val since = Date.from(today.minusDays(1).atStartOfDay(zone).toInstant())
            client.findRequests(UsageRequest.SUBJECT_TAG, since)
                .filterNot { settings.isProcessed(it.messageId) }
                .forEach { request ->
                    val date = UsageRequest.parseDate(request.subject, today)
                    if (date != null) sent = send(client, date, inReplyTo = request.messageId, to = request.replyTo) || sent
                    // 送信に失敗しても処理済みにする。壊れたリクエストで送信を繰り返さないため。
                    settings.markProcessed(request.messageId)
                }
            sent = sendDigestIfDue(client, today) || sent
            if (!sent) settings.lastMailStatus = "確認 ${now()}: OK"
        } catch (e: Exception) {
            Log.e(TAG, "mail sync failed", e)
            settings.lastMailStatus = "エラー ${now()}: ${e.message}"
        }
    }

    /**
     * 日付が変わり、その日から続くセッションも終わっていたら、その日の分を送る。
     * 何日か送れなかったときは、送れていない日を古い順に送る。送れなかった日があれば、そこで止めて次回に回す。
     */
    private fun sendDigestIfDue(client: MailClient, today: LocalDate): Boolean {
        val last = settings.lastDigestDate ?: return false
        val ongoing = MonitorState.activeSession?.let { SessionLog(context, zone).dateOf(it) }
        var sent = false
        for (date in DailyReport.datesDue(last, today, MAX_DIGEST_DAYS)) {
            if (date == ongoing) break
            if (!send(client, date, inReplyTo = null)) break
            settings.lastDigestDate = date
            sent = true
        }
        return sent
    }

    /** 送れたら true。失敗は画面に出す状態に残し、例外は投げない。to が null なら自分宛て。 */
    private fun send(client: MailClient, date: LocalDate, inReplyTo: String?, to: String? = null): Boolean = try {
        val partial = date == LocalDate.now(zone)
        val report = reports.build(date)
        if (to == null) client.sendToSelf(report.subject(partial), report.body(), inReplyTo) else client.send(to, report.subject(partial), report.body(), inReplyTo)
        settings.lastMailStatus = "送信 ${now()}: ${report.subject(partial)}" + (to?.let { " → $it" } ?: "")
        true
    } catch (e: Exception) {
        Log.e(TAG, "send report failed", e)
        settings.lastMailStatus = "送信エラー ${now()}: ${e.message}"
        false
    }

    /** 警告メールを自分宛てに送る。送れたとき、または送る設定がないときは true。 */
    suspend fun sendAlert(subject: String, body: String): Boolean = lock.withLock {
        val config = settings.load()
        if (!settings.mailConfigured(config)) return@withLock true
        try {
            settings.mailClient(config).sendToSelf(subject, body)
            settings.lastMailStatus = "送信 ${now()}: $subject"
            true
        } catch (e: Exception) {
            Log.e(TAG, "send alert failed", e)
            settings.lastMailStatus = "送信エラー ${now()}: ${e.message}"
            false
        }
    }

    private fun now() = LocalTime.now(zone).withNano(0)

    companion object {
        private const val TAG = "MailSync"
        private const val PERIODIC = "mail-periodic"
        private const val NOW = "mail-now"
        private const val KEY_SEND_TODAY = "send_today"
        private const val KEY_SUBJECT = "subject"
        private const val KEY_BODY = "body"

        /** OS が使用イベントを残しているのは数日なので、それより前の日次レポートはさかのぼって送らない。 */
        private const val MAX_DIGEST_DAYS = 7

        /** WorkManager の定期実行とすぐの実行が重ならないようにする。 */
        private val lock = Mutex()

        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<MailWorker>(15, TimeUnit.MINUTES)
                .setConstraints(network)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancelPeriodic(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        }

        /** 画面 ON のときに呼ぶ。前回の確認から minIntervalMillis 経っていなければ何もしない。 */
        fun runIfDue(context: Context, minIntervalMillis: Long) {
            if (System.currentTimeMillis() - Settings(context).lastMailCheckMillis < minIntervalMillis) return
            runNow(context, sendToday = false)
        }

        fun runNow(context: Context, sendToday: Boolean) {
            val request = OneTimeWorkRequestBuilder<MailWorker>()
                .setConstraints(network)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY_SEND_TODAY to sendToday))
                .build()
            // 手動送信は取りこぼさないよう追加し、自動の確認は 1 つにまとめる。
            val policy = if (sendToday) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, policy, request)
        }

        internal fun sendToday(params: WorkerParameters) = params.inputData.getBoolean(KEY_SEND_TODAY, false)

        /** 警告メールを送る。警告のたびに 1 通ずつ。通信できるようになるまで WorkManager が待つ。 */
        fun sendAlert(context: Context, subject: String, body: String) {
            val request = OneTimeWorkRequestBuilder<AlertMailWorker>()
                .setConstraints(network)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY_SUBJECT to subject, KEY_BODY to body))
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }

        internal fun alertMail(params: WorkerParameters) =
            params.inputData.getString(KEY_SUBJECT).orEmpty() to params.inputData.getString(KEY_BODY).orEmpty()
    }
}

class MailWorker(context: Context, private val params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        MailSync(applicationContext).run(MailSync.sendToday(params))
        return Result.success()
    }
}

class AlertMailWorker(context: Context, private val params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val (subject, body) = MailSync.alertMail(params)
        val sent = MailSync(applicationContext).sendAlert(subject, body)
        // パスワードの誤りなどで送れないものを試し続けないよう、回数を決めてあきらめる。
        return if (sent || runAttemptCount >= MAX_ATTEMPTS) Result.success() else Result.retry()
    }

    private companion object {
        const val MAX_ATTEMPTS = 4
    }
}
