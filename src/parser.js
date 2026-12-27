/**
 * Indian UPI & Bank Credit Notification Parser.
 * Extracts incoming payment events while strictly filtering out debits,
 * outgoing payments, OTPs, promotional messages, and UPI collect requests.
 */

const PACKAGE_APP_MAP = {
  'com.google.android.apps.nbu.paisa.user': 'GPay',
  'com.google.android.apps.nbu.paisa.merchant': 'GPay Business',
  'com.phonepe.app': 'PhonePe',
  'com.phonepe.app.business': 'PhonePe Business',
  'net.one97.paytm': 'Paytm',
  'com.paytm.business': 'Paytm Business',
  'in.org.npci.upiapp': 'BHIM',
  'com.amazon.mShop.android.shopping': 'Amazon Pay',
  'com.fampay.in': 'FamPay',
  'com.whatsapp': 'WhatsApp Pay',
};

const REJECT_PATTERNS = [
  /\b(requested|requesting|collect\s*request|payment\s*request|has\s*requested|sent\s*(?:you\s*)?a\s*request|approve\s*(?:to\s*)?pay)\b/i,
  /\b(declined|failed|unsuccessful|expired|cancelled|canceled|reversed|pending|processing|timed\s*out)\b/i,
  /\b(otp|one[\s-]*time\s*password|verification\s*code|cvv|mpin|upi\s*pin)\b/i,
  /\b(debited|withdrawn|spent|deducted|you\s*paid|you\s*sent|paid\s*to|sent\s*to|transferred\s*to|transfer\s*to|auto[\s-]*pay|mandate|recharge\s*successful|bill\s*paid)\b/i,
  /\bsent\s+(?:rs\.?|₹|inr)\b/i,
  /\b(cashback\s*offer|win\s*up\s*to|flat\s*\d+%\s*off|scratch\s*card|reward\s*unlocked)\b/i,
];

const CREDIT_PATTERNS = [
  /\b(received|credited|paid\s*you|has\s*paid\s*you|paid\s*by|money\s*received|payment\s*received|credited\s*by|credited\s*to|deposited)\b/i,
];

const AMOUNT_REGEX = /(?:₹|rs\.?|inr)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)/i;

const SENDER_PATTERNS = [
  // "Rahul Sharma paid you ₹500"
  /^([A-Za-z][A-Za-z0-9 ._-]{1,35}?)\s+(?:has\s+)?paid\s+you\b/i,
  // "Received ₹500 from Rahul Sharma via UPI"
  /\b(?:received|credited|payment\s*received|money\s*received)[^.\n]*?\bfrom\s+([A-Za-z0-9][A-Za-z0-9 .@_+-]{1,40}?)(?=\s+(?:via|on|in|into|to|at|for|ref(?:no)?|utr|rrn|txn|upi|with|successful)\b|[.,!?\n]|$)/i,
  // Generic "from <Sender>"
  /\bfrom\s+([A-Za-z0-9][A-Za-z0-9 .@_+-]{1,40}?)(?=\s+(?:via|on|in|into|to|at|for|ref(?:no)?|utr|rrn|txn|upi|with|successful)\b|[.,!?\n]|$)/i,
  // "paid by <Sender>"
  /\bpaid\s+by\s+([A-Za-z0-9][A-Za-z0-9 .@_+-]{1,40}?)(?=\s+(?:via|on|in|into|to|at|for|ref(?:no)?|utr|rrn|txn|upi|with|successful)\b|[.,!?\n]|$)/i,
];

