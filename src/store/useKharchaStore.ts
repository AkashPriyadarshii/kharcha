import AsyncStorage from '@react-native-async-storage/async-storage';
import { Appearance, PermissionsAndroid, Platform } from 'react-native';
import { create } from 'zustand';
import { KharchaEngine, type KharchaTransaction, type RecurringSubscription } from '../../modules/kharcha-engine';
import type { ThemeMode } from '../theme/tokens';

const SETTINGS_STORAGE_KEY = 'kharcha.settings.v1';

interface PersistedSettings {
  monthlyLimitPaise: number;
  themeMode: ThemeMode;
  stealth: boolean;
  onboardingDismissed: boolean;
  hapticsEnabled: boolean;
  biometricEnabled: boolean;
}

function persistSettings(state: PersistedSettings & { settingsHydrated: boolean }): void {
  if (!state.settingsHydrated) return;
  const payload: PersistedSettings = {
    monthlyLimitPaise: state.monthlyLimitPaise,
    themeMode: state.themeMode,
    stealth: state.stealth,
    onboardingDismissed: state.onboardingDismissed,
    hapticsEnabled: state.hapticsEnabled,
    biometricEnabled: state.biometricEnabled,
  };
  void (async () => {
    try {
      await AsyncStorage.setItem(SETTINGS_STORAGE_KEY, JSON.stringify(payload));
    } catch {
      // Ignore storage write errors so UI never blocks
    }
  })();
}

function isNullableString(val: unknown): val is string | null {
  return val === null || typeof val === 'string';
}

function isValidTransaction(item: unknown): item is KharchaTransaction {
  if (!item || typeof item !== 'object') return false;
  const tx = item as Record<string, unknown>;
  return (
    typeof tx.id === 'number' &&
    Number.isSafeInteger(tx.id) &&
    typeof tx.amountPaise === 'number' &&
    Number.isSafeInteger(tx.amountPaise) &&
    tx.amountPaise >= 0 &&
    typeof tx.merchant === 'string' &&
    typeof tx.category === 'string' &&
    typeof tx.isIncome === 'boolean' &&
    isNullableString(tx.upiRef) &&
    (tx.balancePaise === null || (typeof tx.balancePaise === 'number' && Number.isSafeInteger(tx.balancePaise))) &&
    isNullableString(tx.accountMask) &&
    isNullableString(tx.bankName) &&
    typeof tx.needsReview === 'boolean' &&
    isNullableString(tx.paymentMethod) &&
    isNullableString(tx.note) &&
    typeof tx.sender === 'string' &&
    typeof tx.timestampMs === 'number' &&
    Number.isFinite(tx.timestampMs) &&
    typeof tx.contentHash === 'string' &&
    typeof tx.isDeleted === 'boolean'
  );
}

const DAY_MS = 86_400_000;
const now = Date.now();

