/**
 * RAGAM Soundbox Audio Engine
 * Plays a warm PhonePe-style harmonic chime followed by real natural neural/Google voice MP3s
 * fetched via /api/tts (with offline fallback to browser speechSynthesis).
 */

export const LANGUAGE_OPTIONS = [
  { id: 'en-IN', label: 'English (India)' },
  { id: 'ml', label: 'Malayalam (മലയാളം)' },
  { id: 'ml+en-IN', label: 'Malayalam + English (Bilingual)' },
  { id: 'hi', label: 'Hindi (हिन्दी)' },
  { id: 'ta', label: 'Tamil (தமிழ்)' },
  { id: 'te', label: 'Telugu (తెలుగు)' },
  { id: 'kn', label: 'Kannada (ಕನ್ನಡ)' },
];

export const VOICE_PRESETS = [
  { id: 'phonepe_female', label: 'PhonePe Female (Warm & Clear)', ttsLangOverride: '', detune: 0, rate: 1.04 },
  { id: 'soft_female', label: 'Gentle Female (Crisp Store Voice)', ttsLangOverride: '', detune: 90, rate: 1.02 },
  { id: 'deep_male', label: 'Indian Male (Deep & Steady)', ttsLangOverride: '', detune: -260, rate: 1.02 },
  { id: 'british_studio', label: 'British Studio (English)', ttsLangOverride: 'en-GB', detune: 0, rate: 1.02 },
  { id: 'australian_warm', label: 'Australian Warm (English)', ttsLangOverride: 'en-AU', detune: 0, rate: 1.02 },
  { id: 'chime_only', label: 'Musical Soundbox Chime Only (No Voice)', ttsLangOverride: '', detune: 0, rate: 1.0 },
];

const AMOUNT_UNIT = {
  'en-IN': { unit: 'rupees', single: 'rupee', paise: 'paise', and: 'and' },
  ml: { unit: 'രൂപ', single: 'രൂപ', paise: 'പൈസ', and: 'ഉം' },
  hi: { unit: 'रुपये', single: 'रुपया', paise: 'पैसे', and: 'और' },
  ta: { unit: 'ரூபாய்', single: 'ரூபாய்', paise: 'பைசா', and: 'மற்றும்' },
  te: { unit: 'రూపాయలు', single: 'రూపాయి', paise: 'పైసలు', and: '' },
  kn: { unit: 'ರೂಪಾಯಿ', single: 'ರೂಪಾಯಿ', paise: 'ಪೈಸೆ', and: 'ಮತ್ತು' },
};

export function formatAmountForSpeech(amount, lang = 'en-IN') {
  const num = Math.round(Number(amount) * 100) / 100;
  const rupees = Math.floor(num);
  const paise = Math.round((num - rupees) * 100);
  const words = AMOUNT_UNIT[lang] || AMOUNT_UNIT['en-IN'];

  const rupeeWord = rupees === 1 ? words.single : words.unit;
  if (paise > 0) {
    const joiner = words.and ? ` ${words.and} ` : ' ';
    return `${rupees} ${rupeeWord}${joiner}${paise} ${words.paise}`;
  }
  return `${rupees} ${rupeeWord}`;
}

