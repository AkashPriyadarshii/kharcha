import type { BillReminderIntent } from './billReminders.ts';
import { billReminderOverdueKey } from './storeHelpers.ts';

/**
 * Platform adapter for bill/card-due local notifications (T-D2 shell).
 * Consumes the pure T-D1 intents from `buildBillReminderIntents`
 * (billReminders.ts, semantics untouched) and reconciles them with the
 * OS-scheduled set via expo-notifications (SDK 58, installed by
 * `npx expo install expo-notifications` → ~58.1.11):
 *
 * - Scheduling: one DATE trigger per intent at `fireAtMs` with
 *   `delivery: 'bestEffort'` — inexact by design. This adapter never
 *   declares or requests SCHEDULE_EXACT_ALARM / USE_EXACT_ALARM and never
 *   uses the alarmClock delivery, so day-granularity 09:00 reminders may
 *   drift by minutes under Doze and copy never promises an exact time.
 * - Identity: expo assigns its own notification identifier, so the util's
 *   stable id rides in `content.data.reminderId`. Reconciliation lists
 *   `getAllScheduledNotificationsAsync()`, cancels only OUR notifications
 *   (reminderId in the `br-` namespace, or a desired id) whose reminderId
 *   is no longer desired — foreign notifications are never touched (no
 *   cancelAll, ever) — and schedules only desired ids not already present.
 * - Overdue once-ever: an overdue intent whose `${billKey}|${dueDateKey}`
 *   key persists in the fired-set is kept while its scheduled copy is
 *   still pending, but is never re-scheduled once that copy has fired (or
 *   been dropped). Syncs report `newlyFiredOverdueKeys` for the caller to
 *   persist via the store, so an overdue bill reminds once ever, not per
 *   computation. A copy scheduled in a sync that crashed before persisting
 *   is adopted (marked) on the next sync instead of duplicated.
 * - Reboot: no custom boot receiver. The lib's own AndroidManifest
 *   declares RECEIVE_BOOT_COMPLETED + POST_NOTIFICATIONS and its
 *   NotificationsService receiver (BOOT_COMPLETED/REBOOT/QUICKBOOT/
 *   MY_PACKAGE_REPLACED → onSetupScheduledNotifications) re-arms persisted
 *   DATE triggers after reboot. Freshness after reboot (bill paid/edited
 *   while off) is recomputed the next time the app syncs.
 * - Permissions: `requestBillRemindersPermission` is the ONLY prompt path
 *   and must be called solely from an explicit user tap; it prepares the
 *   Android channel first (Android 13+ shows no prompt until a channel
 *   exists). Reschedule paths never prompt. Denied stays silent in-app.
 *
 * The native module is lazy-required inside `loadNativePort` (the
 * backupJsonFileImport/csvFileImport pattern) so `node --test` can import
 * this file with a fake port and never pulls React Native into Node.
 * All reconciliation logic is port-injected and unit-tested that way;
 * native wrappers serialize syncs through one queue so focus/AppState
 * double-fires cannot double-schedule.
 */

export const BILL_REMINDER_CHANNEL_ID = 'bill-reminders';
export const BILL_REMINDER_CHANNEL_NAME = 'Bill reminders';
const BILL_REMINDER_ID_PREFIX = 'br-';
const CHANNEL_LIGHT_COLOR = '#22C58B';

export interface BillNotificationContentLike {
  title?: string | null;
  body?: string | null;
  data?: Record<string, unknown> | null;
}

export interface BillScheduledNotificationLike {
  identifier: string;
  content?: BillNotificationContentLike | null;
  trigger?: unknown;
}

export interface BillNotificationRequest {
  content: {
    title: string;
    body: string;
    data: { reminderId: string };
  };
  trigger: {
    type: 'date';
    date: number;
    channelId: string;
    delivery: 'bestEffort';
  };
}

export interface BillReminderPermissionStatus {
  granted: boolean;
  canAskAgain: boolean;
}

/**
 * The expo-notifications surface this adapter needs, structural so tests
 * can fake it in memory. `prepareForScheduling` sets the foreground
 * presentation handler and ensures the Android channel (a no-op
 * channel-wise on iOS) and must run before scheduling and before any
 * permission prompt.
 */