const SEED_TRANSACTIONS: KharchaTransaction[] = [
  { id: 1, amountPaise: 34000, merchant: 'Zomato', category: 'Food', isIncome: false, upiRef: '623829102812', balancePaise: 1240000, accountMask: '1234', bankName: 'HDFC', needsReview: false, paymentMethod: 'UPI', note: 'lunch #office', sender: 'AD-HDFCBK-S', timestampMs: now - 3_600_000, contentHash: '1', isDeleted: false },
  { id: 2, amountPaise: 68500, merchant: 'Swiggy Instamart', category: 'Groceries', isIncome: false, upiRef: '529018471234', balancePaise: 4821000, accountMask: '1092', bankName: 'ICICI', needsReview: false, paymentMethod: 'RUPAY_CC', note: '#home', sender: 'VM-ICICIB-T', timestampMs: now - 14_400_000, contentHash: '2', isDeleted: false },
  { id: 3, amountPaise: 12000, merchant: 'Mother Dairy', category: 'Groceries', isIncome: false, upiRef: null, balancePaise: 88000, accountMask: null, bankName: 'UPI Lite', needsReview: false, paymentMethod: 'UPI_LITE', note: null, sender: 'COM.PHONEPE.APP', timestampMs: now - 25_000_000, contentHash: '3', isDeleted: false },
  { id: 4, amountPaise: 64900, merchant: 'Netflix', category: 'Subscriptions', isIncome: false, upiRef: '449012349876', balancePaise: null, accountMask: '1234', bankName: 'HDFC', needsReview: false, paymentMethod: 'UPI', note: 'AutoPay', sender: 'AD-HDFCBK-S', timestampMs: now - 2 * DAY_MS, contentHash: '4', isDeleted: false },
  { id: 5, amountPaise: 42000, merchant: 'Uber', category: 'Travel', isIncome: false, upiRef: null, balancePaise: null, accountMask: '9912', bankName: 'Axis', needsReview: true, paymentMethod: 'RUPAY_CC', note: null, sender: 'AX-AXISBK-S', timestampMs: now - 3 * DAY_MS, contentHash: '5', isDeleted: false },
  { id: 6, amountPaise: 4505000, merchant: 'Acme Corp', category: 'Income', isIncome: true, upiRef: '998811223344', balancePaise: null, accountMask: '1234', bankName: 'HDFC', needsReview: false, paymentMethod: 'UPI', note: 'Salary', sender: 'AD-HDFCBK-S', timestampMs: now - 4 * DAY_MS, contentHash: '6', isDeleted: false },
  { id: 7, amountPaise: 64900, merchant: 'Netflix', category: 'Subscriptions', isIncome: false, upiRef: '449012340001', balancePaise: null, accountMask: '1234', bankName: 'HDFC', needsReview: false, paymentMethod: 'UPI', note: 'AutoPay', sender: 'AD-HDFCBK-S', timestampMs: now - 32 * DAY_MS, contentHash: '7', isDeleted: false },
];

interface KharchaState {
  themeMode: ThemeMode;
  stealth: boolean;
  onboardingDismissed: boolean;
  hapticsEnabled: boolean;
  biometricEnabled: boolean;
  monthlyLimitPaise: number;
  transactions: KharchaTransaction[];
  recurring: RecurringSubscription[];
  hydrated: boolean;
  settingsHydrated: boolean;
  deletedStack: KharchaTransaction[];
  lastDeleted: KharchaTransaction | null;
  errorMsg: string | null;
  toggleTheme: () => void;
  toggleStealth: () => void;
  setOnboardingDismissed: (v: boolean) => void;
  toggleHaptics: () => void;
  setBiometricEnabled: (v: boolean) => void;
  setMonthlyLimit: (paise: number) => void;
  hydrate: () => Promise<void>;
  hydrateSettings: () => Promise<void>;
  addManual: (amountPaise: number, merchant: string, category: string) => Promise<void>;
  updateTx: (id: number, merchant: string, category: string, note: string | null) => Promise<void>;
  softDeleteTx: (id: number) => Promise<void>;
  undoDelete: () => Promise<void>;
  clearLastDeleted: () => void;
  clearError: () => void;
  drainSms: () => Promise<number>;
  exportJsonBackup: () => string;
  restoreFromJson: (raw: string) => Promise<number>;
  wipeAllData: () => Promise<void>;
}

