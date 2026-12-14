// T-D2 shell tests: the expo-notifications adapter reconciles the pure
// billReminders intents with OS-scheduled local notifications. The port is
// faked in-memory (state-based fake, not interaction mocks): scheduling and
// cancelling mutate the fake's live list exactly like the OS would, so the
// tests assert outcomes (what remains scheduled) rather than call shapes.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import {
  BILL_REMINDER_CHANNEL_ID,
  buildBillNotificationRequest,
  planBillReminderSync,
  syncBillRemindersWithPort,
  cancelStaleBillRemindersWithPort,
  requestBillRemindersPermissionWithPort,
  getBillRemindersPermissionWithPort,
  scheduleReminders,
} from './billNotifications.ts';
import { billReminderOverdueKey, sanitizeBillReminderOverdueFiredKeys } from './storeHelpers.ts';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');

const DUE = new Date(2026, 1, 10, 12).getTime(); // 2026-02-10 noon local
const FIRE = new Date(2026, 1, 9, 9).getTime(); // due-1d 09:00 local

function intent(over = {}) {
  return {
    id: 'br-aaaa0001',
    kind: 'bill',
    billKey: 'b1',
    merchant: 'Netflix',
    title: 'Bill due tomorrow',
    body: 'Netflix: ₹649.00 due on 2026-02-10.',
    amountPaise: 64900,
    minDuePaise: null,
    totalDuePaise: null,
    paidSincePaise: null,
    dueMs: DUE,
    dueDateKey: '2026-02-10',
    fireAtMs: FIRE,
    leadDays: 1,
    overdue: false,
    daysOverdue: 0,
    ...over,
  };
}

function overdueIntent(over = {}) {
  return intent({
    id: 'br-bbbb0002',
    title: 'Bill overdue',
    body: 'Netflix: ₹649.00 was due on 2026-02-10 (3 days overdue).',
    fireAtMs: new Date(2026, 1, 11, 9).getTime(),
    leadDays: null,
    overdue: true,
    daysOverdue: 3,
    ...over,
  });
}

function scheduled(reminderId, identifier, over = {}) {
  return {
    identifier,
    content: { title: 'x', body: 'y', data: { reminderId } },
    trigger: { type: 'date', date: FIRE },
    ...over,
  };
}

// In-memory stand-in for the expo-notifications surface the adapter uses.
// Methods yield once before mutating so unserialized concurrent syncs would
// interleave (list-then-schedule) exactly like the real OS calls would.
function fakePort({ scheduled: initial = [], granted = true, failOnScheduleOf = null } = {}) {
  const calls = [];
  const live = initial.map((s) => ({ ...s }));
  let seq = 0;
  const tick = () => new Promise((resolve) => setImmediate(resolve));
  return {
    calls,
    live,
    reminderIds() {
      return live.map((s) => s.content?.data?.reminderId ?? null);
    },
    async prepareForScheduling() {
      calls.push('prepare');
    },
    async getAllScheduledNotificationsAsync() {
      calls.push('list');
      await tick();
      return live.map((s) => ({ ...s }));
    },
    async scheduleNotificationAsync(request) {
      calls.push(`schedule:${request.content.data.reminderId}`);
      await tick();
      if (failOnScheduleOf === request.content.data.reminderId) {
        throw new Error('schedule failed');
      }
      const identifier = `nid-${++seq}`;
      live.push({ identifier, content: request.content, trigger: request.trigger });
      return identifier;
    },
    async cancelScheduledNotificationAsync(identifier) {
      calls.push(`cancel:${identifier}`);
      await tick();
      const idx = live.findIndex((s) => s.identifier === identifier);
      if (idx >= 0) live.splice(idx, 1);
    },
    async getPermissionsAsync() {
      return { granted, canAskAgain: !granted };
    },
    async requestPermissionsAsync() {
      calls.push('requestPermissions');
      return { granted, canAskAgain: !granted };
    },
  };
}