export function buildAnnouncementText(tx, lang = 'en-IN', shopName = 'RAGAM', shortMode = false) {
  const amt = formatAmountForSpeech(tx.amount, lang);
  const hasNamedSender = !shortMode && tx.sender && tx.sender.toLowerCase() !== 'customer';
  const app = tx.app || 'UPI';

  if (shortMode) {
    switch (lang) {
      case 'ml':
        return `${amt} ലഭിച്ചു.`;
      case 'hi':
        return `${amt} प्राप्त हुए.`;
      case 'ta':
        return `${amt} பெறப்பட்டது.`;
      case 'te':
        return `${amt} అందింది.`;
      case 'kn':
        return `${amt} ಸ್ವೀಕರಿಸಲಾಗಿದೆ.`;
      default:
        return `${amt} received.`;
    }
  }

  switch (lang) {
    case 'ml':
      return hasNamedSender
        ? `${tx.sender} അയച്ച ${amt} ${app} വഴി ലഭിച്ചു.`
        : `${amt} ${app} വഴി ലഭിച്ചു.`;
    case 'hi':
      return hasNamedSender
        ? `${tx.sender} से ${app} द्वारा ${amt} प्राप्त हुए.`
        : `${app} द्वारा ${amt} प्राप्त हुए.`;
    case 'ta':
      return hasNamedSender
        ? `${tx.sender} அனுப்பிய ${amt} ${app} மூலம் பெறப்பட்டது.`
        : `${amt} ${app} மூலம் பெறப்பட்டது.`;
    case 'te':
      return hasNamedSender
        ? `${app} ద్వారా ${tx.sender} నుండి ${amt} అందింది.`
        : `${app} ద్వారా ${amt} అందింది.`;
    case 'kn':
      return hasNamedSender
        ? `${app} ಮೂಲಕ ${tx.sender} ಅವರಿಂದ ${amt} ಸ್ವೀಕರಿಸಲಾಗಿದೆ.`
        : `${app} ಮೂಲಕ ${amt} ಸ್ವೀಕರಿಸಲಾಗಿದೆ.`;
    default:
      return hasNamedSender
        ? `Received ${amt} on ${shopName} from ${tx.sender} via ${app}.`
        : `Received ${amt} on ${shopName} via ${app}.`;
  }
}

export class SoundboxVoice {
  constructor() {
    this.enabled = false;
    this.audioCtx = null;
    this.queue = [];
    this.speaking = false;
    this.settings = {
      language: 'en-IN',
      voicePreset: 'phonepe_female',
      rate: 1.0,
      chime: true,
      shortPhrase: false,
      shopName: 'RAGAM',
    };
    this.onStateChange = null;
  }

  updateSettings(partial) {
    this.settings = { ...this.settings, ...partial };
  }

  async unlock() {
    try {
      const AudioCtx = window.AudioContext || window.webkitAudioContext;
      if (AudioCtx) {
        if (!this.audioCtx) {
          this.audioCtx = new AudioCtx();
        }
        if (this.audioCtx.state === 'suspended') {
          await this.audioCtx.resume();
        }
      }
      const wasEnabled = this.enabled;
      this.enabled = true;
      if (!wasEnabled) {
        await this.playChime();
      }
      this.onStateChange?.();
      return true;
    } catch {
      this.enabled = true;
      this.onStateChange?.();
      return false;
    }
  }

  disable() {
    this.enabled = false;
    this.queue = [];
    this.speaking = false;
    if ('speechSynthesis' in window) {
      window.speechSynthesis.cancel();
    }
    this.onStateChange?.();
  }

  /**
   * Signature warm PhonePe-style harmonic ding-dong soundbox chime.
   */
  playChime() {
    return new Promise((resolve) => {
      if (!this.settings.chime || !this.audioCtx) {
        resolve();
        return;
      }
      try {
        const ctx = this.audioCtx;
        if (ctx.state === 'suspended') {
          ctx.resume().catch(() => {});
        }
        const now = ctx.currentTime;
        const notes = [
          { freq: 659.25, start: 0.00, dur: 0.24, gain: 0.22 }, // E5
          { freq: 987.77, start: 0.13, dur: 0.42, gain: 0.26 }, // B5
        ];

        for (const n of notes) {
          const osc1 = ctx.createOscillator();
          const osc2 = ctx.createOscillator();
          const gainNode = ctx.createGain();
          const harmonicGain = ctx.createGain();

          osc1.type = 'sine';
          osc1.frequency.setValueAtTime(n.freq, now + n.start);

          osc2.type = 'triangle';
          osc2.frequency.setValueAtTime(n.freq * 2, now + n.start);
          harmonicGain.gain.setValueAtTime(0.14, now + n.start);

          gainNode.gain.setValueAtTime(0.0001, now + n.start);
          gainNode.gain.linearRampToValueAtTime(n.gain, now + n.start + 0.015);
          gainNode.gain.exponentialRampToValueAtTime(0.0001, now + n.start + n.dur);

          osc1.connect(gainNode);
          osc2.connect(harmonicGain);
          harmonicGain.connect(gainNode);
          gainNode.connect(ctx.destination);

          osc1.start(now + n.start);
          osc2.start(now + n.start);
          osc1.stop(now + n.start + n.dur + 0.03);
          osc2.stop(now + n.start + n.dur + 0.03);
        }
        setTimeout(resolve, 460);
      } catch {
        resolve();
      }
    });
  }

