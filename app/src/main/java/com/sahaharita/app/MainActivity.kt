package com.sahaharita.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import org.json.JSONObject
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import java.io.File

class MainActivity : ComponentActivity() {

    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val START_URL = "https://$HOST/assets/index.html"
        private val NAVY = Color.parseColor("#0F1F4D")
    }

    private lateinit var web: WebView

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private var pendingGeo: Pair<String, GeolocationPermissions.Callback>? = null

    private val pickMultipleImages =
        registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
            deliverFiles(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
        }
    private val pickOne =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            deliverFiles(uri?.let { arrayOf(it) })
        }
    private val takePicture =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val u = cameraUri
            deliverFiles(if (ok && u != null) arrayOf(u) else null)
        }
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val granted = result.values.any { it }
            pendingGeo?.let { (origin, cb) -> cb.invoke(origin, granted, false) }
            pendingGeo = null
            if (!granted) toast("Konum izni verilmedi. Mesafeler için Ayarlar'dan izin verebilirsiniz.")
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) toast("Bildirim izni verilmedi; takip saatinde uyarı gelmez.")
            else askExactAlarmOnce()
        }

    private val callerIdRole =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (CallerId.state(this) == "on") {
                toast("Arayanı tanı açıldı.")
                ensureNotificationPermission()
                if (!CallerOverlay.canShow(this)) askOverlay()
            } else {
                // Bazı telefonlar (özellikle Samsung) izin penceresini göstermiyor: ayarlardan seçtir
                showCallerIdSettingsHelp()
            }
            web.evaluateJavascript("window.AndroidApp && AndroidApp.refreshCallerId()", null)
        }

    private val folderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                FileStore.setTree(this, uri)
                toast("Yedek klasörü seçildi: " + FileStore.folderName(this))
                web.evaluateJavascript("window.GeoDashPro && (GeoDashPro.updateFsUI(), GeoDashPro.androidBackupNow(true));", null)
            } catch (e: Exception) {
                toast("Bu klasöre yazma izni alınamadı, başka bir klasör seçin")
            }
        }

    private val overlaySettings =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (CallerOverlay.canShow(this)) toast("Arayan kartı açıldı. Ayarlar'daki \"Dene\" ile görebilirsiniz.")
            web.evaluateJavascript("window.AndroidApp && AndroidApp.refreshCallerId()", null)
        }

    fun requestOverlay() {
        if (CallerOverlay.canShow(this)) { toast("Zaten açık"); return }
        try {
            overlaySettings.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try { overlaySettings.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) } catch (_: Exception) { toast("Ayarlar açılamadı") }
        }
    }

    private fun askOverlay() {
        AlertDialog.Builder(this)
            .setTitle("Arayan bilgisi ekranın üstünde açılsın mı?")
            .setMessage("Müşteriyi aradığınızda ya da müşteri sizi aradığında ünvanı, durumu, takibi ve son notu arama ekranının üstünde bir kartta gösterilir; bilgiler aramanın altında kalmaz.\n\nAçılan ekranda GeoDash Pro için \"Diğer uygulamaların üzerinde göster\" iznini açın.")
            .setPositiveButton("Aç") { _, _ -> requestOverlay() }
            .setNegativeButton("Sadece bildirim yeter", null)
            .show()
    }

    /** Excel / rapor kaydedilince: nerede olduğunu göster, Aç ya da Paylaş */
    fun showSavedFile(where: String, uri: Uri, mime: String) {
        AlertDialog.Builder(this)
            .setTitle("Dosya kaydedildi ✓")
            .setMessage(where)
            .setPositiveButton("Aç") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (e: ActivityNotFoundException) {
                    toast("Bu dosyayı açacak uygulama yok. Excel ya da Google E-Tablolar'ı yükleyin, ya da Paylaş ile gönderin.")
                } catch (e: Exception) {
                    toast("Dosya açılamadı: ${e.message}")
                }
            }
            .setNeutralButton("Paylaş") { _, _ ->
                try {
                    val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = android.content.ClipData.newRawUri("", uri)
                    startActivity(Intent.createChooser(send, "Paylaş"))
                } catch (e: Exception) {
                    toast("Paylaşılamadı: ${e.message}")
                }
            }
            .setNegativeButton("Tamam", null)
            .show()
    }

    fun pickFolder() {
        try {
            folderPicker.launch(FileStore.treeUri(this))
        } catch (e: Exception) {
            toast("Klasör seçici açılamadı")
        }
    }

    private fun showCallerIdSettingsHelp() {
        AlertDialog.Builder(this)
            .setTitle("Ayarlardan seçmeniz gerekiyor")
            .setMessage("Telefonunuz izni bu ekrandan vermiyor. Açılacak ayarlarda:\n\n• Samsung: \"Arayan kimliği ve spam koruması uygulaması\" (ya da \"Arayan kimliği ve spam uygulaması\")\n• Diğer telefonlar: \"Arayan kimliği ve spam uygulaması\"\n\nbölümüne girip GeoDash Pro'yu seçin, sonra uygulamaya geri dönün.")
            .setPositiveButton("Ayarları aç") { _, _ ->
                val intents = listOf(
                    Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
                    Intent(Settings.ACTION_SETTINGS)
                )
                for (i in intents) {
                    try { startActivity(i); return@setPositiveButton } catch (_: Exception) {}
                }
                toast("Ayarlar açılamadı")
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    // ----- Doğrudan arama: tuş takımı açılmadan arar, müşteri kartını arama ekranının üstünde gösterir -----
    private var pendingCallUri: Uri? = null
    private var askOverlayOnResume = false
    private val callPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val u = pendingCallUri
            pendingCallUri = null
            if (!granted) getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("callDenied", true).apply()
            if (u != null) { if (granted) startCall(u) else openExternal(u.toString()) }
        }

    private fun placeCall(uri: Uri) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            startCall(uri); return
        }
        if (getSharedPreferences("ui", MODE_PRIVATE).getBoolean("callDenied", false)) {
            openExternal(uri.toString()); return   // izin verilmediyse eskisi gibi tuş takımı açılır
        }
        pendingCallUri = uri
        callPermission.launch(Manifest.permission.CALL_PHONE)
    }

    private fun startCall(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_CALL, uri))
        } catch (e: Exception) {
            openExternal(uri.toString()); return
        }
        val number = uri.schemeSpecificPart ?: return
        val rec = CallerId.find(this, number) ?: return
        if (CallerOverlay.canShow(this)) {
            web.postDelayed({ CallerOverlay.show(this, rec, number, outgoing = true) }, 1500)
        } else {
            val prefs = getSharedPreferences("ui", MODE_PRIVATE)
            if (!prefs.getBoolean("askedOverlayCall", false)) {
                prefs.edit().putBoolean("askedOverlayCall", true).apply()
                askOverlayOnResume = true
            }
        }
    }

    lateinit var sync: NearbySync
    private var syncPermCallback: ((Boolean) -> Unit)? = null
    private val syncPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
            val ok = res.values.all { it }
            syncPermCallback?.invoke(ok)
            syncPermCallback = null
        }

    fun requestSyncPermissions(cb: (Boolean) -> Unit) {
        val need = NearbySync.permissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (need.isEmpty()) { cb(true); return }
        syncPermCallback = cb
        syncPermission.launch(need.toTypedArray())
    }

    fun evalJs(js: String) {
        runOnUiThread { if (::web.isInitialized) web.evaluateJavascript(js, null) }
    }

    private var pageLoaded = false
    private var rootView: LinearLayout? = null
    private var bottomBarView: View? = null

    private var printWeb: WebView? = null
    private var pendingDaySum = false

    private val speechLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val txt = res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (txt.isNotEmpty()) web.evaluateJavascript("window.__speechResult && window.__speechResult(" + JSONObject.quote(txt) + ")", null)
        }

    /** Sesli not: telefonun konuşma tanıma ekranı (Türkçe). */
    fun startSpeech() {
        runOnUiThread {
            try {
                speechLauncher.launch(Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Notunuzu söyleyin"))
            } catch (_: Exception) { toast("Bu telefonda sesle yazma bulunamadı (Google uygulaması gerekli)") }
        }
    }

    /** Barkod / QR: Google Play hizmetlerinin tarayıcısı (kamera izni gerekmez). */
    fun scanBarcode() {
        runOnUiThread {
            try {
                com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(this).startScan()
                    .addOnSuccessListener { b ->
                        val v = b.rawValue.orEmpty()
                        web.evaluateJavascript("window.__scanResult && window.__scanResult(" + JSONObject.quote(v) + ")", null)
                    }
                    .addOnFailureListener { e -> toast("Barkod okunamadı: ${e.message ?: ""}") }
            } catch (e: Exception) { toast("Barkod okuyucu açılamadı") }
        }
    }

    /** Raporu PDF olarak kaydetmek için Android yazdırma penceresini açar ("PDF olarak kaydet"). */
    fun printHtml(html: String, title: String) {
        runOnUiThread {
            try {
                val pw = WebView(this)
                printWeb = pw
                pw.settings.javaScriptEnabled = false
                pw.webViewClient = object : android.webkit.WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        val pm = getSystemService(android.content.Context.PRINT_SERVICE) as android.print.PrintManager
                        val attrs = android.print.PrintAttributes.Builder()
                            .setMediaSize(android.print.PrintAttributes.MediaSize.ISO_A4)
                            .setColorMode(android.print.PrintAttributes.COLOR_MODE_COLOR)
                            .build()
                        pm.print(title, view.createPrintDocumentAdapter(title), attrs)
                    }
                }
                pw.loadDataWithBaseURL("https://$HOST/", html, "text/html", "utf-8", null)
            } catch (e: Exception) {
                toast("PDF hazırlanamadı: ${e.message}")
            }
        }
    }

    /** Parmak izi / yüz: Android 10+ (ek kütüphane gerekmez). */
    fun bioAvailable(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val bm = getSystemService(android.hardware.biometrics.BiometricManager::class.java) ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                bm.canAuthenticate(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK) == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
            else @Suppress("DEPRECATION") (bm.canAuthenticate() == android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS)
        } catch (_: Exception) { false }
    }

    fun bioAuth() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runOnUiThread { bioAuthQ() }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun bioAuthQ() {
        try {
            val exec = mainExecutor
            val prompt = android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle("GeoDash Pro")
                .setSubtitle("Kilidi açmak için doğrulayın")
                .setNegativeButton("PIN gir", exec) { _, _ -> }
                .build()
            prompt.authenticate(android.os.CancellationSignal(), exec, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) {
                    web.evaluateJavascript("window.__bioResult && window.__bioResult(true)", null)
                }
            })
        } catch (_: Exception) {}
    }

    /** Ekran görüntüsü ve son uygulamalar önizlemesini engeller. */
    fun setSecure(on: Boolean) {
        runOnUiThread {
            if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    /** Koyu tema açılınca alt çubuk ve kenarlar koyulaşır, simgeler açık renge döner. */
    fun setDarkBars(dark: Boolean) {
        runOnUiThread {
            val bg = if (dark) Color.rgb(15, 21, 36) else Color.WHITE
            rootView?.setBackgroundColor(bg)
            bottomBarView?.setBackgroundColor(bg)
            WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = !dark
        }
    }
    private var pendingOpenUid: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Reminders.createChannel(this)
        pendingOpenUid = intent?.getStringExtra(Reminders.EXTRA_UID)?.takeIf { it.isNotBlank() }
        pendingDaySum = intent?.getBooleanExtra(DaySummary.EXTRA, false) == true
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )

        // Üst çubuk alanı lacivert (uygulamanın başlığıyla aynı), alt çubuk alanı beyaz
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val topBar = View(this).apply { setBackgroundColor(NAVY) }
        web = WebView(this)
        val bottomBar = View(this).apply { setBackgroundColor(Color.WHITE) }
        rootView = root
        bottomBarView = bottomBar
        root.addView(topBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0))
        root.addView(web, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(bottomBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0))
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            topBar.layoutParams = (topBar.layoutParams as LinearLayout.LayoutParams).apply { height = bars.top }
            bottomBar.layoutParams = (bottomBar.layoutParams as LinearLayout.LayoutParams).apply { height = maxOf(bars.bottom, ime.bottom) }
            root.setPadding(bars.left, 0, bars.right, 0)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)

        sync = NearbySync(this)
        setupWebView()
        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) {
            web.loadUrl(START_URL)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Sayfa kendi pencerelerini (detay, ayarlar) tarayıcı geçmişine işliyor: geri tuşu onları kapatır
                if (web.canGoBack()) {
                    web.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain(HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/sync/", WebViewAssetLoader.InternalStoragePathHandler(this, File(filesDir, "sync").apply { mkdirs() }))
            .build()

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            setGeolocationEnabled(true)
            allowFileAccess = false
            allowContentAccess = true
            textZoom = 100
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        web.addJavascriptInterface(Bridge(this), "Android")

        web.webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoader.shouldInterceptRequest(request.url)

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                pageLoaded = true
                openPendingRecord()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == HOST) return false
                if (url.scheme == "tel") { placeCall(url); return true }
                // tel:, mailto:, wa.me, Google Haritalar vb. telefonun kendi uygulamasında açılır
                openExternal(url.toString())
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                if (hasLocationPermission()) {
                    callback.invoke(origin, true, false)
                } else {
                    pendingGeo = origin to callback
                    locationPermission.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    )
                }
            }

            override fun onShowFileChooser(
                webView: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val accept = params.acceptTypes.joinToString(",").lowercase()
                val wantsImage = accept.contains("image")
                return try {
                    when {
                        wantsImage && params.isCaptureEnabled -> {
                            val dir = File(cacheDir, "camera").apply { mkdirs() }
                            dir.listFiles()?.forEach { it.delete() }
                            val file = File(dir, "evrak_${System.currentTimeMillis()}.jpg")
                            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
                            cameraUri = uri
                            takePicture.launch(uri)
                        }
                        wantsImage && params.mode == FileChooserParams.MODE_OPEN_MULTIPLE ->
                            pickMultipleImages.launch("image/*")
                        wantsImage -> pickOne.launch("image/*")
                        else -> pickOne.launch("*/*") // Excel ve yedek dosyaları
                    }
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    toast("Dosya seçici açılamadı")
                    false
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(DaySummary.EXTRA, false)) { pendingDaySum = true; openPendingRecord() }
        intent.getStringExtra(Reminders.EXTRA_UID)?.takeIf { it.isNotBlank() }?.let {
            pendingOpenUid = it
            openPendingRecord()
        }
    }

    /** Bildirime dokunulduysa ilgili kaydın detay penceresini açar. */
    private fun openPendingRecord() {
        if (pendingDaySum && pageLoaded) {
            pendingDaySum = false
            web.postDelayed({ web.evaluateJavascript("window.GeoDashPro && GeoDashPro.openDaySummary && GeoDashPro.openDaySummary();", null) }, 900)
        }
        val uid = pendingOpenUid ?: return
        if (!pageLoaded) return
        pendingOpenUid = null
        web.postDelayed({
            web.evaluateJavascript(
                "window.GeoDashPro && GeoDashPro.selectRecord(" + JSONObject.quote(uid) + ");", null
            )
        }, 600)
    }

    /** Hatırlatma kurulunca bir kez: bildirim izni ve (Android 12+) tam saat izni. */
    fun ensureReminderPermissions() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            val prefs = getSharedPreferences("ui", MODE_PRIVATE)
            if (!prefs.getBoolean("askedNotif", false)) {
                prefs.edit().putBoolean("askedNotif", true).apply()
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            return
        }
        askExactAlarmOnce()
    }

    fun requestCallerId() {
        when (CallerId.state(this)) {
            "unsupported" -> toast("Bu özellik Android 10 ve üzeri telefonlarda çalışır.")
            "on" -> toast("Arayanı tanı zaten açık.")
            else -> try {
                val rm = getSystemService(RoleManager::class.java)
                callerIdRole.launch(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
            } catch (e: Exception) {
                toast("İzin ekranı açılamadı")
            }
        }
    }

    /** Listede numaralı kayıt varsa bir kez sorar. */
    fun offerCallerIdOnce() {
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getBoolean("askedCallerId", false)) return
        prefs.edit().putBoolean("askedCallerId", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Arayan müşteriyi tanıyalım mı?")
            .setMessage("Rehberde kayıtlı olmayan ama listenizde olan bir numara aradığında; ünvanı, durumu, takibi ve son notu bildirimle gösterilir.\n\nAçılan ekranda GeoDash Pro'yu \"Arayan kimliği ve spam uygulaması\" olarak seçin. Aramalarınıza karışılmaz, hiçbir bilgi telefondan çıkmaz.")
            .setPositiveButton("Aç") { _, _ -> requestCallerId() }
            .setNegativeButton("Şimdi değil", null)
            .show()
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun askExactAlarmOnce() {
        if (Reminders.canScheduleExact(this) || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getBoolean("askedExact", false)) return
        prefs.edit().putBoolean("askedExact", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Hatırlatmalar tam saatinde gelsin mi?")
            .setMessage("Telefon bekleme modundayken bildirimler birkaç dakika gecikebilir. Tam saatinde gelmesi için açılan ekranda GeoDash Pro'ya \"Alarm ve hatırlatıcı\" izni verin.")
            .setPositiveButton("İzin ver") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    toast("Ayarlar açılamadı")
                }
            }
            .setNegativeButton("Şimdi değil", null)
            .show()
    }

    private fun deliverFiles(uris: Array<Uri>?) {
        fileCallback?.onReceiveValue(uris)
        fileCallback = null
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun openExternal(url: String) {
        try {
            val intent = if (url.startsWith("intent:")) {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            toast("Bu bağlantıyı açacak uygulama bulunamadı")
        } catch (e: Exception) {
            toast("Bağlantı açılamadı")
        }
    }

    fun toast(msg: String) {
        runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    // Pil: arka planda sayfanın zamanlayıcıları (hatırlatma kontrolü, yedek kontrolü vb.) durdurulur.
    // Birkaç saniye beklenir ki çıkarken başlayan otomatik yedek tamamlansın.
    private val pauseTimersTask = Runnable { if (::web.isInitialized) web.pauseTimers() }

    override fun onResume() {
        super.onResume()
        web.removeCallbacks(pauseTimersTask)
        web.resumeTimers()
        web.onResume()
        if (askOverlayOnResume) {
            askOverlayOnResume = false
            askOverlay()
        }
    }

    override fun onPause() {
        web.onPause()
        web.postDelayed(pauseTimersTask, 4000)
        super.onPause()
    }

    override fun onDestroy() {
        if (::sync.isInitialized) sync.stop()
        web.destroy()
        super.onDestroy()
    }
}