test('buildBillNotificationRequest: DATE trigger at fireAtMs, bestEffort (inexact), reminderId in data', () => {
  const req = buildBillNotificationRequest(intent());
  assert.ok(req);
  assert.equal(req.content.title, 'Bill due tomorrow');
  assert.equal(req.content.body, 'Netflix: ₹649.00 due on 2026-02-10.');
  assert.deepEqual(req.content.data, { reminderId: 'br-aaaa0001' });
  assert.equal(req.trigger.type, 'date');
  assert.equal(req.trigger.date, FIRE);
  assert.equal(req.trigger.delivery, 'bestEffort', 'inexact delivery only — never alarmClock/exact');
  assert.equal(req.trigger.channelId, BILL_REMINDER_CHANNEL_ID);
});

test('buildBillNotificationRequest: invalid intents yield null, never a half-built request', () => {
  assert.equal(buildBillNotificationRequest(null), null);
  assert.equal(buildBillNotificationRequest(undefined), null);
  assert.equal(buildBillNotificationRequest(intent({ id: '' })), null);
  assert.equal(buildBillNotificationRequest(intent({ id: 42 })), null);
  assert.equal(buildBillNotificationRequest(intent({ title: '' })), null);
  assert.equal(buildBillNotificationRequest(intent({ body: null })), null);
  assert.equal(buildBillNotificationRequest(intent({ fireAtMs: Number.NaN })), null);
  assert.equal(buildBillNotificationRequest(intent({ fireAtMs: 0 })), null);
  assert.equal(buildBillNotificationRequest(intent({ fireAtMs: -5 })), null);
});

test('planBillReminderSync: schedules missing desired, cancels stale OURS only, keeps foreign + desired', () => {
  const desired = intent();
  const plan = planBillReminderSync(
    [desired],
    [
      scheduled('br-deadbeef', 'stale-ours'),
      scheduled('br-aaaa0001', 'already-1'),
      scheduled('br-aaaa0001', 'already-2'), // duplicate copy of a desired id
      { identifier: 'foreign-1', content: { title: 'hi', body: 'there', data: { url: '/x' } }, trigger: null },
      { identifier: 'foreign-2', content: { title: 'hi', body: 'there', data: { reminderId: 'other-1' } }, trigger: null },
      { identifier: 'foreign-3', content: { title: 'hi', body: 'there', data: null }, trigger: null },
      { identifier: 'foreign-4', content: null, trigger: null },
    ],
    [],
  );
  assert.deepEqual(plan.toCancelIdentifiers.sort(), ['already-2', 'stale-ours']);
  assert.ok(!plan.toCancelIdentifiers.includes('foreign-1'));
  assert.ok(!plan.toCancelIdentifiers.includes('foreign-2'));
  assert.ok(!plan.toCancelIdentifiers.includes('foreign-3'));
  assert.ok(!plan.toCancelIdentifiers.includes('foreign-4'));
  assert.ok(!plan.toCancelIdentifiers.includes('already-1'), 'first copy of a desired id is kept');
  assert.deepEqual(plan.toSchedule.map((s) => s.intent.id), [], 'already-scheduled desired is not re-scheduled');
});

test('planBillReminderSync: dedupes desired intents by id and drops invalid ones', () => {
  const plan = planBillReminderSync(
    [intent(), intent(), intent({ id: '' }), intent({ id: 'br-cccc0003', fireAtMs: -1 })],
    [],
    [],
  );
  assert.deepEqual(plan.toSchedule.map((s) => s.intent.id), ['br-aaaa0001']);
  assert.equal(plan.toSchedule[0].request.trigger.date, FIRE);
});