  async _playNaturalServerVoice(text, lang, preset) {
    const targetLang =
      preset.ttsLangOverride && lang.startsWith('en') ? preset.ttsLangOverride : lang;
    const url = `/api/tts?lang=${encodeURIComponent(targetLang)}&text=${encodeURIComponent(text)}`;

    const res = await fetch(url);
    if (!res.ok) throw new Error('TTS fetch failed');
    const arrayBuffer = await res.arrayBuffer();

    if (!this.audioCtx) {
      const AudioCtx = window.AudioContext || window.webkitAudioContext;
      if (AudioCtx) this.audioCtx = new AudioCtx();
    }
    if (this.audioCtx && this.audioCtx.state === 'suspended') {
      await this.audioCtx.resume();
    }

    const decoded = await this.audioCtx.decodeAudioData(arrayBuffer);
    await new Promise((resolve) => {
      const source = this.audioCtx.createBufferSource();
      const gain = this.audioCtx.createGain();
      source.buffer = decoded;
      source.playbackRate.value = Math.max(0.75, Math.min(1.4, (preset.rate || 1.0) * (Number(this.settings.rate) || 1.0)));
      if (typeof source.detune !== 'undefined' && preset.detune) {
        source.detune.value = preset.detune;
      }
      gain.gain.value = 1.15;

      source.connect(gain);
      gain.connect(this.audioCtx.destination);
      source.onended = resolve;
      source.start(0);
    });
  }

  _speakBrowserFallback(text, lang) {
    return new Promise((resolve) => {
      if (!('speechSynthesis' in window)) {
        resolve();
        return;
      }
      const utterance = new SpeechSynthesisUtterance(text);
      utterance.lang = lang === 'ml' ? 'ml-IN' : lang;
      utterance.rate = Number(this.settings.rate) || 0.98;
      let settled = false;
      const done = () => {
        if (settled) return;
        settled = true;
        clearTimeout(timer);
        resolve();
      };
      utterance.onend = done;
      utterance.onerror = done;
      const timer = setTimeout(done, 8000);
      window.speechSynthesis.speak(utterance);
    });
  }

  async _speakLine(text, lang, preset) {
    try {
      await this._playNaturalServerVoice(text, lang, preset);
    } catch {
      await this._speakBrowserFallback(text, lang);
    }
  }

  enqueue(tx) {
    if (!this.enabled) return;
    this.queue.push(tx);
    if (!this.speaking) {
      this._drain();
    }
  }

  async _drain() {
    this.speaking = true;
    while (this.queue.length > 0 && this.enabled) {
      const tx = this.queue.shift();
      await this.playChime();

      const preset = VOICE_PRESETS.find((p) => p.id === this.settings.voicePreset) || VOICE_PRESETS[0];
      if (preset.id === 'chime_only') {
        continue;
      }

      const shopName = this.settings.shopName || 'RAGAM';
      const shortMode = Boolean(this.settings.shortPhrase);
      const settingLang = this.settings.language || 'en-IN';

      if (settingLang.includes('+')) {
        const parts = settingLang.split('+');
        for (const l of parts) {
          if (!this.enabled) break;
          await this._speakLine(buildAnnouncementText(tx, l, shopName, shortMode), l, preset);
        }
      } else {
        await this._speakLine(
          buildAnnouncementText(tx, settingLang, shopName, shortMode),
          settingLang,
          preset
        );
      }
    }
    this.speaking = false;
  }
}
