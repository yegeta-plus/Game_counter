import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildPaymentUniqueKey,
  captureIncomingSms,
  ClaimRecord,
  evaluatePaymentVerification,
  parsePaymentSms,
} from './smsParser.ts';

const TELEBIRR_SAMPLE =
  'Dear ShopOwner You have received ETB 140.00 from Abebe Kebede(2519****0000)  on 24/12/2026 20:30:34. Your transaction number is ABC123XYZ0. Your current E-Money Account balance is ETB 2,000.00. Thank you for using telebirr Ethio telecom';

const CBE_SAMPLE =
  'Dear ShopOwner You have received ETB 40.00 from account 1********0000 (Sara Bekele) to your account 1********4559. Your current balance is ETB 1,000.00. Thanks for Banking with CBE. https://mbreciept.cbe.com.et/v2-TOKEN for feedback: https://example.com';

const CBE_WRONG_ACCOUNT_SAMPLE =
  'Dear ShopOwner You have received ETB 40.00 from account 1********0000 (Sara Bekele) to your account 1********9999. Your current balance is ETB 1,000.00. Thanks for Banking with CBE. https://mbreciept.cbe.com.et/v2-WRONG99 for feedback: https://example.com';

const EBIRR_SAMPLE =
  '[-EBIRR-COOPay-] Ref:1234567890 Confirmed. ETB75 Received from Dawit Ali (900000000),Date: 22/12/26 21:29:59, your new A/C balance is ETB96.21 https://receipt.ebirr.com/coopay/TOKEN';

test('parses telebirr sample from sender 127', () => {
  const res = captureIncomingSms({ sender: '127', rawSms: TELEBIRR_SAMPLE });
  assert.equal(res.accepted, true);
  assert.equal(res.status, 'PARSED');
  assert.ok(res.payment);
  assert.equal(res.payment.providerKey, 'telebirr');
  assert.equal(res.payment.amount, 140);
  assert.equal(res.payment.senderName, 'Abebe Kebede');
  assert.equal(res.payment.senderPhone, '2519****0000');
  assert.equal(res.payment.reference, 'ABC123XYZ0');
  assert.equal(res.payment.receivedAt, '2026-12-24T17:30:34.000Z');
  assert.equal(res.payment.companyIncome, true);
});

test('parses CBE sample using SMS arrival time and receipt token', () => {
  const arrivedAt = '2026-12-24T18:00:00.000Z';
  const res = captureIncomingSms({
    sender: 'CBE',
    rawSms: CBE_SAMPLE,
    arrivedAtIso: arrivedAt,
    settings: { companyCbeLast4: '4559' },
  });
  assert.equal(res.accepted, true);
  assert.equal(res.status, 'PARSED');
  assert.ok(res.payment);
  assert.equal(res.payment.providerKey, 'cbe');
  assert.equal(res.payment.amount, 40);
  assert.equal(res.payment.senderName, 'Sara Bekele');
  assert.equal(res.payment.receiverLast4, '4559');
  assert.equal(res.payment.reference, 'v2-TOKEN');
  assert.equal(res.payment.receiptUrl, 'https://mbreciept.cbe.com.et/v2-TOKEN');
  assert.equal(res.payment.receivedAt, arrivedAt);
  assert.equal(res.payment.companyIncome, true);
});

test('parses EBIRR COOPay sample with integer ETB amount and 2-digit year', () => {
  const res = captureIncomingSms({ sender: 'COOPayEBIRR', rawSms: EBIRR_SAMPLE });
  assert.equal(res.accepted, true);
  assert.equal(res.status, 'PARSED');
  assert.ok(res.payment);
  assert.equal(res.payment.providerKey, 'ebirr');
  assert.equal(res.payment.amount, 75);
  assert.equal(res.payment.senderName, 'Dawit Ali');
  assert.equal(res.payment.senderPhone, '900000000');
  assert.equal(res.payment.reference, '1234567890');
  assert.equal(res.payment.receivedAt, '2026-12-22T18:29:59.000Z');
  assert.equal(res.payment.receiptUrl, 'https://receipt.ebirr.com/coopay/TOKEN');
  assert.equal(res.payment.companyIncome, true);
});

