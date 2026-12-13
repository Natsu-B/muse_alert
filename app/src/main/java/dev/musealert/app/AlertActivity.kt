package dev.musealert.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings as SystemSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.musealert.core.UsageAlert
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 全画面の警告。対象アプリの上に開き、今の連続使用時間と今日の合計を出す。
 *
 * 開いている間は対象アプリが前面から外れるので、猶予時間を過ぎるとセッションは終わる。
 * 猶予内に「続ける」で戻れば、同じセッションが続く。
 */
class AlertActivity : ComponentActivity() {
    private var alert by mutableStateOf<UsageAlert?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alert = intent.toAlert()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    alert?.let { AlertScreen(it) }
                }
            }
        }
    }

    /** 表示中に再通知が来たら、新しい値に差し替える。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        alert = intent.toAlert()
    }

    @Composable
    private fun AlertScreen(alert: UsageAlert) {
        Column(
            Modifier
                .safeDrawingPadding()
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(alert.label, style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(16.dp))
            Text("いまの連続使用", style = MaterialTheme.typography.titleMedium)
            Text(duration(alert.sessionMinutes), style = MaterialTheme.typography.displayLarge)
            Text("目標 ${alert.thresholdMinutes}分", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            Text("今日の合計", style = MaterialTheme.typography.titleMedium)
            Text(duration(alert.todayMinutes), style = MaterialTheme.typography.displayMedium)
            Text("${clock(alert.alertedAtMillis)} 時点", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(32.dp))
            Button(onClick = { goHome() }, modifier = Modifier.fillMaxWidth()) { Text("やめてホームに戻る") }
            OutlinedButton(onClick = { finish() }, modifier = Modifier.fillMaxWidth()) { Text("続ける") }
        }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun duration(minutes: Long) = if (minutes < 60) "${minutes}分" else "${minutes / 60}時間${minutes % 60}分"

    private fun clock(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(CLOCK)

    private fun Intent.toAlert(): UsageAlert? {
        val pkg = getStringExtra(EXTRA_PACKAGE) ?: return null
        return UsageAlert(
            packageName = pkg,
            label = getStringExtra(EXTRA_LABEL).orEmpty(),
            sessionStartMillis = getLongExtra(EXTRA_SESSION_START, 0),
            alertedAtMillis = getLongExtra(EXTRA_ALERTED_AT, 0),
            todayMillis = getLongExtra(EXTRA_TODAY, 0),
            thresholdMinutes = getIntExtra(EXTRA_THRESHOLD, 0),
            alertNumber = getIntExtra(EXTRA_ALERT_NUMBER, 0),
        )
    }

    companion object {
        private const val EXTRA_PACKAGE = "package"
        private const val EXTRA_LABEL = "label"
        private const val EXTRA_SESSION_START = "session_start"
        private const val EXTRA_ALERTED_AT = "alerted_at"
        private const val EXTRA_TODAY = "today"
        private const val EXTRA_THRESHOLD = "threshold"
        private const val EXTRA_ALERT_NUMBER = "alert_number"
        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

        /** バックグラウンドから画面を開けるのは「他のアプリの上に重ねて表示」を許可されているときだけ。 */
        fun canShow(context: Context): Boolean = SystemSettings.canDrawOverlays(context)

        /** 開けたら true。開けないときは通知だけになる。 */
        fun show(context: Context, alert: UsageAlert): Boolean {
            if (!canShow(context)) return false
            context.startActivity(
                Intent(context, AlertActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(EXTRA_PACKAGE, alert.packageName)
                    .putExtra(EXTRA_LABEL, alert.label)
                    .putExtra(EXTRA_SESSION_START, alert.sessionStartMillis)
                    .putExtra(EXTRA_ALERTED_AT, alert.alertedAtMillis)
                    .putExtra(EXTRA_TODAY, alert.todayMillis)
                    .putExtra(EXTRA_THRESHOLD, alert.thresholdMinutes)
                    .putExtra(EXTRA_ALERT_NUMBER, alert.alertNumber),
            )
            return true
        }
    }
}