test('overdue once-ever lifecycle: scheduled once, kept while pending, never re-scheduled after firing', async () => {
  const port = fakePort();
  const od = overdueIntent();
  const key = billReminderOverdueKey(od.billKey, od.dueDateKey);
  assert.equal(key, 'b1|2026-02-10');

  // Sync 1: overdue intent is scheduled and reported as newly fired.
  const r1 = await syncBillRemindersWithPort([od], port, []);
  assert.deepEqual(r1.newlyFiredOverdueKeys, [key]);
  assert.deepEqual(port.reminderIds(), ['br-bbbb0002']);
  const callsAfter1 = port.calls.length;

  // Sync 2 (same day, focus/AppState again): the pending copy must be KEPT
  // (not cancelled as stale, not duplicated) even though its key is now in
  // the fired set.
  const r2 = await syncBillRemindersWithPort([od], port, [key]);
  assert.deepEqual(r2.newlyFiredOverdueKeys, []);
  assert.deepEqual(port.reminderIds(), ['br-bbbb0002']);
  assert.ok(!port.calls.slice(callsAfter1).some((c) => c.startsWith('schedule:') || c.startsWith('cancel:')));

  // The notification fires on device: OS removes it from the scheduled list.
  port.live.splice(0, port.live.length);
  // Sync 3 (next computation, bill still unpaid): once-ever — no re-schedule.
  const r3 = await syncBillRemindersWithPort([od], port, [key]);
  assert.deepEqual(r3.newlyFiredOverdueKeys, []);
  assert.deepEqual(port.reminderIds(), []);
});

test('overdue already scheduled but key not yet persisted (crash between schedule and persist) is adopted, not duplicated', async () => {
  const od = overdueIntent();
  const port = fakePort({ scheduled: [scheduled(od.id, 'existing-1')] });
  const r = await syncBillRemindersWithPort([od], port, []);
  assert.deepEqual(r.newlyFiredOverdueKeys, ['b1|2026-02-10']);
  assert.deepEqual(port.reminderIds(), [od.id]);
  assert.ok(!port.calls.some((c) => c.startsWith('schedule:')));
});

test('a different due date for the same bill is a different overdue key and may remind again', async () => {
  const port = fakePort();
  const fired = ['b1|2026-02-10'];
  const nextMonth = overdueIntent({ id: 'br-dddd0004', dueDateKey: '2026-03-10' });
  const r = await syncBillRemindersWithPort([nextMonth], port, fired);
  assert.deepEqual(r.newlyFiredOverdueKeys, ['b1|2026-03-10']);
  assert.deepEqual(port.reminderIds(), ['br-dddd0004']);
});

test('syncBillRemindersWithPort: prepare + list precede cancel/schedule; stale cancelled, missing scheduled', async () => {
  const port = fakePort({
    scheduled: [
      scheduled('br-deadbeef', 'stale-1'),
      { identifier: 'foreign-1', content: { title: 'hi', body: 'there', data: {} }, trigger: null },
    ],
  });
  const r = await syncBillRemindersWithPort([intent()], port, []);
  assert.equal(port.calls[0], 'prepare');
  assert.equal(port.calls[1], 'list');
  assert.ok(port.calls.indexOf('cancel:stale-1') > 1);
  assert.ok(port.calls.indexOf('schedule:br-aaaa0001') > 1);
  assert.deepEqual(r.cancelledIdentifiers, ['stale-1']);
  assert.equal(r.scheduledIdentifiers.length, 1);
  assert.deepEqual(port.live.map((s) => s.identifier).sort(), ['foreign-1', r.scheduledIdentifiers[0]].sort());
  const pushed = port.live.find((s) => s.identifier === r.scheduledIdentifiers[0]);
  assert.equal(pushed.trigger.type, 'date');
  assert.equal(pushed.trigger.date, FIRE);
  assert.equal(pushed.content.data.reminderId, 'br-aaaa0001');
});

test('syncBillRemindersWithPort: a scheduling failure propagates (never swallowed, nothing marked fired)', async () => {
  const port = fakePort({ failOnScheduleOf: 'br-bbbb0002' });
  await assert.rejects(() => syncBillRemindersWithPort([overdueIntent()], port, []), /schedule failed/);
  assert.deepEqual(port.reminderIds(), []);
});

