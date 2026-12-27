import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { parsePaymentNotification } from '../src/parser.js';

describe('parsePaymentNotification', () => {
  it('parses Google Pay incoming payment', () => {
    const res = parsePaymentNotification({
      packageName: 'com.google.android.apps.nbu.paisa.user',
      title: 'Google Pay',
      text: 'Received ₹500.00 from RAHUL SHARMA',
    });
    assert.equal(res.ignored, false);
    assert.equal(res.amount, 500);
    assert.equal(res.sender, 'RAHUL SHARMA');
    assert.equal(res.app, 'GPay');
  });

  it('parses "paid you" format from GPay', () => {
    const res = parsePaymentNotification({
      title: 'Google Pay',
      text: 'Priya Menon paid you ₹1,250.50',
    });
    assert.equal(res.ignored, false);
    assert.equal(res.amount, 1250.5);
    assert.equal(res.sender, 'Priya Menon');
    assert.equal(res.app, 'GPay');
  });

  it('parses PhonePe Business notification', () => {
    const res = parsePaymentNotification({
      packageName: 'com.phonepe.app.business',
      title: 'Money Received!',
      text: '₹350 from SURESH BABU via UPI',
    });
    assert.equal(res.ignored, false);
    assert.equal(res.amount, 350);
    assert.equal(res.sender, 'SURESH BABU');
    assert.equal(res.app, 'PhonePe Business');
  });

  it('parses Paytm for Business notification', () => {
    const res = parsePaymentNotification({
      packageName: 'com.paytm.business',
      title: 'Paytm for Business',
      text: 'Received Rs. 120.00 from VIKRAM S',
    });
    assert.equal(res.ignored, false);
    assert.equal(res.amount, 120);
    assert.equal(res.sender, 'VIKRAM S');
    assert.equal(res.app, 'Paytm Business');
  });

  it('parses Bank Credit SMS with UTR', () => {
    const res = parsePaymentNotification({
      title: 'VM-SBIUPI',
      text: 'Dear UPI user A/C X4321 credited by Rs 750.00 on 08Dec26 from KARTHIK M Refno 634298712345',
    });
    assert.equal(res.ignored, false);
    assert.equal(res.amount, 750);
    assert.equal(res.sender, 'KARTHIK M');
    assert.equal(res.utr, '634298712345');
    assert.equal(res.app, 'Bank SMS');
  });

  it('REJECTS UPI collect requests (anti-scam)', () => {
    const res = parsePaymentNotification({
      title: 'Google Pay',
      text: 'Scammer has requested ₹500.00. Tap to approve and pay.',
    });
    assert.equal(res.ignored, true);
  });

  it('REJECTS outgoing payments ("Paid to")', () => {
    const res = parsePaymentNotification({
      title: 'PhonePe',
      text: 'Paid ₹300.00 to Wholesale Supplier successfully.',
    });
    assert.equal(res.ignored, true);
  });

  it('REJECTS bank debit SMS', () => {
    const res = parsePaymentNotification({
      title: 'AX-HDFCBK',
      text: 'Rs 1000.00 debited from A/c **1234 via UPI',
    });
    assert.equal(res.ignored, true);
  });

  it('REJECTS OTP and failed payments', () => {
    assert.equal(
      parsePaymentNotification({ title: 'Bank', text: 'Your OTP is 458912 for Rs 500' }).ignored,
      true
    );
    assert.equal(
      parsePaymentNotification({ title: 'GPay', text: 'Payment of ₹200 from Raj failed' }).ignored,
      true
    );
  });

  it('parses exact Kotak Bank incoming SMS and rejects Kotak Sent SMS', () => {
    const incoming = parsePaymentNotification({
      title: 'VK-KOTAKB-S',
      text: 'Received Rs.1.00 in your Kotak Bank AC 8415 from SARAN KRISHNA M S on 27-12-26.UPI Ref:296001246288',
    });
    assert.equal(incoming.ignored, false);
    assert.equal(incoming.amount, 1);
    assert.equal(incoming.sender, 'SARAN KRISHNA M S');
    assert.equal(incoming.utr, '296001246288');

    const outgoing = parsePaymentNotification({
      title: 'VK-KOTAKB-S',
      text: 'Sent Rs.58.00 from Kotak Bank A/c X8415 to Amazon Bill Pay on 26-12-26. UPI Ref 636039201738.',
    });
    assert.equal(outgoing.ignored, true);
  });
});
