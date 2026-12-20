package com.shopsoundbox.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.LinkedList
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

class SoundboxSpeaker(context: Context, private val prefs: SoundboxPrefs) : TextToSpeech.OnInitListener {

    private val appCtx = context.applicationContext
    private var tts: TextToSpeech? = TextToSpeech(appCtx, this)
    private var ready = false
    private val queue = LinkedList<PaymentEvent>()
    private var speaking = false
    private val handler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).build()
    private val ttsCacheDir = File(appCtx.cacheDir, "tts_cache").apply { mkdirs() }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    handler.post {
                        speaking = false
                        drain()
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    handler.post {
                        speaking = false
                        drain()
                    }
                }
            })
            drain()
        }
    }

    fun speak(payment: PaymentEvent) {
        handler.post {
            queue.add(payment)
            if (!speaking) {
                drain()
            }
        }
    }

    private fun drain() {
        if (speaking) return
        val next = queue.poll() ?: return
        speaking = true

        Thread {
            playPhonePeStyleChime()

            val preset = prefs.voicePreset
            if (preset == "chime_only") {
                handler.post {
                    speaking = false
                    drain()
                }
                return@Thread
            }

            val langSetting = prefs.language
            val langs = if (langSetting.contains("+")) langSetting.split("+") else listOf(langSetting)
            var playedViaServer = true

            for (lang in langs) {
                val text = buildText(next, lang, prefs.shopName, prefs.shortPhrase)
                val targetLang = when {
                    preset == "british_studio" && lang.startsWith("en") -> "en-GB"
                    preset == "australian_warm" && lang.startsWith("en") -> "en-AU"
                    else -> lang
                }
                if (!playServerNaturalMp3(text, targetLang, preset)) {
                    playedViaServer = false
                    break
                }
            }

            if (playedViaServer) {
                handler.post {
                    speaking = false
                    drain()
                }
            } else {
                handler.post { speakLocalFallback(next) }
            }
        }.start()
    }

    private fun playServerNaturalMp3(text: String, lang: String, preset: String): Boolean {
        return try {
            val hash = MessageDigest.getInstance("SHA-1")
                .digest("$lang|$text".toByteArray())
                .joinToString("") { "%02x".format(it) }
            val file = File(ttsCacheDir, "$hash.mp3")

            if (!file.exists() || file.length() == 0L) {
                val url = "${prefs.serverUrl}/api/tts?lang=${URLEncoder.encode(lang, "UTF-8")}&text=${URLEncoder.encode(text, "UTF-8")}"
                val req = Request.Builder().url(url).build()
                httpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return false
                    val bytes = res.body?.bytes() ?: return false
                    file.writeBytes(bytes)
                }
            }

            val lock = Object()
            var finished = false
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                prepare()
                val params = PlaybackParams().apply {
                    speed = 1.03f
                    pitch = when (preset) {
                        "deep_male" -> 0.85f
                        "soft_female" -> 1.06f
                        else -> 1.0f
                    }
                }
                playbackParams = params
                setOnCompletionListener {
                    synchronized(lock) {
                        finished = true
                        lock.notifyAll()
                    }
                }
                setOnErrorListener { _, _, _ ->
                    synchronized(lock) {
                        finished = true
                        lock.notifyAll()
                    }
                    true
                }
                start()
            }

            synchronized(lock) {
                if (!finished) lock.wait(9000)
            }
            mp.release()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun speakLocalFallback(next: PaymentEvent) {
        if (!ready) {
            speaking = false
            drain()
            return
        }
        val lang = prefs.language.split("+").firstOrNull() ?: "en-IN"
        tts?.language = Locale.forLanguageTag(if (lang == "ml") "ml-IN" else lang)
        tts?.setSpeechRate(0.96f)
        tts?.setPitch(if (prefs.voicePreset == "deep_male") 0.85f else 1.04f)
        val text = buildText(next, lang, prefs.shopName, prefs.shortPhrase)
        val res = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
        if (res != TextToSpeech.SUCCESS) {
            speaking = false
            drain()
        }
    }

    private fun playPhonePeStyleChime() {
        try {
            val sampleRate = 22050
            val totalSeconds = 0.48
            val totalSamples = (sampleRate * totalSeconds).toInt()
            val pcm = ShortArray(totalSamples)

            data class BellNote(val freq: Double, val startSec: Double, val durSec: Double, val amp: Double)
            val notes = listOf(
                BellNote(659.25, 0.00, 0.22, 0.24),
                BellNote(987.77, 0.12, 0.36, 0.28)
            )

            for (i in 0 until totalSamples) {
                val t = i.toDouble() / sampleRate
                var sample = 0.0
                for (n in notes) {
                    val dt = t - n.startSec
                    if (dt >= 0.0 && dt <= n.durSec) {
                        val attack = minOf(1.0, dt / 0.012)
                        val decay = exp(-dt * 5.8)
                        val fundamental = sin(2.0 * PI * n.freq * dt)
                        val shimmer = 0.20 * sin(2.0 * PI * (n.freq * 2.0) * dt) * exp(-dt * 8.5)
                        sample += (fundamental + shimmer) * attack * decay * n.amp
                    }
                }
                val clamped = maxOf(-0.95, minOf(0.95, sample))
                pcm[i] = (clamped * Short.MAX_VALUE).toInt().toShort()
            }

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()

            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((totalSeconds * 1000).toLong())
            track.stop()
            track.release()
        } catch (_: Exception) {
            // ignore
        }
    }

    private fun buildText(tx: PaymentEvent, lang: String, shopName: String, shortMode: Boolean): String {
        val rupees = floor(tx.amount).toInt()
        val paise = ((tx.amount - rupees) * 100.0).roundToInt()
        val amtEn = if (paise > 0) "$rupees rupees and $paise paise" else "$rupees rupees"
        val hasSender = !shortMode && tx.sender.isNotBlank() && !tx.sender.equals("Customer", ignoreCase = true)

        if (shortMode) {
            return when (lang) {
                "ml" -> "$rupees രൂപ ലഭിച്ചു."
                "hi" -> "$rupees रुपये प्राप्त हुए."
                "ta" -> "$rupees ரூபாய் பெறப்பட்டது."
                "te" -> "$rupees రూపాయలు అందింది."
                "kn" -> "$rupees ರೂಪಾಯಿ ಸ್ವೀಕರಿಸಲಾಗಿದೆ."
                else -> "$amtEn received."
            }
        }

        return when (lang) {
            "ml" -> {
                val amt = if (paise > 0) "$rupees രൂപ $paise പൈസ" else "$rupees രൂപ"
                if (hasSender) "${tx.sender} അയച്ച $amt ${tx.app} വഴി ലഭിച്ചു." else "$amt ${tx.app} വഴി ലഭിച്ചു."
            }
            "hi" -> {
                if (hasSender) "${tx.sender} से ${tx.app} द्वारा $rupees रुपये प्राप्त हुए." else "${tx.app} द्वारा $rupees रुपये प्राप्त हुए."
            }
            "ta" -> {
                if (hasSender) "${tx.sender} அனுப்பிய $rupees ரூபாய் ${tx.app} மூலம் பெறப்பட்டது." else "$rupees ரூபாய் ${tx.app} மூலம் பெறப்பட்டது."
            }
            "te" -> {
                if (hasSender) "${tx.app} ద్వారా ${tx.sender} నుండి $rupees రూపాయలు అందింది." else "${tx.app} ద్వారా $rupees రూపాయలు అందింది."
            }
            "kn" -> {
                if (hasSender) "${tx.app} ಮೂಲಕ ${tx.sender} ಅವರಿಂದ $rupees ರೂಪಾಯಿ ಸ್ವೀಕರಿಸಲಾಗಿದೆ." else "${tx.app} ಮೂಲಕ $rupees ರೂಪಾಯಿ ಸ್ವೀಕರಿಸಲಾಗಿದೆ."
            }
            else -> {
                if (hasSender) "Received $amtEn on $shopName from ${tx.sender} via ${tx.app}." else "Received $amtEn on $shopName via ${tx.app}."
            }
        }
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}