test('cancelStaleBillRemindersWithPort: cancels every OURS notification, never foreign ones', async () => {
  const port = fakePort({
    scheduled: [
      scheduled('br-aaaa0001', 'ours-1'),
      scheduled('br-bbbb0002', 'ours-2'),
      { identifier: 'foreign-1', content: { title: 'hi', body: 'there', data: { reminderId: 'other-9' } }, trigger: null },
      { identifier: 'foreign-2', content: null, trigger: null },
    ],
  });
  const cancelled = await cancelStaleBillRemindersWithPort(port);
  assert.deepEqual([...cancelled].sort(), ['ours-1', 'ours-2']);
  assert.deepEqual(port.live.map((s) => s.identifier).sort(), ['foreign-1', 'foreign-2']);
});

test('permission flow: channel preparation precedes the prompt; sync never requests permission', async () => {
  const grantedPort = fakePort({ granted: true });
  assert.equal(await requestBillRemindersPermissionWithPort(grantedPort), true);
  assert.deepEqual(grantedPort.calls, ['prepare', 'requestPermissions']);

  const deniedPort = fakePort({ granted: false });
  assert.equal(await requestBillRemindersPermissionWithPort(deniedPort), false);
  assert.deepEqual(deniedPort.calls, ['prepare', 'requestPermissions']);

  const statusPort = fakePort({ granted: false });
  assert.deepEqual(await getBillRemindersPermissionWithPort(statusPort), { granted: false, canAskAgain: true });
  assert.deepEqual(statusPort.calls, [], 'reading permission status must not prompt or prepare channels');

  const syncPort = fakePort();
  await syncBillRemindersWithPort([intent()], syncPort, []);
  assert.ok(!syncPort.calls.includes('requestPermissions'), 'reschedule paths must never prompt');
});

test('scheduleReminders serializes concurrent syncs: no duplicate scheduled copies', async () => {
  const port = fakePort();
  const i1 = intent();
  const [a, b] = await Promise.all([
    scheduleReminders([i1], { port, firedOverdueKeys: [] }),
    scheduleReminders([i1], { port, firedOverdueKeys: [] }),
  ]);
  assert.ok(a && b);
  assert.deepEqual(port.reminderIds(), ['br-aaaa0001']);
});

test('storeHelpers overdue key format agrees with the adapter (single persisted spelling)', () => {
  // Keys the adapter builds from intents must survive the boundary sanitizer.
  const keys = [
    billReminderOverdueKey('b1', '2026-02-10'),
    billReminderOverdueKey('cardacct:hdfc••1234', '2026-02-12'),
  ];
  assert.deepEqual(sanitizeBillReminderOverdueFiredKeys(keys), keys);
});