export interface BillNotificationPort {
  prepareForScheduling: () => Promise<void>;
  getAllScheduledNotificationsAsync: () => Promise<readonly BillScheduledNotificationLike[]>;
  scheduleNotificationAsync: (request: BillNotificationRequest) => Promise<string>;
  cancelScheduledNotificationAsync: (identifier: string) => Promise<void>;
  getPermissionsAsync: () => Promise<BillReminderPermissionStatus>;
  requestPermissionsAsync: () => Promise<BillReminderPermissionStatus>;
}

export interface BillReminderSyncPlan {
  toSchedule: { intent: BillReminderIntent; request: BillNotificationRequest }[];
  toCancelIdentifiers: string[];
  newlyFiredOverdueKeys: string[];
}

export interface BillReminderSyncResult {
  scheduledIdentifiers: string[];
  cancelledIdentifiers: string[];
  newlyFiredOverdueKeys: string[];
}

export interface ScheduleRemindersOptions {
  /** Persisted overdue once-ever keys (store `billReminderOverdueFiredKeys`). */
  firedOverdueKeys?: Iterable<string>;
  /** Test seam: defaults to the lazy-loaded expo-notifications port. */
  port?: BillNotificationPort;
}

/** Builds the expo request for one intent, or null when the intent is unusable. */
export function buildBillNotificationRequest(intent: BillReminderIntent): BillNotificationRequest | null {
  if (!intent || typeof intent !== 'object') return null;
  const { id, title, body, fireAtMs } = intent;
  if (typeof id !== 'string' || id.trim() === '') return null;
  if (typeof title !== 'string' || title === '') return null;
  if (typeof body !== 'string' || body === '') return null;
  if (typeof fireAtMs !== 'number' || !Number.isFinite(fireAtMs) || fireAtMs <= 0) return null;
  return {
    content: { title, body, data: { reminderId: id } },
    trigger: {
      type: 'date',
      date: Math.round(fireAtMs),
      channelId: BILL_REMINDER_CHANNEL_ID,
      delivery: 'bestEffort',
    },
  };
}

function reminderIdOfScheduled(entry: BillScheduledNotificationLike): string | null {
  if (!entry || typeof entry !== 'object') return null;
  const data = entry.content?.data;
  if (!data || typeof data !== 'object' || Array.isArray(data)) return null;
  const reminderId = (data as Record<string, unknown>).reminderId;
  return typeof reminderId === 'string' && reminderId !== '' ? reminderId : null;
}

/**
 * Pure reconciliation plan. Desired = valid intents deduped by id
 * (overdue intents stay desired even when already fired, so a pending
 * copy is kept; the fired-set only blocks NEW schedules). Ours =
 * scheduled entries whose reminderId is desired or in our `br-`
 * namespace; every other scheduled notification is foreign and left
 * alone. Duplicate scheduled copies of a desired id cancel beyond the
 * first. `newlyFiredOverdueKeys` covers overdue intents being scheduled
 * now or already scheduled but not yet persisted.
 */