export const useKharchaStore = create<KharchaState>((set, get) => ({
  themeMode: Appearance.getColorScheme() === 'light' ? 'light' : 'dark',
  stealth: false,
  onboardingDismissed: false,
  hapticsEnabled: true,
  biometricEnabled: false,
  monthlyLimitPaise: 3_000_000,
  transactions: SEED_TRANSACTIONS,
  recurring: [
    { merchant: 'Netflix', amountPaise: 64900, cadence: 'Monthly', occurrences: 2, lastTimestampMs: now - 2 * DAY_MS, nextExpectedMs: now + 28 * DAY_MS },
  ],
  hydrated: false,
  settingsHydrated: false,
  deletedStack: [],
  lastDeleted: null,
  errorMsg: null,

  toggleTheme: () => {
    set((s) => ({ themeMode: s.themeMode === 'dark' ? 'light' : 'dark' }));
    persistSettings(get());
  },
  toggleStealth: () => {
    set((s) => ({ stealth: !s.stealth }));
    persistSettings(get());
  },
  setOnboardingDismissed: (v) => {
    set({ onboardingDismissed: v });
    persistSettings(get());
  },
  toggleHaptics: () => {
    set((s) => ({ hapticsEnabled: !s.hapticsEnabled }));
    persistSettings(get());
  },
  setBiometricEnabled: (v) => {
    set({ biometricEnabled: v });
    persistSettings(get());
  },
  setMonthlyLimit: (paise) => {
    set({ monthlyLimitPaise: Math.max(10_000, Math.round(paise)) });
    persistSettings(get());
  },

  hydrateSettings: async () => {
    try {
      const raw = await AsyncStorage.getItem(SETTINGS_STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw) as Partial<PersistedSettings>;
        const patch: Partial<KharchaState> = {};
        if (
          typeof parsed.monthlyLimitPaise === 'number' &&
          Number.isFinite(parsed.monthlyLimitPaise)
        ) {
          patch.monthlyLimitPaise = Math.max(10_000, Math.round(parsed.monthlyLimitPaise));
        }
        if (parsed.themeMode === 'dark' || parsed.themeMode === 'light') {
          patch.themeMode = parsed.themeMode;
        }
        if (typeof parsed.stealth === 'boolean') {
          patch.stealth = parsed.stealth;
        }
        if (typeof parsed.onboardingDismissed === 'boolean') {
          patch.onboardingDismissed = parsed.onboardingDismissed;
        }
        if (typeof parsed.hapticsEnabled === 'boolean') {
          patch.hapticsEnabled = parsed.hapticsEnabled;
        }
        if (typeof parsed.biometricEnabled === 'boolean') {
          patch.biometricEnabled = parsed.biometricEnabled;
        }
        set({ ...patch, settingsHydrated: true });
        return;
      }
    } catch {
      // Ignore storage read/parse errors and mark hydrated
    }
    set({ settingsHydrated: true });
  },

  hydrate: async () => {
    if (!KharchaEngine.isNativeAvailable()) {
      set({ hydrated: true });
      return;
    }
    try {
      const [txs, subs] = await Promise.all([
        KharchaEngine.getTransactions(),
        KharchaEngine.detectRecurring(),
      ]);
      set({ transactions: txs, recurring: subs, hydrated: true, errorMsg: null });
    } catch (err) {
      set({
        hydrated: true,
        errorMsg: err instanceof Error ? err.message : 'Failed to load transactions',
      });
    }
  },

  addManual: async (amountPaise, merchant, category) => {
    try {
      const created = await KharchaEngine.addManualTransaction(amountPaise, merchant, category);
      const tx: KharchaTransaction = created ?? {
        id: Date.now(),
        amountPaise,
        merchant,
        category,
        isIncome: false,
        upiRef: null,
        balancePaise: null,
        accountMask: null,
        bankName: null,
        needsReview: false,
        paymentMethod: 'CASH',
        note: null,
        sender: 'MANUAL',
        timestampMs: Date.now(),
        contentHash: '0',
        isDeleted: false,
      };
      set((s) => ({ transactions: [tx, ...s.transactions], errorMsg: null }));
    } catch (err) {
      set({ errorMsg: err instanceof Error ? err.message : 'Failed to add transaction' });
      throw err;
    }
  },

  updateTx: async (id, merchant, category, note) => {
    const prev = get().transactions;
    set((s) => ({
      transactions: s.transactions.map((t) =>
        t.id === id ? { ...t, merchant, category, note, needsReview: false } : t
      ),
    }));
    try {
      await KharchaEngine.updateTransaction(id, merchant, category, note);
    } catch (err) {
      set({ transactions: prev });
      throw err;
    }
  },

  softDeleteTx: async (id) => {
    const target = get().transactions.find((t) => t.id === id) ?? null;
    if (!target) return;
    set((s) => {
      const nextStack = [...s.deletedStack, target];
      return {
        transactions: s.transactions.filter((t) => t.id !== id),
        deletedStack: nextStack,
        lastDeleted: target,
      };
    });
    try {
      await KharchaEngine.softDeleteTransaction(id);
    } catch (err) {
      set((s) => {
        const nextStack = s.deletedStack.filter((t) => t.id !== id);
        const alreadyPresent = s.transactions.some((t) => t.id === id);
        return {
          transactions: alreadyPresent
            ? s.transactions
            : [target, ...s.transactions].sort((a, b) => b.timestampMs - a.timestampMs),
          deletedStack: nextStack,
          lastDeleted: nextStack[nextStack.length - 1] ?? null,
        };
      });
      throw err;
    }
  },

  undoDelete: async () => {
    const stack = get().deletedStack;
    const target = stack[stack.length - 1] ?? get().lastDeleted;
    if (!target) return;
    set((s) => {
      const nextStack = s.deletedStack.slice(0, -1);
      const alreadyPresent = s.transactions.some((t) => t.id === target.id);
      return {
        transactions: alreadyPresent
          ? s.transactions
          : [target, ...s.transactions].sort((a, b) => b.timestampMs - a.timestampMs),
        deletedStack: nextStack,
        lastDeleted: nextStack[nextStack.length - 1] ?? null,
      };
    });
    if (KharchaEngine.isNativeAvailable()) {
      try {
        await (KharchaEngine as unknown as { restoreTransaction?: (id: number) => Promise<void> })
          .restoreTransaction?.(target.id);
      } catch (err) {
        set((s) => ({
          transactions: s.transactions.filter((t) => t.id !== target.id),
          deletedStack: [...s.deletedStack, target],
          lastDeleted: target,
          errorMsg: err instanceof Error ? err.message : 'Failed to restore transaction',
        }));
        throw err;
      }
    }
  },

  clearLastDeleted: () => set({ deletedStack: [], lastDeleted: null }),
  clearError: () => set({ errorMsg: null }),

  drainSms: async () => {
    if (Platform.OS === 'android' && KharchaEngine.isNativeAvailable()) {
      const status = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.READ_SMS);
      if (status !== PermissionsAndroid.RESULTS.GRANTED) {
        return 0;
      }
    }
    const thirtyDaysAgo = Date.now() - 30 * DAY_MS;
    const count = await KharchaEngine.drainSmsInbox(thirtyDaysAgo);
    if (count > 0) await get().hydrate();
    return count;
  },

  exportJsonBackup: () =>
    JSON.stringify({
      version: 1,
      exportedAt: new Date().toISOString(),
      monthlyLimitPaise: get().monthlyLimitPaise,
      transactions: get().transactions,
    }),

  restoreFromJson: async (raw) => {
    const parsed = JSON.parse(raw, (key, value) =>
      key === '__proto__' || key === 'constructor' || key === 'prototype' ? undefined : value
    ) as {
      transactions?: unknown;
      monthlyLimitPaise?: unknown;
    } | null;
    if (!parsed || typeof parsed !== 'object' || !Array.isArray(parsed.transactions)) {
      throw new Error('Invalid backup JSON: missing transactions array');
    }
    const validTxs: KharchaTransaction[] = [];
    for (const item of parsed.transactions) {
      if (!isValidTransaction(item)) {
        throw new Error('Invalid backup JSON: malformed transaction entry');
      }
      validTxs.push(item);
    }
    const nextLimit =
      typeof parsed.monthlyLimitPaise === 'number' && Number.isFinite(parsed.monthlyLimitPaise)
        ? Math.max(10_000, Math.round(parsed.monthlyLimitPaise))
        : get().monthlyLimitPaise;
    set({
      transactions: validTxs,
      monthlyLimitPaise: nextLimit,
      deletedStack: [],
      lastDeleted: null,
      errorMsg: null,
    });
    if (KharchaEngine.isNativeAvailable()) {
      await (KharchaEngine as unknown as { replaceTransactions?: (txs: KharchaTransaction[]) => Promise<void> })
        .replaceTransactions?.(validTxs);
      await get().hydrate();
    }
    persistSettings(get());
    return validTxs.length;
  },

  wipeAllData: async () => {
    const current = get().transactions;
    if (KharchaEngine.isNativeAvailable()) {
      await Promise.all(
        current
          .filter((t) => !t.isDeleted)
          .map((t) => KharchaEngine.softDeleteTransaction(t.id))
      );
    }
    set({ transactions: [], recurring: [], deletedStack: [], lastDeleted: null, errorMsg: null });
  },
}));