test('source invariants: adapter uses the SDK58 DATE trigger, lazy-loads the native module, and never touches exact alarms', () => {
  const src = R('./billNotifications.ts').replace(/\r\n/g, '\n');
  assert.match(src, /require\('expo-notifications'\)/, 'native module must load lazily (node --test imports this file)');
  assert.match(src, /SchedulableTriggerInputTypes\.DATE/, 'native trigger must be the DATE schedulable type');
  assert.ok(src.includes("delivery: 'bestEffort'") || src.includes('delivery: "bestEffort"'), 'delivery must be bestEffort (inexact)');
  assert.ok(!/delivery:\s*['"]alarmClock['"]/.test(src), 'alarmClock delivery requires exact alarms — forbidden');
  assert.ok(!src.includes('requestExactAlarmPermissionsAsync('), 'exact-alarm permission must never be requested');
  assert.ok(!src.includes('getExactAlarmPermissionsAsync('), 'exact-alarm permission must never even be probed');
  assert.ok(!src.includes('android.permission.USE_EXACT_ALARM') && !src.includes('android.permission.SCHEDULE_EXACT_ALARM'), 'exact-alarm permissions must never be declared in code');
  assert.ok(src.includes('scheduleNotificationAsync'), 'adapter must schedule via scheduleNotificationAsync');
  assert.ok(src.includes('getAllScheduledNotificationsAsync'), 'stale-cancel must list scheduled notifications first');
  assert.ok(src.includes('cancelScheduledNotificationAsync'), 'stale-cancel must cancel by identifier');
  assert.ok(!src.includes('cancelAllScheduledNotificationsAsync'), 'never cancelAll — foreign notifications are untouchable');
});

test('source invariants: Insights requests permission only from the tap and reschedules on focus + foreground', () => {
  const src = R('../../app/(tabs)/insights.tsx').replace(/\r\n/g, '\n');
  assert.ok(src.includes("from '../../src/utils/billNotifications'"), 'Insights must use the adapter, not expo-notifications directly');
  assert.ok(!src.includes("from 'expo-notifications'"), 'Insights must not import expo-notifications directly');
  const requests = src.split('requestBillRemindersPermission(').length - 1;
  assert.equal(requests, 1, 'the permission request helper must have exactly one call site (the explicit tap)');
  const handlerAt = src.indexOf('handleToggleBillReminders');
  const requestAt = src.indexOf('requestBillRemindersPermission(');
  assert.ok(handlerAt > -1 && requestAt > handlerAt, 'permission request must live in the tap handler');
  const handlerSlice = src.slice(handlerAt, handlerAt + 1600);
  assert.ok(handlerSlice.includes('requestBillRemindersPermission('), 'request must be inside the toggle handler body');
  // Reschedule triggers: focus effect, AppState active, and opt-in success.
  assert.ok(src.includes('syncBillRemindersNow()'), 'a reschedule helper must exist and be called');
  const focusAt = src.indexOf('useFocusEffect(');
  assert.ok(src.slice(focusAt, focusAt + 2000).includes('syncBillRemindersNow()'), 'focus must reschedule');
  const appStateAt = src.indexOf("AppState.addEventListener('change'");
  assert.ok(src.slice(appStateAt, appStateAt + 500).includes('syncBillRemindersNow()'), 'foreground (AppState active) must reschedule');
  // Denied path is silent + honest: exact copy, no alert/nag surface.
  assert.ok(src.includes('Reminders off — due dates still shown in app'), 'denied copy must be the honest fallback line');
  assert.ok(!src.slice(handlerAt, handlerAt + 1600).includes('Alert.'), 'denied path must not alert/nag');
  // Intents come from the pure util over current store slices.
  assert.match(src, /buildBillReminderIntents\(\{/);
  assert.ok(src.includes('trackedBills: s.trackedBills'));
  assert.ok(src.includes('cardBills: s.cardBills'));
  assert.ok(src.includes('transactions: s.transactions'));
});

test('source invariants: store persists opt-in + overdue keys (payload, hydrate, wipe) and Insights row state reads them', () => {
  const store = R('../store/useKharchaStore.ts').replace(/\r\n/g, '\n');
  assert.ok(store.includes('billRemindersOptIn'), 'store must carry the opt-in flag');
  assert.ok(store.includes('billReminderOverdueFiredKeys'), 'store must carry the overdue fired-set');
  assert.ok(store.includes('sanitizeBillRemindersOptIn(parsed.billRemindersOptIn)'), 'hydrate must sanitize the opt-in flag');
  assert.ok(store.includes('sanitizeBillReminderOverdueFiredKeys(parsed.billReminderOverdueFiredKeys)'), 'hydrate must sanitize the fired keys');
  assert.ok(store.includes('setBillRemindersOptIn'), 'store must expose the opt-in setter');
  assert.ok(store.includes('markBillReminderOverdueFired'), 'store must expose the fired-set marker');
  const insights = R('../../app/(tabs)/insights.tsx').replace(/\r\n/g, '\n');
  assert.ok(insights.includes('s.billRemindersOptIn'), 'Insights row must read the persisted opt-in');
  assert.ok(insights.includes('markBillReminderOverdueFired'), 'Insights sync must persist newly scheduled overdue keys');
});

test('app.json registers the expo-notifications plugin with the existing app icon and accent color', () => {
  const config = JSON.parse(R('../../app.json'));
  const entry = (config.expo.plugins ?? []).find((p) => (Array.isArray(p) ? p[0] : p) === 'expo-notifications');
  assert.ok(entry, 'expo-notifications plugin missing from app.json');
  assert.ok(Array.isArray(entry), 'plugin must be configured (icon/color), not bare');
  assert.equal(entry[1].icon, './assets/images/icon.png');
  assert.equal(entry[1].color, '#22C58B');
});
