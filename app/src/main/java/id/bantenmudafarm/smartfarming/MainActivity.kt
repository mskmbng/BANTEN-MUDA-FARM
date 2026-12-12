package id.bantenmudafarm.smartfarming

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.google.firebase.messaging.FirebaseMessaging

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private val notificationChannelId = "smart_farming_recommendations"
    private val notificationPermissionRequest = 701

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        createNotificationChannel()
        requestNotificationPermissionIfNeeded()

        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.databaseEnabled = true
        webView.settings.allowFileAccess = true
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // Bridge token FCM ke sesi Supabase yang aktif di halaman web.
                webView.evaluateJavascript(
                    """
                    window.onAndroidFcmToken = async function(token) {
                      window.__bmfAndroidFcmToken = token;
                      if (typeof sb === 'undefined' || !sb.auth) return;
                      const syncToken = async (session) => {
                        try {
                          let activeSession = session;
                          if (!activeSession?.user) {
                            const { data, error } = await sb.auth.getSession();
                            if (error) throw error;
                            activeSession = data.session;
                          }
                          if (!activeSession?.user) return;
                          const { error: saveError } = await sb.from('device_push_tokens').upsert({
                            user_id: activeSession.user.id,
                            token: window.__bmfAndroidFcmToken,
                            platform: 'android',
                            updated_at: new Date().toISOString()
                          }, { onConflict: 'user_id,token' });
                          if (saveError) console.warn('FCM token sync failed:', saveError.message);
                        } catch (e) { console.warn('FCM token sync error:', e); }
                      };
                      await syncToken();
                      if (!window.__bmfAndroidAuthListenerInstalled) {
                        window.__bmfAndroidAuthListenerInstalled = true;
                        sb.auth.onAuthStateChange((event, session) => {
                          if (session?.user && window.__bmfAndroidFcmToken) {
                            setTimeout(() => syncToken(session), 0);
                          }
                        });
                      }
                    };
                    if (window.AndroidNotification) AndroidNotification.getFcmToken('onAndroidFcmToken');
                    """.trimIndent(),
                    null
                )
            }
        }
        webView.addJavascriptInterface(AndroidNotificationBridge(this, webView), "AndroidNotification")

        if (savedInstanceState == null) {
            webView.loadUrl("file:///android_asset/index.html")
        } else {
            webView.restoreState(savedInstanceState)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                notificationChannelId,
                "Rekomendasi Smart Farming",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Pemberitahuan rekomendasi dan peringatan dari Smart Farming"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                notificationPermissionRequest
            )
        }
    }

    class AndroidNotificationBridge(private val context: Context, private val webView: WebView) {
        @JavascriptInterface
        fun getFcmToken(callbackName: String) {
            if (!callbackName.matches(Regex("[A-Za-z_$][A-Za-z0-9_$]*"))) return
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { token ->
                    val safeToken = org.json.JSONObject.quote(token)
                    webView.post { webView.evaluateJavascript("$callbackName($safeToken)", null) }
                }
        }
        @JavascriptInterface
        fun show(title: String?, message: String?) {
            val safeTitle = title?.take(80)?.ifBlank { "Smart Farming" } ?: "Smart Farming"
            val safeMessage = message?.take(240)?.ifBlank { "Ada informasi baru." }
                ?: "Ada informasi baru."

            val notification = NotificationCompat.Builder(context, "smart_farming_recommendations")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(safeTitle)
                .setContentText(safeMessage)
                .setStyle(NotificationCompat.BigTextStyle().bigText(safeMessage))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .build()

            if (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED
            ) {
                NotificationManagerCompat.from(context)
                    .notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }
}