test('supports commas and optional decimals in amounts', () => {
  const sms =
    'Dear Shop You have received ETB 2,450 from Test User(251911000000) on 24/12/2026 20:00:00. Your transaction number is COMMA12345. Thank you for using telebirr Ethio telecom';
  const parsed = parsePaymentSms(sms, { smsSender: '127' });
  assert.ok(parsed);
  assert.equal(parsed.amount, 2450);
});

test('rejects wrong CBE receiving account with NOT_COMPANY_INCOME and no override', () => {
  const cap = captureIncomingSms({
    sender: 'CBE',
    rawSms: CBE_WRONG_ACCOUNT_SAMPLE,
    arrivedAtIso: '2026-12-24T18:00:00.000Z',
    settings: { companyCbeLast4: '4559' },
  });
  assert.equal(cap.accepted, false);
  assert.equal(cap.status, 'NOT_COMPANY_INCOME');
  assert.ok(cap.payment);

  const check = evaluatePaymentVerification({
    provider: 'cbe',
    expectedAmountEtb: 40,
    lookupIdOrName: 'v2-WRONG99',
    payments: [cap.payment],
    claimedMap: new Map(),
    companyCbeLast4: '4559',
    nowMs: Date.parse('2026-12-24T18:05:00.000Z'),
  });
  assert.equal(check.status, 'NOT_COMPANY_INCOME');
  assert.equal(check.canOverride, false);
});

test('rejects reused (provider, unique_id) with ALREADY_USED showing original sale and cashier', () => {
  const payment = captureIncomingSms({
    sender: '127',
    rawSms: TELEBIRR_SAMPLE,
  }).payment!;
  const claimedMap = new Map<string, ClaimRecord>([
    [
      buildPaymentUniqueKey('telebirr', 'ABC123XYZ0'),
      {
        sessionId: 'sess_1',
        sessionCode: 'PZ-20261224-001',
        stationName: 'PS5 1',
        cashierName: 'Mekdes',
        verifiedAtMs: Date.parse('2026-12-24T17:32:00.000Z'),
      },
    ],
  ]);

  const check = evaluatePaymentVerification({
    provider: 'telebirr',
    expectedAmountEtb: 140,
    lookupIdOrName: 'ABC123XYZ0',
    payments: [payment],
    claimedMap,
    nowMs: Date.parse('2026-12-24T17:35:00.000Z'),
  });
  assert.equal(check.status, 'ALREADY_USED');
  assert.equal(check.canOverride, false);
  assert.match(check.message, /PZ-20261224-001/);
  assert.match(check.message, /Mekdes/);
});

test('rejects unknown SMS sender', () => {
  const res = captureIncomingSms({
    sender: '0911999999',
    rawSms: TELEBIRR_SAMPLE,
  });
  assert.equal(res.accepted, false);
  assert.equal(res.status, 'UNKNOWN_SENDER');
});

test('verifies fresh exact match and sends older or payer-name-only matches to REVIEW', () => {
  const payment = captureIncomingSms({ sender: '127', rawSms: TELEBIRR_SAMPLE }).payment!;

  const fresh = evaluatePaymentVerification({
    provider: 'telebirr',
    expectedAmountEtb: 140,
    lookupIdOrName: 'ABC123XYZ0',
    payments: [payment],
    claimedMap: new Map(),
    maxPaymentAgeMinutes: 15,
    nowMs: Date.parse('2026-12-24T17:40:00.000Z'),
  });
  assert.equal(fresh.status, 'VERIFIED');

  const older = evaluatePaymentVerification({
    provider: 'telebirr',
    expectedAmountEtb: 140,
    lookupIdOrName: 'ABC123XYZ0',
    payments: [payment],
    claimedMap: new Map(),
    maxPaymentAgeMinutes: 15,
    nowMs: Date.parse('2026-12-24T18:00:00.000Z'),
  });
  assert.equal(older.status, 'REVIEW');
  assert.equal(older.canOverride, true);

  const byNameOnly = evaluatePaymentVerification({
    provider: 'telebirr',
    expectedAmountEtb: 140,
    lookupIdOrName: 'Abebe',
    payments: [payment],
    claimedMap: new Map(),
    maxPaymentAgeMinutes: 15,
    nowMs: Date.parse('2026-12-24T17:40:00.000Z'),
  });
  assert.equal(byNameOnly.status, 'REVIEW');
  assert.equal(byNameOnly.canOverride, true);
});
