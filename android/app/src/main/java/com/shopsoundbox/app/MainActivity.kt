package com.shopsoundbox.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.text.NumberFormat
import java.util.Locale

class MainActivity : AppCompatActivity(), ShopSyncClient.EventsListener {

    private lateinit var prefs: SoundboxPrefs
    private lateinit var syncClient: ShopSyncClient
    private var fgService: SoundboxForegroundService? = null
    private var bound = false
    private var activeScreen = "home" // "home" | "settings" | "history"

    private val payments = mutableListOf<PaymentEvent>()
    private var connectionLabel = "Connecting"

    // Setup Views
    private lateinit var setupSection: View
    private lateinit var dashboardSection: View
    private lateinit var cardCounterSetup: View
    private lateinit var cardSoundboxSetup: View
    private lateinit var tvSetupAppTitle: TextView
    private lateinit var tvSetupAppSubtitle: TextView
    private lateinit var tvSplashSub: TextView
    private lateinit var etCreateShopName: EditText
    private lateinit var etCreateShopPin: EditText
    private lateinit var etPairingCode: EditText
    private lateinit var tvSetupStatus: TextView

    // Dashboard Views
    private lateinit var tvDashShopName: TextView
    private lateinit var tvDashMeta: TextView
    private lateinit var btnSettings: Button
    private lateinit var panelHome: View
    private lateinit var panelHistory: View
    private lateinit var panelSettings: View
    private lateinit var counterHomeActions: View
    private lateinit var counterSettingsGroup: View

    private lateinit var tvStepListenerStatus: TextView
    private lateinit var btnGrantListener: Button
    private lateinit var tvHeroBadge: TextView
    private lateinit var tvHeroAmount: TextView
    private lateinit var tvHeroDetails: TextView
    private lateinit var tvTodayTotal: TextView
    private lateinit var tvTodayCount: TextView
    private lateinit var tvListeners: TextView
    private lateinit var llHistoryContainer: LinearLayout
    private lateinit var llPreviousDaysContainer: LinearLayout

    // Settings Views
    private lateinit var panelQrFilterBox: View
    private lateinit var panelDiagBox: View
    private lateinit var panelVoiceBox: View
    private lateinit var cbAllowBankCredit: SwitchCompat
    private lateinit var etAccountKeyword: EditText
    private lateinit var etQrInput: EditText
    private lateinit var spQrAppFilter: Spinner
    private lateinit var etQr2Input: EditText
    private lateinit var spQr2AppFilter: Spinner
    private lateinit var cbStrictQr: SwitchCompat
    private lateinit var tvQrSavedSummary: TextView
    private lateinit var tvDiagLog: TextView

    private lateinit var spVoiceLang: Spinner
    private lateinit var spVoicePreset: Spinner
    private lateinit var cbShortPhrase: SwitchCompat
    private lateinit var cbSpeakLocally: SwitchCompat
    private lateinit var tvWebsiteLink: TextView
    private lateinit var tvSettingsStoreInfo: TextView