export function planBillReminderSync(
  intents: readonly BillReminderIntent[],
  scheduled: readonly BillScheduledNotificationLike[],
  firedOverdueKeys: Iterable<string>,
): BillReminderSyncPlan {
  const fired = new Set<string>();
  for (const key of firedOverdueKeys ?? []) {
    if (typeof key === 'string') fired.add(key);
  }

  const desiredById = new Map<string, { intent: BillReminderIntent; request: BillNotificationRequest }>();
  const rawIntents = Array.isArray(intents) ? intents : [];
  for (const intent of rawIntents) {
    const request = buildBillNotificationRequest(intent);
    if (!request || desiredById.has(request.content.data.reminderId)) continue;
    desiredById.set(request.content.data.reminderId, { intent, request });
  }
  const desiredIds = new Set(desiredById.keys());

  const scheduledByReminderId = new Map<string, string[]>();
  const rawScheduled = Array.isArray(scheduled) ? scheduled : [];
  for (const entry of rawScheduled) {
    const reminderId = reminderIdOfScheduled(entry);
    if (reminderId === null) continue;
    if (typeof entry.identifier !== 'string' || entry.identifier === '') continue;
    const list = scheduledByReminderId.get(reminderId);
    if (list) list.push(entry.identifier);
    else scheduledByReminderId.set(reminderId, [entry.identifier]);
  }

  const toCancelIdentifiers: string[] = [];
  const alreadyScheduledIds = new Set<string>();
  for (const [reminderId, identifiers] of scheduledByReminderId) {
    const isDesired = desiredIds.has(reminderId);
    const isOurs = isDesired || reminderId.startsWith(BILL_REMINDER_ID_PREFIX);
    if (!isOurs) continue;
    if (isDesired) {
      alreadyScheduledIds.add(reminderId);
      toCancelIdentifiers.push(...identifiers.slice(1));
    } else {
      toCancelIdentifiers.push(...identifiers);
    }
  }

  const toSchedule: BillReminderSyncPlan['toSchedule'] = [];
  for (const entry of desiredById.values()) {
    const { intent } = entry;
    if (alreadyScheduledIds.has(intent.id)) continue;
    if (intent.overdue) {
      const key = billReminderOverdueKey(intent.billKey, intent.dueDateKey);
      if (key !== null && fired.has(key)) continue;
    }
    toSchedule.push(entry);
  }

  const scheduledNowIds = new Set(toSchedule.map((entry) => entry.intent.id));
  const newlyFiredOverdueKeys: string[] = [];
  for (const { intent } of desiredById.values()) {
    if (!intent.overdue) continue;
    const key = billReminderOverdueKey(intent.billKey, intent.dueDateKey);
    if (key === null || fired.has(key)) continue;
    if (scheduledNowIds.has(intent.id) || alreadyScheduledIds.has(intent.id)) {
      newlyFiredOverdueKeys.push(key);
    }
  }

  return { toSchedule, toCancelIdentifiers, newlyFiredOverdueKeys };
}

/**
 * Reconciles OS state with `intents` through `port`: prepare, list,
 * cancel stale ours, schedule missing. Errors propagate (a failed
 * schedule leaves nothing marked fired; the next sync adopts or retries).
 */
export async function syncBillRemindersWithPort(
  intents: readonly BillReminderIntent[],
  port: BillNotificationPort,
  firedOverdueKeys: Iterable<string>,
): Promise<BillReminderSyncResult> {
  await port.prepareForScheduling();
  const scheduled = await port.getAllScheduledNotificationsAsync();
  const plan = planBillReminderSync(intents, scheduled, firedOverdueKeys);
  const cancelledIdentifiers: string[] = [];
  for (const identifier of plan.toCancelIdentifiers) {
    await port.cancelScheduledNotificationAsync(identifier);
    cancelledIdentifiers.push(identifier);
  }
  const scheduledIdentifiers: string[] = [];
  for (const { request } of plan.toSchedule) {
    scheduledIdentifiers.push(await port.scheduleNotificationAsync(request));
  }
  return {
    scheduledIdentifiers,
    cancelledIdentifiers,
    newlyFiredOverdueKeys: plan.newlyFiredOverdueKeys,
  };
}

/** Cancels every scheduled notification of ours (opt-out / wipe). Foreign ones survive. */
export async function cancelStaleBillRemindersWithPort(port: BillNotificationPort): Promise<string[]> {
  const scheduled = await port.getAllScheduledNotificationsAsync();
  const plan = planBillReminderSync([], scheduled, []);
  const cancelledIdentifiers: string[] = [];
  for (const identifier of plan.toCancelIdentifiers) {
    await port.cancelScheduledNotificationAsync(identifier);
    cancelledIdentifiers.push(identifier);
  }
  return cancelledIdentifiers;
}

/**
 * The sole permission-prompt path. Prepares the handler + Android channel
 * FIRST (Android 13+ will not show the prompt until a channel exists),
 * then requests. Call ONLY from an explicit user tap.
 */
export async function requestBillRemindersPermissionWithPort(port: BillNotificationPort): Promise<boolean> {
  await port.prepareForScheduling();
  const status = await port.requestPermissionsAsync();
  return status.granted === true;
}

/** Reads permission status without prompting or preparing anything. */
export async function getBillRemindersPermissionWithPort(
  port: BillNotificationPort,
): Promise<BillReminderPermissionStatus> {
  const status = await port.getPermissionsAsync();
  return { granted: status.granted === true, canAskAgain: status.canAskAgain !== false };
}