const UTR_PATTERNS = [
  /\b(?:utr|upi\s*ref(?:\s*no\.?|\s*id)?|ref(?:\s*no\.?|\s*id)?|txn(?:\s*id)?)\s*[:#-]?\s*([A-Za-z0-9]{10,22})\b/i,
  /\b([0-9]{12})\b/,
];

export function detectApp({ packageName = '', title = '', text = '' } = {}) {
  const pkg = String(packageName).trim().toLowerCase();
  if (pkg && PACKAGE_APP_MAP[pkg]) {
    return PACKAGE_APP_MAP[pkg];
  }

  const combined = `${title} ${text}`.toLowerCase();
  if (combined.includes('google pay for business') || combined.includes('gpay business')) return 'GPay Business';
  if (combined.includes('google pay') || combined.includes('gpay')) return 'GPay';
  if (combined.includes('phonepe business')) return 'PhonePe Business';
  if (combined.includes('phonepe')) return 'PhonePe';
  if (combined.includes('paytm for business') || combined.includes('paytm business')) return 'Paytm Business';
  if (combined.includes('paytm')) return 'Paytm';
  if (combined.includes('bhim')) return 'BHIM';
  if (combined.includes('amazon pay')) return 'Amazon Pay';
  if (combined.includes('fampay')) return 'FamPay';
  if (combined.includes('a/c') || combined.includes('acct') || combined.includes('credited')) return 'Bank SMS';
  return 'UPI';
}

export function cleanSenderName(raw) {
  if (!raw) return 'Customer';
  const cleaned = String(raw)
    .replace(/\s+/g, ' ')
    .replace(/^[-:.\s]+|[-:.\s]+$/g, '')
    .trim();

  if (!cleaned || /^(upi|customer|user|a\/c|account)$/i.test(cleaned)) {
    return 'Customer';
  }
  return cleaned.slice(0, 48);
}

/**
 * Parse a raw notification or SMS into a structured payment object,
 * or return `{ ignored: true, reason }` if it is not a confirmed incoming payment.
 */
export function parsePaymentNotification({ packageName = '', title = '', text = '' } = {}) {
  const safeTitle = String(title || '').trim();
  const safeText = String(text || '').trim();
  const combined = `${safeTitle} ${safeText}`.trim();

  if (!combined) {
    return { ignored: true, reason: 'Empty notification' };
  }

  // 1. Strictly reject debits, collect requests, OTPs, failed txns, promos
  for (const pattern of REJECT_PATTERNS) {
    if (pattern.test(combined)) {
      return { ignored: true, reason: `Matched reject rule: ${pattern.source}` };
    }
  }

  // Guard against bare "Paid ₹X ..." without "paid you" or "paid by" or explicit credit word
  if (/\bpaid\b/i.test(combined) && !/\b(paid\s+you|paid\s+by|received|credited|deposited)\b/i.test(combined)) {
    return { ignored: true, reason: 'Outgoing payment wording (paid without credit indicator)' };
  }

  // 2. Require an explicit incoming credit keyword
  const isCredit = CREDIT_PATTERNS.some((pattern) => pattern.test(combined));
  if (!isCredit) {
    return { ignored: true, reason: 'No confirmed incoming credit indicator' };
  }

  // 3. Extract amount
  const amountMatch = combined.match(AMOUNT_REGEX);
  if (!amountMatch) {
    return { ignored: true, reason: 'No valid currency amount found' };
  }

  const numericAmount = Number(amountMatch[1].replace(/,/g, ''));
  if (!Number.isFinite(numericAmount) || numericAmount <= 0 || numericAmount > 10000000) {
    return { ignored: true, reason: 'Amount out of valid range' };
  }

  // 4. Extract sender
  let sender = 'Customer';
  const searchTargets = [safeText, safeTitle, combined].filter(Boolean);
  outer: for (const target of searchTargets) {
    for (const pattern of SENDER_PATTERNS) {
      const m = target.match(pattern);
      if (m && m[1]) {
        const candidate = cleanSenderName(m[1]);
        if (candidate !== 'Customer') {
          sender = candidate;
          break outer;
        }
      }
    }
  }

  // 5. Extract UTR / Reference ID if available
  let utr = null;
  for (const pattern of UTR_PATTERNS) {
    const m = combined.match(pattern);
    if (m && m[1]) {
      // For bare 12-digit numbers, require UPI/Ref/A/c context so phone numbers in promos aren't mistaken
      if (pattern.source === '\\b([0-9]{12})\\b' && !/\b(upi|ref|utr|a\/c|acct|credited)\b/i.test(combined)) {
        continue;
      }
      utr = m[1];
      break;
    }
  }

  const app = detectApp({ packageName, title: safeTitle, text: safeText });

  return {
    ignored: false,
    amount: Math.round(numericAmount * 100) / 100,
    sender,
    app,
    utr,
    rawTitle: safeTitle,
    rawText: safeText,
  };
}