    private val diagReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == SoundboxForegroundService.ACTION_FINISH_APP) {
                finishAndRemoveTask()
            } else {
                refreshDiagLog()
            }
        }
    }

    private val qrFilterKeys = listOf(
        "all_upi",
        "kotak_bank",
        "auto",
        "business_only",
        "phonepe_business",
        "gpay_business",
        "paytm_business",
        "gpay",
        "phonepe",
        "paytm",
        "bhim"
    )
    private val qrFilterLabels = listOf(
        "All UPI & Kotak / Bank Credit Apps",
        "Kotak Mahindra Bank Only",
        "Auto-detect from QR link",
        "Business Apps Only (GPay/PhonePe/Paytm Biz)",
        "PhonePe Business QR",
        "GPay for Business QR",
        "Paytm for Business QR",
        "Google Pay (Regular / Biz)",
        "PhonePe (Regular / Biz)",
        "Paytm (Regular / Biz)",
        "BHIM UPI"
    )
    private val qr2FilterKeys = listOf("none") + qrFilterKeys
    private val qr2FilterLabels = listOf("None (Only 1 QR)") + qrFilterLabels

    private val voiceLangKeys = listOf("en-IN", "ml", "ml+en-IN", "hi", "ta", "te", "kn")
    private val voiceLangLabels = listOf(
        "English (India)",
        "Malayalam (മലയാളം)",
        "Malayalam + English (Bilingual)",
        "Hindi (हिन्दी)",
        "Tamil (தமிழ்)",
        "Telugu (తెలుగు)",
        "Kannada (ಕನ್ನಡ)"
    )

    private val voicePresetKeys = listOf(
        "phonepe_female",
        "soft_female",
        "deep_male",
        "british_studio",
        "australian_warm",
        "chime_only"
    )
    private val voicePresetLabels = listOf(
        "PhonePe Female (Warm & Clear)",
        "Gentle Female (Crisp Store Voice)",
        "Indian Male (Deep & Steady)",
        "British Studio (English)",
        "Australian Warm (English)",
        "Musical Soundbox Chime Only"
    )

    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as SoundboxForegroundService.LocalBinder
            fgService = binder.getService()
            fgService?.setUiListener(this@MainActivity)
            bound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
            fgService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = SoundboxPrefs(this)
        // Reopening the app intentionally resumes background operation
        prefs.userStopped = false
        syncClient = ShopSyncClient(prefs)

        bindViews()
        applyFlavorMode()
        setupSpinners()
        setupListeners()
        requestNotificationPermissionIfNeeded()

        if (prefs.isConfigured()) {
            enterDashboard()
        } else {
            showSetup()
        }

        val filter = IntentFilter().apply {
            addAction(UpiNotificationListener.ACTION_DIAG_UPDATED)
            addAction(SoundboxForegroundService.ACTION_FINISH_APP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(diagReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(diagReceiver, filter)
        }

        playSplashAnimation()
    }

    override fun onResume() {
        super.onResume()
        if (prefs.isConfigured()) {
            refreshListenerStatus()
            refreshDiagLog()
            // Re-evaluate daily 24h reset when returning to the app
            renderPayments()
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(diagReceiver)
        } catch (_: Exception) {
        }
        if (bound) {
            fgService?.setUiListener(null)
            unbindService(serviceConn)
            bound = false
        }
        super.onDestroy()
    }

    private fun playSplashAnimation() {
        val overlay = findViewById<View>(R.id.splashOverlay)
        val glow = findViewById<View>(R.id.splashGlow)
        val ring1 = findViewById<View>(R.id.splashRing1)
        val ring2 = findViewById<View>(R.id.splashRing2)
        val logo = findViewById<View>(R.id.ivSplashLogo)
        val title = findViewById<View>(R.id.tvSplashTitle)
        val sub = findViewById<View>(R.id.tvSplashSub)
        val loaderBar = findViewById<View>(R.id.splashLoaderBar)

        glow.alpha = 0f
        glow.scaleX = 0.6f
        glow.scaleY = 0.6f
        ring1.alpha = 0f
        ring1.scaleX = 0.75f
        ring1.scaleY = 0.75f
        ring2.alpha = 0f
        ring2.scaleX = 0.7f
        ring2.scaleY = 0.7f
        logo.scaleX = 0.68f
        logo.scaleY = 0.68f
        logo.alpha = 0f
        title.alpha = 0f
        title.translationY = 20f
        sub.alpha = 0f
        sub.translationY = 16f

        glow.animate().alpha(1f).scaleX(1.05f).scaleY(1.05f).setDuration(750).start()
        logo.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(600)
            .setInterpolator(OvershootInterpolator(1.25f))
            .start()

        ring1.animate().alpha(0.85f).scaleX(1.18f).scaleY(1.18f).setStartDelay(120).setDuration(850).withEndAction {
            ring1.animate().alpha(0f).scaleX(1.35f).scaleY(1.35f).setDuration(350).start()
        }.start()

        ring2.animate().alpha(0.55f).scaleX(1.22f).scaleY(1.22f).setStartDelay(260).setDuration(900).withEndAction {
            ring2.animate().alpha(0f).scaleX(1.4f).scaleY(1.4f).setDuration(350).start()
        }.start()

        title.animate().alpha(1f).translationY(0f).setStartDelay(200).setDuration(420).start()
        sub.animate().alpha(1f).translationY(0f).setStartDelay(320).setDuration(420).start()

        loaderBar.translationX = -150f
        loaderBar.animate().translationX(280f).setStartDelay(140).setDuration(1150).start()

        Handler(Looper.getMainLooper()).postDelayed({
            overlay.animate()
                .alpha(0f)
                .scaleX(1.02f)
                .scaleY(1.02f)
                .setDuration(380)
                .withEndAction { overlay.visibility = View.GONE }
                .start()
        }, 1350)
    }

    private fun bindViews() {
        setupSection = findViewById(R.id.setupSection)
        dashboardSection = findViewById(R.id.dashboardSection)
        cardCounterSetup = findViewById(R.id.cardCounterSetup)
        cardSoundboxSetup = findViewById(R.id.cardSoundboxSetup)
        tvSetupAppTitle = findViewById(R.id.tvSetupAppTitle)
        tvSetupAppSubtitle = findViewById(R.id.tvSetupAppSubtitle)
        tvSplashSub = findViewById(R.id.tvSplashSub)
        etCreateShopName = findViewById(R.id.etCreateShopName)
        etCreateShopPin = findViewById(R.id.etCreateShopPin)
        etPairingCode = findViewById(R.id.etPairingCode)
        tvSetupStatus = findViewById(R.id.tvSetupStatus)

        tvDashShopName = findViewById(R.id.tvDashShopName)
        tvDashMeta = findViewById(R.id.tvDashMeta)
        btnSettings = findViewById(R.id.btnSettings)
        panelHome = findViewById(R.id.panelHome)
        panelHistory = findViewById(R.id.panelHistory)
        panelSettings = findViewById(R.id.panelSettings)
        counterHomeActions = findViewById(R.id.counterHomeActions)
        counterSettingsGroup = findViewById(R.id.counterSettingsGroup)

        tvStepListenerStatus = findViewById(R.id.tvStepListenerStatus)
        btnGrantListener = findViewById(R.id.btnGrantListener)
        tvHeroBadge = findViewById(R.id.tvHeroBadge)
        tvHeroAmount = findViewById(R.id.tvHeroAmount)
        tvHeroDetails = findViewById(R.id.tvHeroDetails)
        tvTodayTotal = findViewById(R.id.tvTodayTotal)
        tvTodayCount = findViewById(R.id.tvTodayCount)
        tvListeners = findViewById(R.id.tvListeners)
        llHistoryContainer = findViewById(R.id.llHistoryContainer)
        llPreviousDaysContainer = findViewById(R.id.llPreviousDaysContainer)

        panelQrFilterBox = findViewById(R.id.panelQrFilterBox)
        panelDiagBox = findViewById(R.id.panelDiagBox)
        panelVoiceBox = findViewById(R.id.panelVoiceBox)
        cbAllowBankCredit = findViewById(R.id.cbAllowBankCredit)
        etAccountKeyword = findViewById(R.id.etAccountKeyword)
        etQrInput = findViewById(R.id.etQrInput)
        spQrAppFilter = findViewById(R.id.spQrAppFilter)
        etQr2Input = findViewById(R.id.etQr2Input)
        spQr2AppFilter = findViewById(R.id.spQr2AppFilter)
        cbStrictQr = findViewById(R.id.cbStrictQr)
        tvQrSavedSummary = findViewById(R.id.tvQrSavedSummary)
        tvDiagLog = findViewById(R.id.tvDiagLog)

        spVoiceLang = findViewById(R.id.spVoiceLang)
        spVoicePreset = findViewById(R.id.spVoicePreset)
        cbShortPhrase = findViewById(R.id.cbShortPhrase)
        cbSpeakLocally = findViewById(R.id.cbSpeakLocally)
        tvWebsiteLink = findViewById(R.id.tvWebsiteLink)
        tvSettingsStoreInfo = findViewById(R.id.tvSettingsStoreInfo)
    }

    private fun applyFlavorMode() {
        val isCounter = BuildConfig.IS_COUNTER_APP
        tvSplashSub.text = BuildConfig.APP_TAG

        if (isCounter) {
            tvSetupAppTitle.text = "RAGAM Counter"
            tvSetupAppSubtitle.text = "Father's shop counter phone • forwards payment credits"
            cardCounterSetup.visibility = View.VISIBLE
            cardSoundboxSetup.visibility = View.GONE
            counterHomeActions.visibility = View.VISIBLE
            counterSettingsGroup.visibility = View.VISIBLE
            cbSpeakLocally.visibility = View.VISIBLE
        } else {
            tvSetupAppTitle.text = "RAGAM Soundbox"
            tvSetupAppSubtitle.text = "Your phone • speaks every payment live"
            cardCounterSetup.visibility = View.GONE
            cardSoundboxSetup.visibility = View.VISIBLE
            counterHomeActions.visibility = View.GONE
            counterSettingsGroup.visibility = View.GONE
            cbSpeakLocally.visibility = View.GONE
        }
    }

    private fun setupSpinners() {
        spQrAppFilter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, qrFilterLabels)
        spQr2AppFilter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, qr2FilterLabels)
        spVoiceLang.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voiceLangLabels)
        spVoicePreset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voicePresetLabels)
    }

    private fun setupListeners() {
        // Counter Setup (One-Way: Create Store)
        findViewById<Button>(R.id.btnCreateShop).setOnClickListener {
            val name = etCreateShopName.text.toString().trim().ifBlank { "RAGAM" }
            val pin = etCreateShopPin.text.toString().trim()
            showSetupMsg("Starting $name...")
            syncClient.createShop(name, pin) { res ->
                res.onSuccess {
                    tvSetupStatus.visibility = View.GONE
                    enterDashboard()
                }.onFailure { err ->
                    showSetupMsg("Error: ${err.message}")
                }
            }
        }

        // Soundbox Setup (One-Way: Paste Pairing Code from Counter)
        findViewById<Button>(R.id.btnPasteAndConnect).setOnClickListener {
            var code = etPairingCode.text.toString().trim()
            if (code.isBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    code = clip.getItemAt(0).text?.toString()?.trim().orEmpty()
                    etPairingCode.setText(code)
                }
            }
            if (code.isBlank()) {
                showSetupMsg("Copy the Pairing Code from RAGAM Counter -> Settings first")
                return@setOnClickListener
            }
            if (!prefs.applyPairingCode(code)) {
                showSetupMsg("Invalid Pairing Code")
                return@setOnClickListener
            }
            showSetupMsg("Connecting to ${prefs.shopName}...")
            syncClient.joinShop(prefs.shopId, prefs.shopPin) { res ->
                res.onSuccess { list ->
                    payments.clear()
                    payments.addAll(list)
                    tvSetupStatus.visibility = View.GONE
                    enterDashboard()
                }.onFailure { err ->
                    showSetupMsg("Could not connect: ${err.message}")
                }
            }
        }

        // Top-right button toggles Home <-> Settings (or returns Home from Previous Days)
        btnSettings.setOnClickListener {
            if (activeScreen == "home") openScreen("settings") else openScreen("home")
        }

        findViewById<Button>(R.id.btnPreviousDays).setOnClickListener {
            openScreen("history")
        }

        btnGrantListener.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        findViewById<Button>(R.id.btnCopyPairing).setOnClickListener {
            copyToClipboard("RAGAM Pairing Code", prefs.buildPairingCode())
            toast("Pairing code copied! Paste in RAGAM Soundbox.")
        }

        findViewById<Button>(R.id.btnFillKotak).setOnClickListener {
            etAccountKeyword.setText("kotak")
        }

        findViewById<Button>(R.id.btnTestVerified).setOnClickListener {
            syncClient.sendVerifiedPayment(
                amount = 150.0,
                sender = "Rahul Sharma",
                app = "Kotak Bank",
                utr = null,
                isTest = true
            ) { res ->
                res.onSuccess { status ->
                    toast(if (status == "recorded") "Sent ₹150 to Soundbox ✓" else "Status: $status")
                }.onFailure { toast("Failed: ${it.message}") }
            }
        }

        findViewById<Button>(R.id.btnSaveQrFilter).setOnClickListener {
            val k1 = qrFilterKeys.getOrElse(spQrAppFilter.selectedItemPosition) { "all_upi" }
            val k2 = qr2FilterKeys.getOrElse(spQr2AppFilter.selectedItemPosition) { "none" }
            val cfg = prefs.saveQrFilter(
                allowBankCreditAlerts = cbAllowBankCredit.isChecked,
                accountKeyword = etAccountKeyword.text.toString(),
                strictMatch = cbStrictQr.isChecked,
                qr1Raw = etQrInput.text.toString(),
                qr1App = k1,
                qr2Raw = etQr2Input.text.toString(),
                qr2App = k2
            )
            renderQrSummary(cfg)
            toast("Filter settings saved ✓")
        }

        findViewById<Button>(R.id.btnSaveVoiceSms).setOnClickListener {
            prefs.language = voiceLangKeys.getOrElse(spVoiceLang.selectedItemPosition) { "en-IN" }
            prefs.voicePreset = voicePresetKeys.getOrElse(spVoicePreset.selectedItemPosition) { "phonepe_female" }
            prefs.shortPhrase = cbShortPhrase.isChecked
            prefs.speakLocally = cbSpeakLocally.isChecked
            toast("Voice settings saved ✓")
        }

        findViewById<Button>(R.id.btnMenuQrFilter).setOnClickListener {
            toggleSubPanel(panelQrFilterBox)
        }
        findViewById<Button>(R.id.btnMenuDiagLog).setOnClickListener {
            refreshDiagLog()
            toggleSubPanel(panelDiagBox)
        }
        findViewById<Button>(R.id.btnMenuVoice).setOnClickListener {
            toggleSubPanel(panelVoiceBox)
        }

        findViewById<Button>(R.id.btnSwitchShop).setOnClickListener {
            stopForegroundAndUnbind()
            prefs.clearShop()
            payments.clear()
            showSetup()
        }

        val quitAction = View.OnClickListener {
            quitAppPermanently()
        }
        findViewById<Button>(R.id.btnQuitTop).setOnClickListener(quitAction)
        findViewById<Button>(R.id.btnQuitSettings).setOnClickListener(quitAction)
    }

    private fun quitAppPermanently() {
        prefs.userStopped = true
        if (bound) {
            fgService?.setUiListener(null)
            unbindService(serviceConn)
            bound = false
        }
        val quitIntent = Intent(this, SoundboxForegroundService::class.java).apply {
            action = SoundboxForegroundService.ACTION_QUIT
        }
        startService(quitIntent)
        finishAndRemoveTask()
    }

    private fun toggleSubPanel(target: View) {
        val willShow = target.visibility != View.VISIBLE
        panelQrFilterBox.visibility = View.GONE
        panelDiagBox.visibility = View.GONE
        panelVoiceBox.visibility = View.GONE
        target.visibility = if (willShow) View.VISIBLE else View.GONE
    }

    private fun openScreen(screen: String) {
        activeScreen = screen
        panelHome.visibility = if (screen == "home") View.VISIBLE else View.GONE
        panelHistory.visibility = if (screen == "history") View.VISIBLE else View.GONE
        panelSettings.visibility = if (screen == "settings") View.VISIBLE else View.GONE
        btnSettings.text = if (screen == "home") "Settings" else "Back"
        if (screen == "settings") {
            panelQrFilterBox.visibility = View.GONE
            panelDiagBox.visibility = View.GONE
            panelVoiceBox.visibility = View.GONE
            refreshDiagLog()
        } else if (screen == "history") {
            renderPreviousDays()
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun showSetup() {
        setupSection.visibility = View.VISIBLE
        dashboardSection.visibility = View.GONE
        activeScreen = "home"
    }

    private fun enterDashboard() {
        setupSection.visibility = View.GONE
        dashboardSection.visibility = View.VISIBLE
        openScreen("home")

        val name = prefs.shopName.ifBlank { "RAGAM" }
        tvDashShopName.text = name
        updateMetaHeader()
        refreshListenerStatus()

        payments.clear()
        payments.addAll(prefs.loadCachedPayments())
        renderPayments()

        val qrCfg = prefs.getQrFilter()
        cbAllowBankCredit.isChecked = qrCfg.allowBankCreditAlerts
        etAccountKeyword.setText(qrCfg.accountKeyword)
        etQrInput.setText(qrCfg.qr1.rawInput)
        spQrAppFilter.setSelection(qrFilterKeys.indexOf(qrCfg.qr1.appFilter).coerceAtLeast(0))
        etQr2Input.setText(qrCfg.qr2.rawInput)
        spQr2AppFilter.setSelection(qr2FilterKeys.indexOf(qrCfg.qr2.appFilter).coerceAtLeast(0))
        cbStrictQr.isChecked = qrCfg.strictMatch
        renderQrSummary(qrCfg)

        spVoiceLang.setSelection(voiceLangKeys.indexOf(prefs.language).coerceAtLeast(0))
        spVoicePreset.setSelection(voicePresetKeys.indexOf(prefs.voicePreset).coerceAtLeast(0))
        cbShortPhrase.isChecked = prefs.shortPhrase
        cbSpeakLocally.isChecked = prefs.speakLocally

        val pinInfo = if (prefs.shopPin.isNotBlank()) " • PIN: ${prefs.shopPin}" else ""
        tvWebsiteLink.text = "Store ID: ${prefs.shopId}$pinInfo"
        tvSettingsStoreInfo.text = "Connected to ${prefs.shopName} (${prefs.shopId})"

        startAndBindForegroundService()

        syncClient.joinShop(prefs.shopId, prefs.shopPin) { res ->
            res.onSuccess { list ->
                payments.clear()
                payments.addAll(list)
                renderPayments()
            }
        }
    }

    private fun startAndBindForegroundService() {
        val intent = Intent(this, SoundboxForegroundService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, serviceConn, Context.BIND_AUTO_CREATE)
    }

    private fun stopForegroundAndUnbind() {
        if (bound) {
            fgService?.setUiListener(null)
            unbindService(serviceConn)
            bound = false
        }
        stopService(Intent(this, SoundboxForegroundService::class.java))
    }

    private fun refreshListenerStatus() {
        if (!BuildConfig.IS_COUNTER_APP) return
        val enabled = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        if (enabled) {
            tvStepListenerStatus.text = "Payment Alerts Active ✓ (OTPs blocked)"
            tvStepListenerStatus.setTextColor(ContextCompat.getColor(this, R.color.emerald))
            btnGrantListener.text = "Notification Access Enabled ✓"
        } else {
            tvStepListenerStatus.text = "Open Settings -> Allow Payment Notifications"
            tvStepListenerStatus.setTextColor(ContextCompat.getColor(this, R.color.amber))
            btnGrantListener.text = "Allow Payment Notifications"
        }
    }

    private fun refreshDiagLog() {
        val logs = prefs.getDiagLogs()
        tvDiagLog.text = if (logs.isEmpty()) {
            "No payment notifications detected yet."
        } else {
            logs.joinToString("\n")
        }
    }

    private fun updateMetaHeader() {
        val roleTag = if (BuildConfig.IS_COUNTER_APP) "Counter" else "Soundbox"
        tvDashMeta.text = "${prefs.shopId} • $roleTag • $connectionLabel"
    }

    private fun renderQrSummary(cfg: QrFilterConfig) {
        val kw = if (cfg.accountKeyword.isBlank()) "Any" else cfg.accountKeyword
        val bankNote = if (cfg.allowBankCreditAlerts) "Bank Credits ON" else "Bank Credits OFF"
        tvQrSavedSummary.text = "Keyword: $kw | $bankNote | QR1: ${cfg.qr1.appFilter} | QR2: ${cfg.qr2.appFilter}"
    }

    private fun getAppBadgeStyle(appName: String): Pair<String, Int> {
        val lower = appName.lowercase(Locale.ROOT)
        return when {
            lower.contains("kotak") -> "K" to Color.parseColor("#D32F2F")
            lower.contains("gpay") || lower.contains("google") -> "G" to Color.parseColor("#1A73E8")
            lower.contains("phonepe") -> "Pe" to Color.parseColor("#5F259F")
            lower.contains("paytm") -> "Py" to Color.parseColor("#00BAF2")
            lower.contains("bhim") -> "B" to Color.parseColor("#EF6C00")
            else -> "₹" to Color.parseColor("#0F9D58")
        }
    }

    private fun renderPayments() {
        val todayKey = prefs.todayIstKey()
        val todayPayments = payments.filter { prefs.istDateKey(it.timestamp) == todayKey }
        val todaySum = todayPayments.sumOf { it.amount }
        updateTodaySummary(todaySum, todayPayments.size)

        val latest = todayPayments.firstOrNull()
        if (latest == null) {
            tvHeroAmount.text = "₹0"
            tvHeroDetails.text = "Waiting for today's payments..."
            tvHeroBadge.text = if (BuildConfig.IS_COUNTER_APP) "Ready to forward" else "Listening live"
            tvHeroBadge.setTextColor(ContextCompat.getColor(this, R.color.emerald))
        } else {
            tvHeroAmount.text = "+${formatInr(latest.amount)}"
            tvHeroDetails.text = "${latest.sender} • ${latest.app}"
            tvHeroBadge.text = if (latest.verified) "Verified" else "Test"
            tvHeroBadge.setTextColor(
                ContextCompat.getColor(this, if (latest.verified) R.color.emerald else R.color.amber)
            )
        }

        llHistoryContainer.removeAllViews()
        if (todayPayments.isEmpty()) {
            val empty = TextView(this).apply {
                text = if (BuildConfig.IS_COUNTER_APP) {
                    "No payments today yet. Pay ₹1 on your QR or check Previous Days."
                } else {
                    "No payments today yet. Tap Previous Days for earlier records."
                }
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                setPadding(36, 42, 36, 42)
                gravity = Gravity.CENTER
                textSize = 13f
            }
            llHistoryContainer.addView(empty)
            if (activeScreen == "history") renderPreviousDays()
            return
        }

        val visibleList = todayPayments.take(50)
        visibleList.forEachIndexed { idx, tx ->
            llHistoryContainer.addView(buildPaymentRow(tx))
            if (idx < visibleList.lastIndex) {
                val divider = View(this).apply {
                    setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.divider_soft))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2).apply {
                        marginStart = 40
                        marginEnd = 40
                    }
                }
                llHistoryContainer.addView(divider)
            }
        }
        if (activeScreen == "history") renderPreviousDays()
    }

    private fun buildPaymentRow(tx: PaymentEvent): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(40, 26, 40, 26)
        }

        val (badgeChar, badgeColor) = getAppBadgeStyle(tx.app)
        val avatar = TextView(this).apply {
            text = badgeChar
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(badgeColor)
            }
            layoutParams = LinearLayout.LayoutParams(100, 100).apply { marginEnd = 28 }
        }

        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvSender = TextView(this).apply {
            text = tx.sender
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }

        val tvMeta = TextView(this).apply {
            val tag = if (tx.verified) "Verified" else "Test"
            val timeStr = prefs.formatIstTimeOnly(tx.timestamp)
            val timePart = if (timeStr.isNotBlank()) " • $timeStr" else ""
            val utrPart = if (!tx.utr.isNullOrBlank()) " • ${tx.utr}" else ""
            text = "${tx.app}$timePart • $tag$utrPart"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            textSize = 11f
        }

        left.addView(tvSender)
        left.addView(tvMeta)

        val tvAmt = TextView(this).apply {
            text = "+${formatInr(tx.amount)}"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.emerald))
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
        }

        row.addView(avatar)
        row.addView(left)
        row.addView(tvAmt)
        return row
    }

    private fun renderPreviousDays() {
        val todayKey = prefs.todayIstKey()
        val pastGrouped = payments
            .filter { prefs.istDateKey(it.timestamp) != todayKey }
            .groupBy { prefs.istDateKey(it.timestamp) }
            .toSortedMap(compareByDescending { it })

        llPreviousDaysContainer.removeAllViews()
        if (pastGrouped.isEmpty()) {
            val emptyCard = LinearLayout(this).apply {
                setBackgroundResource(R.drawable.bg_card)
                elevation = 4f
                setPadding(40, 48, 40, 48)
                gravity = Gravity.CENTER
            }
            val tv = TextView(this).apply {
                text = "No previous days recorded yet.\nAt midnight (12:00 AM), today's collection resets and moves here automatically."
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                textSize = 13f
            }
            emptyCard.addView(tv)
            llPreviousDaysContainer.addView(emptyCard)
            return
        }

        for ((dateKey, dayList) in pastGrouped) {
            val dayTotal = dayList.sumOf { it.amount }
            val dayLabel = prefs.formatIstDayLabel(dateKey)

            val dayContainer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 24 }
            }

            val txListHolder = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card)
                elevation = 2f
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 10 }
            }

            dayList.forEachIndexed { idx, tx ->
                txListHolder.addView(buildPaymentRow(tx))
                if (idx < dayList.lastIndex) {
                    val divider = View(this).apply {
                        setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.divider_soft))
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2).apply {
                            marginStart = 40
                            marginEnd = 40
                        }
                    }
                    txListHolder.addView(divider)
                }
            }

            val dayButton = Button(this).apply {
                text = "$dayLabel   •   ${formatInr(dayTotal)} (${dayList.size})  ▾"
                isAllCaps = false
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setBackgroundResource(R.drawable.bg_card)
                elevation = 4f
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(40, 32, 40, 32)
                setOnClickListener {
                    val show = txListHolder.visibility != View.VISIBLE
                    txListHolder.visibility = if (show) View.VISIBLE else View.GONE
                    text = "$dayLabel   •   ${formatInr(dayTotal)} (${dayList.size})  ${if (show) "▴" else "▾"}"
                }
            }

            dayContainer.addView(dayButton)
            dayContainer.addView(txListHolder)
            llPreviousDaysContainer.addView(dayContainer)
        }
    }

    private fun formatInr(amount: Double): String {
        val fmt = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"))
        val hasDecimals = Math.round(amount * 100) % 100 != 0L
        fmt.maximumFractionDigits = if (hasDecimals) 2 else 0
        fmt.minimumFractionDigits = if (hasDecimals) 2 else 0
        return fmt.format(amount)
    }

    private fun updateTodaySummary(total: Double, count: Int) {
        prefs.cachedTodayTotal = total
        prefs.cachedTodayCount = count
        tvTodayTotal.text = formatInr(total)
        tvTodayCount.text = "$count payment${if (count == 1) "" else "s"} today"
    }

    override fun onConnectionState(connected: Boolean, label: String) {
        connectionLabel = label
        updateMetaHeader()
    }

    override fun onSnapshot(
        todayTotal: Double,
        todayCount: Int,
        listenerNames: List<String>,
        payments: List<PaymentEvent>
    ) {
        updateTodaySummary(todayTotal, todayCount)
        val n = listenerNames.size
        tvListeners.text = "$n online"
        if (payments.isNotEmpty()) {
            this.payments.clear()
            this.payments.addAll(payments)
            renderPayments()
        }
    }

    override fun onNewPayment(payment: PaymentEvent, todayTotal: Double, todayCount: Int) {
        if (payments.none { it.id == payment.id }) {
            payments.add(0, payment)
        }
        val nextCount = if (todayCount > 0) todayCount else prefs.cachedTodayCount + 1
        val nextTotal = if (todayTotal > 0.0) todayTotal else prefs.cachedTodayTotal + payment.amount
        updateTodaySummary(nextTotal, nextCount)
        renderPayments()
    }

    override fun onListenersUpdated(listenerNames: List<String>) {
        val n = listenerNames.size
        tvListeners.text = "$n online"
    }

    override fun onCleared() {
        payments.clear()
        updateTodaySummary(0.0, 0)
        renderPayments()
    }

    private fun showSetupMsg(msg: String) {
        tvSetupStatus.text = msg
        tvSetupStatus.visibility = View.VISIBLE
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
    }
}
