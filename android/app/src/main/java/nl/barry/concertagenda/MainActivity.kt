package nl.barry.concertagenda

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.Manifest
import android.content.pm.PackageManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.Constraints
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.ExistingWorkPolicy
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    // concertdag: per datum met een kaartje één melding om 9 uur (DayWorker); vandaag na 9 uur maar vóór 18 uur: meteen
    private fun planDays(json: String) {
        val tix = try { org.json.JSONObject(json).optJSONArray("tix") } catch (e: Exception) { null } ?: return
        val wm = WorkManager.getInstance(this)
        val now = System.currentTimeMillis()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val today = fmt.format(java.util.Date(now))
        for (d in (0 until tix.length()).map { tix.getJSONObject(it).optString("d") }.filter { it.length == 10 }.toSet()) {
            val at = java.util.Calendar.getInstance().apply { time = fmt.parse(d) ?: return@apply; set(java.util.Calendar.HOUR_OF_DAY, 9); set(java.util.Calendar.MINUTE, 0) }.timeInMillis
            var delay = at - now
            if (delay < 0) { if (d == today && java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) < 18) delay = 0 else continue }
            val req = OneTimeWorkRequestBuilder<DayWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).setInputData(workDataOf("d" to d)).build()
            wm.enqueueUniqueWork("dayof-$d", ExistingWorkPolicy.KEEP, req)
        }
    }
    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var pendingSave: String? = null
    private var pendingCam: PermissionRequest? = null
    // camera voor 'Koppelen met QR-code': eerst Android-toestemming, dan de pagina toestaan
    private val camPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val r = pendingCam; pendingCam = null
        if (r != null) { if (ok) r.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else r.deny() }
    }
    // meldingen 'Nieuw van jouw bands' (Android 13+ vraagt eenmalig toestemming)
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { askCal() }   // daarna pas de agenda vragen
    // je kaartjes in de agenda van de telefoon (eenmalig toestemming; zeg je nee, dan gebeurt er niets)
    private val calPerm = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r.values.all { it }) syncCal() }
    private fun askCal() {
        val p = getSharedPreferences("bandnews", MODE_PRIVATE)
        if (CalendarSync.allowed(this)) { syncCal(); return }
        if (p.getBoolean("calasked", false)) return
        p.edit().putBoolean("calasked", true).apply()
        calPerm.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
    }
    private fun syncCal() { val ctx = applicationContext; Thread { try { CalendarSync.sync(ctx) } catch (e: Exception) { } }.start() }
    // back-up opslaan: de gebruiker kiest zelf waar (Downloads, Drive, ...)
    private val saveDoc = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data; val txt = pendingSave; pendingSave = null
        if (r.resultCode == RESULT_OK && uri != null && txt != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(txt.toByteArray(Charsets.UTF_8)) }
                android.widget.Toast.makeText(this, "Back-up opgeslagen", android.widget.Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                android.widget.Toast.makeText(this, "Opslaan mislukt: " + e.message, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    // bestand kiezen voor "Archief inlezen" (Excel of CSV van de telefoon)
    private val pick = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        fileCb = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.setBackgroundColor(0x00000000)   // doorzichtig: de startfoto van het venster blijft zichtbaar tot de pagina zelf getekend is
        setContentView(web)
        web.fitsSystemWindows = true
        // startscherm schermvullend: balken weg tot je op het plaatje tikt
        if (savedInstanceState == null) bars(false)
        web.addJavascriptInterface(object {
            @JavascriptInterface fun splashDone() { runOnUiThread { bars(true) } }
            // poster delen (Instagram, WhatsApp, ...): bestand in de cache zetten en het deelmenu van Android openen
            @JavascriptInterface fun shareImage(b64: String, mime: String, text: String) {
                try {
                    val dir = java.io.File(cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                    // bestandsnaam uit de tekst (artiest · zaal · datum, of de naam van het bestand), zodat het in pCloud e.d. herkenbaar opgeslagen wordt
                    val ext = when { mime.contains("png") -> "png"; mime.contains("webp") -> "webp"; mime.contains("pdf") -> "pdf"; mime.contains("jpeg") -> "jpg"; else -> "" }
                    val base = text.lineSequence().first().replace(Regex("[\\\\/:*?\"<>|]+"), " ").replace(Regex("\\s+"), " ").trim().take(90).ifEmpty { "poster" }
                    val name = if (ext.isEmpty() || Regex("\\.[A-Za-z0-9]{1,6}$").containsMatchIn(base)) base else "$base.$ext"
                    val f = java.io.File(dir, name)
                    f.writeBytes(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
                    val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.files", f)
                    val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runOnUiThread { startActivity(Intent.createChooser(i, "Poster delen")) }
                } catch (e: Exception) {
                    runOnUiThread { android.widget.Toast.makeText(this@MainActivity, "Delen mislukt: " + e.message, android.widget.Toast.LENGTH_LONG).show() }
                }
            }
            @JavascriptInterface fun shareText(text: String) {
                runOnUiThread { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Delen")) }
            }
            // infopagina: werken de meldingen? (toestemming, laatste controle, laatste melding, fout)
            @JavascriptInterface fun notifStatus(): String {
                val p = getSharedPreferences("bandnews", MODE_PRIVATE)
                return org.json.JSONObject().put("aan", Notify.allowed(this@MainActivity)).put("agenda", CalendarSync.allowed(this@MainActivity))
                    .put("run", p.getString("lastrun", "")).put("hits", p.getInt("lasthits", -1)).put("note", p.getString("lastnote", "")).put("err", p.getString("lasterr", "")).toString()
            }
            @JavascriptInterface fun testNotify() {
                runOnUiThread {
                    if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) { notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS); return@runOnUiThread }
                    Notify.channel(this@MainActivity, BandWorker.CHANNEL, "Nieuw van jouw artiesten", android.app.NotificationManager.IMPORTANCE_DEFAULT)
                    Notify.send(this@MainActivity, 45, androidx.core.app.NotificationCompat.Builder(this@MainActivity, BandWorker.CHANNEL)
                        .setContentTitle("Testmelding").setContentText("Zo zien de meldingen van je concertagenda eruit 🎸").setAutoCancel(true))
                }
            }
            @JavascriptInterface fun notifSettings() {
                runOnUiThread { try { startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)) } catch (e: Exception) { } }
            }
            @JavascriptInterface fun checkNow() {   // nu meteen naar nieuwe concerten kijken (in plaats van op de volgende ronde te wachten)
                WorkManager.getInstance(this@MainActivity).enqueue(androidx.work.OneTimeWorkRequestBuilder<BandWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
            }
            // lijst met jouw bands (die je zag of met interesse) en wat je al gezien hebt; de achtergrondtaak kijkt elke 6 uur naar nieuwe concerten
            @JavascriptInterface fun setWatch(json: String) {
                getSharedPreferences("bandnews", MODE_PRIVATE).edit().putString("watch", json).apply()
                runOnUiThread {
                    if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                        !getSharedPreferences("bandnews", MODE_PRIVATE).getBoolean("asked", false)) {
                        getSharedPreferences("bandnews", MODE_PRIVATE).edit().putBoolean("asked", true).apply()
                        notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else askCal()
                }
                val req = PeriodicWorkRequestBuilder<BandWorker>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                WorkManager.getInstance(this@MainActivity).enqueueUniquePeriodicWork("bandnews", ExistingPeriodicWorkPolicy.KEEP, req)
                // wekelijks (vrijdag rond 18 uur): nieuw aangekondigd in je favoriete zalen
                val zreq = PeriodicWorkRequestBuilder<VenueWorker>(7, TimeUnit.DAYS).setInitialDelay(VenueWorker.untilFriday(), TimeUnit.MILLISECONDS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                WorkManager.getInstance(this@MainActivity).enqueueUniquePeriodicWork("zalennieuw", ExistingPeriodicWorkPolicy.KEEP, zreq)
                planDays(json)
            }
            @JavascriptInterface fun saveFile(name: String, content: String) {
                runOnUiThread {
                    pendingSave = content
                    saveDoc.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, name))
                }
            }
        }, "AndroidApp")

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = true
            textZoom = 100   // vaste tekstgrootte: de letterinstelling van de telefoon vergroot de agenda niet
            // versie van de app meesturen: de infopagina laat zien welke versie op de telefoon staat
            userAgentString = userAgentString + " ConcertAgendaApp/" + packageManager.getPackageInfo(packageName, 0).versionName
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.host == HOST) return false
                startActivity(Intent(Intent.ACTION_VIEW, uri))   // zaalsites en TicketSwap openen in de browser
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) { bars(true); view.loadUrl("file:///android_asset/offline.html") }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    if (!request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) || request.origin.host != HOST) { request.deny(); return@runOnUiThread }
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                    else { pendingCam = request; camPerm.launch(Manifest.permission.CAMERA) }
                }
            }
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                val img = params.acceptTypes.any { it.startsWith("image") }   // poster toevoegen: foto's; archief: elk bestand
                val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (img) "image/*" else "*/*")
                return try { pick.launch(Intent.createChooser(i, if (img) "Kies een poster" else "Kies je concertlijst")); true }
                catch (e: Exception) { fileCb = null; false }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
        val op = intent?.getStringExtra("open")
        if (savedInstanceState == null) web.loadUrl(if (op in OPENS) "$START#$op" else START) else web.restoreState(savedInstanceState)
    }

    // tik op een melding terwijl de app al open is: de lijst 'Nieuw van jouw bands' of 'Nieuw in je zalen' tonen
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val op = intent.getStringExtra("open")
        if (op in OPENS) web.evaluateJavascript("location.hash='$op'", null)
    }
    private val OPENS = setOf("bandnews", "zalennieuw")

    private fun bars(show: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        if (show) c.show(WindowInsetsCompat.Type.systemBars())
        else {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    companion object {
        const val HOST = "bzwijgers.github.io"
        const val START = "https://bzwijgers.github.io/Concerten/"
    }
}
