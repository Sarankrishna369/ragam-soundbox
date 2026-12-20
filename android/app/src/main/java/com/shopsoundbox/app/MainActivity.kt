package com.shopsoundbox.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity(), ShopSyncClient.EventsListener {

    private lateinit var prefs: SoundboxPrefs
    private lateinit var syncClient: ShopSyncClient
    private var fgService: SoundboxForegroundService? = null
    private var bound = false

    private val payments = mutableListOf<PaymentEvent>()
    private var connectionLabel = "Connecting"

    // Setup Views
    private lateinit var setupSection: View
    private lateinit var dashboardSection: View
    private lateinit var bottomNavBar: View
    private lateinit var advancedSetupBox: View
    private lateinit var rgRole: RadioGroup
    private lateinit var rbReceiver: RadioButton
    private lateinit var rbSender: RadioButton
    private lateinit var etServerUrl: EditText
    private lateinit var etCreateShopName: EditText
    private lateinit var etCreateShopPin: EditText
    private lateinit var etPairingCode: EditText
    private lateinit var etJoinShopId: EditText
    private lateinit var etJoinShopPin: EditText
    private lateinit var tvSetupStatus: TextView

    // Dashboard Views
    private lateinit var tvSetupAppTitle: TextView
    private lateinit var tvSetupAppSubtitle: TextView
    private lateinit var tvSplashSub: TextView
    private lateinit var tvPairTitle: TextView
    private lateinit var tvDashShopName: TextView
    private lateinit var tvDashMeta: TextView
    private lateinit var tvStepListenerStatus: TextView
    private lateinit var btnTestVerified: Button
    private lateinit var btnGrantListener: Button
    private lateinit var tvHeroBadge: TextView
    private lateinit var tvHeroAmount: TextView
    private lateinit var tvHeroDetails: TextView
    private lateinit var tvTodayTotal: TextView
    private lateinit var tvListeners: TextView

    private lateinit var tabLive: Button
    private lateinit var tabQr: Button
    private lateinit var tabVoice: Button
    private lateinit var tabPair: Button
    private lateinit var panelLive: View
    private lateinit var panelQr: View
    private lateinit var panelVoice: View
    private lateinit var panelPair: View

    private lateinit var llHistoryContainer: LinearLayout
    private lateinit var cbIgnoreBankSms: CheckBox
    private lateinit var etQrInput: EditText
    private lateinit var spQrAppFilter: Spinner
    private lateinit var etQr2Input: EditText
    private lateinit var spQr2AppFilter: Spinner
    private lateinit var cbStrictQr: CheckBox
    private lateinit var tvQrSavedSummary: TextView

    private lateinit var spVoiceLang: Spinner
    private lateinit var spVoicePreset: Spinner
    private lateinit var cbShortPhrase: CheckBox
    private lateinit var cbSpeakLocally: CheckBox
    private lateinit var cbSmsBackup: CheckBox
    private lateinit var etSmsTarget: EditText
    private lateinit var tvWebsiteLink: TextView
    private lateinit var tvPairingCode: TextView

    private val qrFilterKeys = listOf(
        "auto",
        "business_only",
        "phonepe_business",
        "gpay_business",
        "paytm_business",
        "gpay",
        "phonepe",
        "paytm",
        "bhim",
        "all_upi"
    )
    private val qrFilterLabels = listOf(
        "Auto-detect from QR link",
        "Business Apps (GPay/PhonePe/Paytm Biz)",
        "PhonePe Business QR",
        "GPay for Business QR",
        "Paytm for Business QR",
        "Google Pay (Regular / Biz)",
        "PhonePe (Regular / Biz)",
        "Paytm (Regular / Biz)",
        "BHIM UPI",
        "All UPI Apps"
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
        syncClient = ShopSyncClient(prefs)

        bindViews()
        applyFlavorBranding()
        setupSpinners()
        setupListeners()
        requestNotificationPermissionIfNeeded()

        if (prefs.isConfigured()) {
            enterDashboard()
        } else {
            showSetup()
        }

        playSplashAnimation()
    }

    private fun playSplashAnimation() {
        val overlay = findViewById<View>(R.id.splashOverlay)
        val logo = findViewById<View>(R.id.ivSplashLogo)
        val title = findViewById<View>(R.id.tvSplashTitle)
        val sub = findViewById<View>(R.id.tvSplashSub)

        logo.scaleX = 0.72f
        logo.scaleY = 0.72f
        logo.alpha = 0f
        title.alpha = 0f
        title.translationY = 18f
        sub.alpha = 0f
        sub.translationY = 18f

        logo.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(550)
            .setInterpolator(OvershootInterpolator(1.3f))
            .start()

        title.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(220)
            .setDuration(400)
            .start()

        sub.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(340)
            .setDuration(400)
            .start()

        Handler(Looper.getMainLooper()).postDelayed({
            overlay.animate()
                .alpha(0f)
                .setDuration(360)
                .withEndAction { overlay.visibility = View.GONE }
                .start()
        }, 1100)
    }

    override fun onResume() {
        super.onResume()
        if (prefs.isConfigured()) {
            refreshListenerBanner()
        }
    }

    override fun onDestroy() {
        if (bound) {
            fgService?.setUiListener(null)
            unbindService(serviceConn)
            bound = false
        }
        super.onDestroy()
    }

    private fun bindViews() {
        setupSection = findViewById(R.id.setupSection)
        dashboardSection = findViewById(R.id.dashboardSection)
        bottomNavBar = findViewById(R.id.bottomNavBar)
        advancedSetupBox = findViewById(R.id.advancedSetupBox)
        rgRole = findViewById(R.id.rgRole)
        rbReceiver = findViewById(R.id.rbReceiver)
        rbSender = findViewById(R.id.rbSender)
        etServerUrl = findViewById(R.id.etServerUrl)
        etCreateShopName = findViewById(R.id.etCreateShopName)
        etCreateShopPin = findViewById(R.id.etCreateShopPin)
        etPairingCode = findViewById(R.id.etPairingCode)
        etJoinShopId = findViewById(R.id.etJoinShopId)
        etJoinShopPin = findViewById(R.id.etJoinShopPin)
        tvSetupStatus = findViewById(R.id.tvSetupStatus)

        tvSetupAppTitle = findViewById(R.id.tvSetupAppTitle)
        tvSetupAppSubtitle = findViewById(R.id.tvSetupAppSubtitle)
        tvSplashSub = findViewById(R.id.tvSplashSub)
        tvPairTitle = findViewById(R.id.tvPairTitle)
        tvDashShopName = findViewById(R.id.tvDashShopName)
        tvDashMeta = findViewById(R.id.tvDashMeta)
        tvStepListenerStatus = findViewById(R.id.tvStepListenerStatus)
        btnTestVerified = findViewById(R.id.btnTestVerified)
        btnGrantListener = findViewById(R.id.btnGrantListener)
        tvHeroBadge = findViewById(R.id.tvHeroBadge)
        tvHeroAmount = findViewById(R.id.tvHeroAmount)
        tvHeroDetails = findViewById(R.id.tvHeroDetails)
        tvTodayTotal = findViewById(R.id.tvTodayTotal)
        tvListeners = findViewById(R.id.tvListeners)

        tabLive = findViewById(R.id.tabLive)
        tabQr = findViewById(R.id.tabQr)
        tabVoice = findViewById(R.id.tabVoice)
        tabPair = findViewById(R.id.tabPair)
        panelLive = findViewById(R.id.panelLive)
        panelQr = findViewById(R.id.panelQr)
        panelVoice = findViewById(R.id.panelVoice)
        panelPair = findViewById(R.id.panelPair)

        llHistoryContainer = findViewById(R.id.llHistoryContainer)
        cbIgnoreBankSms = findViewById(R.id.cbIgnoreBankSms)
        etQrInput = findViewById(R.id.etQrInput)
        spQrAppFilter = findViewById(R.id.spQrAppFilter)
        etQr2Input = findViewById(R.id.etQr2Input)
        spQr2AppFilter = findViewById(R.id.spQr2AppFilter)
        cbStrictQr = findViewById(R.id.cbStrictQr)
        tvQrSavedSummary = findViewById(R.id.tvQrSavedSummary)

        spVoiceLang = findViewById(R.id.spVoiceLang)
        spVoicePreset = findViewById(R.id.spVoicePreset)
        cbShortPhrase = findViewById(R.id.cbShortPhrase)
        cbSpeakLocally = findViewById(R.id.cbSpeakLocally)
        cbSmsBackup = findViewById(R.id.cbSmsBackup)
        etSmsTarget = findViewById(R.id.etSmsTarget)
        tvWebsiteLink = findViewById(R.id.tvWebsiteLink)
        tvPairingCode = findViewById(R.id.tvPairingCode)
    }

    private fun setupSpinners() {
        spQrAppFilter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, qrFilterLabels)
        spQr2AppFilter.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, qr2FilterLabels)
        spVoiceLang.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voiceLangLabels)
        spVoicePreset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voicePresetLabels)
    }

    private fun setupListeners() {
        findViewById<Button>(R.id.btnToggleAdvanced).setOnClickListener {
            advancedSetupBox.visibility =
                if (advancedSetupBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        findViewById<Button>(R.id.btnPresetEmulator).setOnClickListener {
            etServerUrl.setText("http://10.0.2.2:3100")
        }
        findViewById<Button>(R.id.btnPresetWifi).setOnClickListener {
            etServerUrl.setText("https://ragam-soundbox.onrender.com")
        }
        findViewById<Button>(R.id.btnTestServer).setOnClickListener {
            val url = etServerUrl.text.toString().trim().trimEnd('/')
            showSetupMsg("Checking $url...")
            Thread {
                val ok = try {
                    val c = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).build()
                    c.newCall(Request.Builder().url("$url/api/health").build()).execute().use { it.isSuccessful }
                } catch (_: Exception) {
                    false
                }
                runOnUiThread {
                    showSetupMsg(
                        if (ok) "Server connected at $url ✓"
                        else "Cannot reach $url — check Wi-Fi or server"
                    )
                }
            }.start()
        }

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
                showSetupMsg("Copy the Pairing Code on the Website first, then tap this button")
                return@setOnClickListener
            }
            saveRoleAndServer()
            if (!prefs.applyPairingCode(code)) {
                showSetupMsg("Invalid Pairing Code")
                return@setOnClickListener
            }
            etServerUrl.setText(prefs.serverUrl)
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

        findViewById<Button>(R.id.btnCreateShop).setOnClickListener {
            val name = etCreateShopName.text.toString().trim().ifBlank { "RAGAM" }
            val pin = etCreateShopPin.text.toString().trim()
            saveRoleAndServer()
            showSetupMsg("Creating $name...")
            syncClient.createShop(name, pin) { res ->
                res.onSuccess {
                    tvSetupStatus.visibility = View.GONE
                    enterDashboard()
                    showHowToConnectDialog()
                }.onFailure { err ->
                    showSetupMsg("Error: ${err.message}")
                }
            }
        }

        findViewById<Button>(R.id.btnJoinShop).setOnClickListener {
            saveRoleAndServer()
            val shopId = etJoinShopId.text.toString().trim().uppercase()
            val pin = etJoinShopPin.text.toString().trim()
            if (shopId.isBlank()) {
                showSetupMsg("Enter Store ID")
                return@setOnClickListener
            }
            showSetupMsg("Joining $shopId...")
            syncClient.joinShop(shopId, pin) { res ->
                res.onSuccess { list ->
                    payments.clear()
                    payments.addAll(list)
                    tvSetupStatus.visibility = View.GONE
                    enterDashboard()
                }.onFailure { err ->
                    showSetupMsg("Error: ${err.message}")
                }
            }
        }

        findViewById<Button>(R.id.btnHelpGuide).setOnClickListener {
            showHowToConnectDialog()
        }

        findViewById<Button>(R.id.btnSwitchShop).setOnClickListener {
            stopForegroundAndUnbind()
            prefs.clearShop()
            payments.clear()
            showSetup()
        }

        btnGrantListener.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        tabLive.setOnClickListener { switchTab(0) }
        tabQr.setOnClickListener { switchTab(1) }
        tabVoice.setOnClickListener { switchTab(2) }
        tabPair.setOnClickListener { switchTab(3) }

        findViewById<Button>(R.id.btnTestVerified).setOnClickListener {
            if (!BuildConfig.IS_COUNTER_APP) {
                fgService?.testSpeak(
                    PaymentEvent("voice_test", 150.0, "Rahul Sharma", "GPay", null, true, "test", "")
                )
                return@setOnClickListener
            }
            val qrCfg = prefs.getQrFilter()
            val activeSlot = if (qrCfg.qr1.appFilter != "none") qrCfg.qr1 else qrCfg.qr2
            val samplePkg = when (activeSlot.appFilter) {
                "phonepe_business", "phonepe" -> "com.phonepe.app.business"
                "paytm_business", "paytm" -> "com.paytm.business"
                "gpay_business", "business_only" -> "com.google.android.apps.nbu.paisa.merchant"
                "bhim" -> "in.org.npci.upiapp"
                else -> "com.google.android.apps.nbu.paisa.user"
            }
            val sampleTitle = PaymentParser.detectApp(samplePkg, "", "")
            val sampleMerchant = activeSlot.merchantName.ifBlank { activeSlot.vpa }
            val sampleText = if (sampleMerchant.isNotBlank()) {
                "Received ₹150.00 from Rahul Sharma ($sampleMerchant)"
            } else {
                "Received ₹150.00 from Rahul Sharma"
            }

            val (matchesQr, filterReason) = PaymentParser.matchesQrFilter(samplePkg, sampleTitle, sampleText, qrCfg)
            if (!matchesQr) {
                toast(filterReason)
                return@setOnClickListener
            }

            val parsed = PaymentParser.parse(samplePkg, sampleTitle, sampleText)
            if (parsed.ignored) {
                toast("Ignored: ${parsed.reason}")
                return@setOnClickListener
            }

            if (prefs.bridgeKey.isNotBlank()) {
                syncClient.sendVerifiedPayment(
                    amount = parsed.amount,
                    sender = parsed.sender,
                    app = parsed.app,
                    utr = parsed.utr,
                    isTest = true
                ) { res ->
                    res.onSuccess { status ->
                        toast(if (status == "recorded") "Sent ₹150 to Website ✓" else "Status: $status")
                    }.onFailure { toast("Failed: ${it.message}") }
                }
            } else {
                syncClient.sendSimulatedPayment(parsed.amount, parsed.sender, parsed.app) { res ->
                    res.onSuccess { toast("Sent ₹150 to Website ✓") }
                        .onFailure { toast("Failed: ${it.message}") }
                }
            }
        }

        findViewById<Button>(R.id.btnTestVoice).setOnClickListener {
            prefs.language = voiceLangKeys.getOrElse(spVoiceLang.selectedItemPosition) { "en-IN" }
            prefs.voicePreset = voicePresetKeys.getOrElse(spVoicePreset.selectedItemPosition) { "phonepe_female" }
            prefs.shortPhrase = cbShortPhrase.isChecked
            fgService?.testSpeak(
                PaymentEvent("voice_test", 250.0, "Anitha", "PhonePe Business", null, false, "test", "")
            )
        }

        findViewById<Button>(R.id.btnSaveQrFilter).setOnClickListener {
            val k1 = qrFilterKeys.getOrElse(spQrAppFilter.selectedItemPosition) { "auto" }
            val k2 = qr2FilterKeys.getOrElse(spQr2AppFilter.selectedItemPosition) { "none" }
            val cfg = prefs.saveQrFilter(
                ignoreBankSms = cbIgnoreBankSms.isChecked,
                strictMatch = cbStrictQr.isChecked,
                qr1Raw = etQrInput.text.toString(),
                qr1App = k1,
                qr2Raw = etQr2Input.text.toString(),
                qr2App = k2
            )
            renderQrSummary(cfg)
            toast("Store QR filter saved ✓")
        }

        findViewById<Button>(R.id.btnSaveVoiceSms).setOnClickListener {
            prefs.language = voiceLangKeys.getOrElse(spVoiceLang.selectedItemPosition) { "en-IN" }
            prefs.voicePreset = voicePresetKeys.getOrElse(spVoicePreset.selectedItemPosition) { "phonepe_female" }
            prefs.shortPhrase = cbShortPhrase.isChecked
            prefs.speakLocally = cbSpeakLocally.isChecked
            prefs.smsBackupEnabled = cbSmsBackup.isChecked
            prefs.smsTargetPhone = etSmsTarget.text.toString().trim()
            if (prefs.smsBackupEnabled) {
                requestSmsPermissionsIfNeeded()
            }
            toast("Sound & SMS settings saved ✓")
        }

        findViewById<Button>(R.id.btnCopyWebLink).setOnClickListener {
            copyToClipboard("Store ID", prefs.shopId)
            toast("Store ID (${prefs.shopId}) copied ✓")
        }

        findViewById<Button>(R.id.btnCopyPairing).setOnClickListener {
            copyToClipboard("RAGAM Pairing Code", tvPairingCode.text.toString())
            toast("Pairing code copied! Paste in the other RAGAM app.")
        }
    }

    private fun applyFlavorBranding() {
        val isCounter = BuildConfig.IS_COUNTER_APP
        tvSplashSub.text = BuildConfig.APP_TAG
        if (isCounter) {
            tvSetupAppTitle.text = "RAGAM Counter"
            tvSetupAppSubtitle.text = "Install on the shop counter phone to forward UPI payments"
            tvPairTitle.text = "Pair Your RAGAM Soundbox Phone"
            tabQr.visibility = View.VISIBLE
            tabPair.text = "Pair App"
            btnTestVerified.text = "Send Test ₹150"
            cbSpeakLocally.visibility = View.VISIBLE
        } else {
            tvSetupAppTitle.text = "RAGAM Soundbox"
            tvSetupAppSubtitle.text = "Receive live payment voice alerts on your phone"
            tvPairTitle.text = "Connect RAGAM Counter App"
            tabQr.visibility = View.GONE
            tabPair.text = "Pair App"
            btnTestVerified.text = "Test Bell & Voice"
            cbSpeakLocally.visibility = View.GONE
        }
        // Hide role toggle since each APK has a dedicated role
        rgRole.visibility = View.GONE
    }

    private fun showHowToConnectDialog() {
        val msg = if (BuildConfig.IS_COUNTER_APP) {
            """
            1. Tap 'Allow UPI Alerts' so RAGAM Counter reads GPay / PhonePe / Paytm.

            2. Open 'Pair App' tab -> tap 'Copy Pairing Code'.

            3. Open 'RAGAM Soundbox' app on your phone -> tap 'Paste Pairing Code & Connect'.

            4. Tap 'Send Test ₹150' anytime to test!
            """.trimIndent()
        } else {
            """
            1. On the counter phone, open 'RAGAM Counter' -> 'Pair App' -> Copy Pairing Code.

            2. Paste it here or tap 'Switch' -> 'Paste Pairing Code & Connect'.

            3. Pick your Language & Voice under the 'Sound' tab (English, Malayalam, etc.).
            """.trimIndent()
        }

        AlertDialog.Builder(this)
            .setTitle(if (BuildConfig.IS_COUNTER_APP) "RAGAM Counter Guide" else "RAGAM Soundbox Guide")
            .setMessage(msg)
            .setPositiveButton("Copy Pairing Code") { _, _ ->
                copyToClipboard("RAGAM Pairing Code", tvPairingCode.text.toString())
                toast("Pairing code copied ✓")
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun saveRoleAndServer() {
        prefs.role = if (rbReceiver.isChecked) "receiver" else "sender"
        prefs.serverUrl = etServerUrl.text.toString().trim()
    }

    private fun showSetup() {
        setupSection.visibility = View.VISIBLE
        dashboardSection.visibility = View.GONE
        bottomNavBar.visibility = View.GONE
        etServerUrl.setText(prefs.serverUrl)
        if (prefs.role == "receiver") rbReceiver.isChecked = true else rbSender.isChecked = true
    }

    private fun enterDashboard() {
        setupSection.visibility = View.GONE
        dashboardSection.visibility = View.VISIBLE
        bottomNavBar.visibility = View.VISIBLE

        val name = prefs.shopName.ifBlank { "RAGAM" }
        tvDashShopName.text = name
        updateMetaHeader()
        refreshListenerBanner()

        payments.clear()
        payments.addAll(prefs.loadCachedPayments())
        renderPayments()

        val qrCfg = prefs.getQrFilter()
        cbIgnoreBankSms.isChecked = qrCfg.ignoreBankSms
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
        cbSmsBackup.isChecked = prefs.smsBackupEnabled
        etSmsTarget.setText(prefs.smsTargetPhone)

        val pinInfo = if (prefs.shopPin.isNotBlank()) " • PIN: ${prefs.shopPin}" else ""
        tvWebsiteLink.text = "Store ID: ${prefs.shopId}$pinInfo"
        tvPairingCode.text = prefs.buildPairingCode()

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

    private fun refreshListenerBanner() {
        if (!BuildConfig.IS_COUNTER_APP) {
            tvStepListenerStatus.text = "Soundbox Active — Listening for RAGAM payments"
            tvStepListenerStatus.setTextColor(ContextCompat.getColor(this, R.color.emerald))
            btnGrantListener.visibility = View.GONE
            return
        }
        val enabled = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        if (enabled) {
            tvStepListenerStatus.text = "UPI Notification Access: Active ✓"
            tvStepListenerStatus.setTextColor(ContextCompat.getColor(this, R.color.emerald))
            btnGrantListener.text = "UPI Alerts On ✓"
        } else {
            tvStepListenerStatus.text = "Tap 'Allow UPI Alerts' to read GPay / PhonePe / Paytm"
            tvStepListenerStatus.setTextColor(ContextCompat.getColor(this, R.color.amber))
            btnGrantListener.text = "Allow UPI Alerts"
        }
    }

    private fun switchTab(index: Int) {
        val tabs = listOf(tabLive, tabQr, tabVoice, tabPair)
        val panels = listOf(panelLive, panelQr, panelVoice, panelPair)
        val activeColor = ContextCompat.getColor(this, R.color.emerald)
        val mutedColor = ContextCompat.getColor(this, R.color.text_muted)
        for (i in tabs.indices) {
            val active = i == index
            tabs[i].setTextColor(if (active) activeColor else mutedColor)
            tabs[i].setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            panels[i].visibility = if (active) View.VISIBLE else View.GONE
        }
    }

    private fun updateMetaHeader() {
        val roleTag = if (BuildConfig.IS_COUNTER_APP) "Counter App" else "Soundbox App"
        tvDashMeta.text = "${prefs.shopId} • $roleTag • $connectionLabel"
    }

    private fun renderQrSummary(cfg: QrFilterConfig) {
        val s1 = "${cfg.qr1.appFilter}${if (cfg.qr1.vpa.isNotBlank()) " (${cfg.qr1.vpa})" else ""}"
        val s2 = if (cfg.qr2.appFilter == "none") "Off" else "${cfg.qr2.appFilter}${if (cfg.qr2.vpa.isNotBlank()) " (${cfg.qr2.vpa})" else ""}"
        val smsNote = if (cfg.ignoreBankSms) "Bank SMS Ignored" else "Bank SMS Allowed"
        tvQrSavedSummary.text = "QR1: $s1 | QR2: $s2 | $smsNote"
    }

    private fun getAppBadgeStyle(appName: String): Pair<String, Int> {
        val lower = appName.lowercase(Locale.ROOT)
        return when {
            lower.contains("gpay") || lower.contains("google") -> "G" to Color.parseColor("#1A73E8")
            lower.contains("phonepe") -> "Pe" to Color.parseColor("#5F259F")
            lower.contains("paytm") -> "Py" to Color.parseColor("#00BAF2")
            lower.contains("bhim") -> "B" to Color.parseColor("#EF6C00")
            else -> "₹" to Color.parseColor("#0F9D58")
        }
    }

    private fun renderPayments() {
        val latest = payments.firstOrNull()
        if (latest == null) {
            tvHeroAmount.text = "₹0"
            tvHeroDetails.text = "Waiting for UPI payment..."
            tvHeroBadge.text = "Ready to send alerts"
            tvHeroBadge.setTextColor(ContextCompat.getColor(this, R.color.emerald))
        } else {
            tvHeroAmount.text = "+${formatInr(latest.amount)}"
            tvHeroDetails.text = "${latest.sender} • ${latest.app}"
            tvHeroBadge.text = if (latest.verified) "Verified • Sent to Website" else "Test Alert"
            tvHeroBadge.setTextColor(
                ContextCompat.getColor(this, if (latest.verified) R.color.emerald else R.color.amber)
            )
        }

        llHistoryContainer.removeAllViews()
        if (payments.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No payments yet. Tap 'Send Test ₹150' above!"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                setPadding(36, 42, 36, 42)
                gravity = Gravity.CENTER
                textSize = 13f
            }
            llHistoryContainer.addView(empty)
            return
        }

        val visibleList = payments.take(30)
        visibleList.forEachIndexed { idx, tx ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(30, 24, 30, 24)
            }

            val (badgeChar, badgeColor) = getAppBadgeStyle(tx.app)
            val avatar = TextView(this).apply {
                text = badgeChar
                setTextColor(Color.WHITE)
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(badgeColor)
                }
                layoutParams = LinearLayout.LayoutParams(96, 96).apply { marginEnd = 24 }
            }

            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvSender = TextView(this).apply {
                text = tx.sender
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
            }

            val tvMeta = TextView(this).apply {
                val tag = if (tx.verified) "Verified" else "Test"
                val utrPart = if (!tx.utr.isNullOrBlank()) " • ${tx.utr}" else ""
                text = "${tx.app} • $tag$utrPart"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
                textSize = 11f
            }

            left.addView(tvSender)
            left.addView(tvMeta)

            val tvAmt = TextView(this).apply {
                text = "+${formatInr(tx.amount)}"
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.emerald))
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
            }

            row.addView(avatar)
            row.addView(left)
            row.addView(tvAmt)
            llHistoryContainer.addView(row)

            if (idx < visibleList.lastIndex) {
                val divider = View(this).apply {
                    setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.border_dark))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2)
                }
                llHistoryContainer.addView(divider)
            }
        }
    }

    private fun formatInr(amount: Double): String {
        val fmt = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN"))
        val hasDecimals = Math.round(amount * 100) % 100 != 0L
        fmt.maximumFractionDigits = if (hasDecimals) 2 else 0
        fmt.minimumFractionDigits = if (hasDecimals) 2 else 0
        return fmt.format(amount)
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
        tvTodayTotal.text = formatInr(todayTotal)
        val n = listenerNames.size
        tvListeners.text = "$n device${if (n == 1) "" else "s"} online"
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
        if (todayTotal > 0.0) {
            tvTodayTotal.text = formatInr(todayTotal)
        }
        renderPayments()
    }

    override fun onListenersUpdated(listenerNames: List<String>) {
        val n = listenerNames.size
        tvListeners.text = "$n device${if (n == 1) "" else "s"} online"
    }

    override fun onCleared() {
        payments.clear()
        tvTodayTotal.text = "₹0"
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

    private fun requestSmsPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.SEND_SMS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECEIVE_SMS)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 1002)
        }
    }
}