type NotificationsModule = typeof import('expo-notifications');

let cachedNativePort: BillNotificationPort | null = null;

function loadNativePort(): BillNotificationPort {
  if (cachedNativePort) return cachedNativePort;
  // Lazy require: a top-level native import would break `node --test`
  // importing this file (see backupJsonFileImport.ts).
  // eslint-disable-next-line @typescript-eslint/no-require-imports
  const Notifications = require('expo-notifications') as NotificationsModule;
  const port: BillNotificationPort = {
    async prepareForScheduling() {
      Notifications.setNotificationHandler({
        handleNotification: async () => ({
          shouldShowBanner: true,
          shouldShowList: true,
          shouldPlaySound: false,
          shouldSetBadge: false,
        }),
      });
      await Notifications.setNotificationChannelAsync(BILL_REMINDER_CHANNEL_ID, {
        name: BILL_REMINDER_CHANNEL_NAME,
        importance: Notifications.AndroidImportance.HIGH,
        lightColor: CHANNEL_LIGHT_COLOR,
      });
    },
    async getAllScheduledNotificationsAsync() {
      const all = await Notifications.getAllScheduledNotificationsAsync();
      return all.map((entry) => ({
        identifier: entry.identifier,
        content: entry.content ?? null,
        trigger: entry.trigger ?? null,
      }));
    },
    async scheduleNotificationAsync(request) {
      return Notifications.scheduleNotificationAsync({
        content: {
          title: request.content.title,
          body: request.content.body,
          data: request.content.data,
        },
        trigger: {
          type: Notifications.SchedulableTriggerInputTypes.DATE,
          date: new Date(request.trigger.date),
          channelId: request.trigger.channelId,
          delivery: request.trigger.delivery,
        },
      });
    },
    async cancelScheduledNotificationAsync(identifier) {
      await Notifications.cancelScheduledNotificationAsync(identifier);
    },
    async getPermissionsAsync() {
      const status = await Notifications.getPermissionsAsync();
      return { granted: status.granted === true, canAskAgain: status.canAskAgain !== false };
    },
    async requestPermissionsAsync() {
      const status = await Notifications.requestPermissionsAsync();
      return { granted: status.granted === true, canAskAgain: status.canAskAgain !== false };
    },
  };
  cachedNativePort = port;
  return port;
}

// Serializes native syncs so simultaneous focus/foreground triggers (or a
// wipe cancel racing a reschedule) cannot list-then-schedule duplicates.
let syncQueue: Promise<unknown> = Promise.resolve();
function enqueueSync<T>(task: () => Promise<T>): Promise<T> {
  const run = syncQueue.then(task, task);
  syncQueue = run.then(
    () => undefined,
    () => undefined,
  );
  return run;
}

/**
 * Native entry point used by the app: reconciles `intents` against the OS
 * schedule (cancel stale ours, schedule missing) and reports newly fired
 * overdue keys for the caller to persist. Never requests permission.
 */
export async function scheduleReminders(
  intents: readonly BillReminderIntent[],
  opts: ScheduleRemindersOptions = {},
): Promise<BillReminderSyncResult> {
  const port = opts.port ?? loadNativePort();
  return enqueueSync(() =>
    syncBillRemindersWithPort(intents, port, opts.firedOverdueKeys ?? []),
  );
}

/** Native opt-out/wipe path: cancels all of our scheduled notifications. */
export async function cancelStaleBillReminders(
  opts: ScheduleRemindersOptions = {},
): Promise<string[]> {
  const port = opts.port ?? loadNativePort();
  return enqueueSync(() => cancelStaleBillRemindersWithPort(port));
}

/**
 * Requests the notifications permission. EXPLICIT USER TAP ONLY — never
 * call from mount/focus/foreground effects.
 */
export async function requestBillRemindersPermission(
  opts: ScheduleRemindersOptions = {},
): Promise<boolean> {
  const port = opts.port ?? loadNativePort();
  return requestBillRemindersPermissionWithPort(port);
}

/** Current permission status, no prompt. */
export async function getBillRemindersPermission(
  opts: ScheduleRemindersOptions = {},
): Promise<BillReminderPermissionStatus> {
  const port = opts.port ?? loadNativePort();
  return getBillRemindersPermissionWithPort(port);
}
