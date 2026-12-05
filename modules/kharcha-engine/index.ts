import { requireOptionalNativeModule } from 'expo-modules-core';

export interface KharchaTransaction {
  id: number;
  amountPaise: number;
  merchant: string;
  category: string;
  isIncome: boolean;
  upiRef: string | null;
  balancePaise: number | null;
  accountMask: string | null;
  bankName: string | null;
  needsReview: boolean;
  paymentMethod: string | null;
  note: string | null;
  sender: string;
  timestampMs: number;
  contentHash: string; // u64 stored as string to prevent JS float64 truncation
  isDeleted: boolean;
}

export interface SmartRuleInput {
  id: string;
  conditionType: 'contains' | 'startsWith' | 'exact';
  pattern: string;
  category: string | null;
  normalizedMerchant: string | null;
  priority: number;
}

export interface RecurringSubscription {
  merchant: string;
  amountPaise: number;
  cadence: 'Weekly' | 'Monthly' | 'Yearly';
  occurrences: number;
  lastTimestampMs: number;
  nextExpectedMs: number;
}

export interface DebtSettlement {
  debtor: string;
  creditor: string;
  amountPaise: number;
}

interface NativeKharchaEngine {
  isAvailable(): boolean;
  isNotificationListenerEnabled(): boolean;
  openNotificationListenerSettings(): void;
  ingestText(body: string, sender: string, timestampMs: number): Promise<KharchaTransaction | null>;
  drainSmsInbox(sinceMs: number): Promise<number>;
  getTransactions(): Promise<KharchaTransaction[]>;
  updateTransaction(id: number, merchant: string, category: string, note: string | null): Promise<void>;
  softDeleteTransaction(id: number): Promise<void>;
  restoreTransaction(id: number): Promise<void>;
  replaceTransactions(txs: KharchaTransaction[]): Promise<void>;
  addManualTransaction(amountPaise: number, merchant: string, category: string): Promise<KharchaTransaction>;
  splitBill(totalPaise: number, count: number): number[];
  simplifyDebts(balances: Array<{ name: string; netBalancePaise: number }>): DebtSettlement[];
  detectRecurring(): Promise<RecurringSubscription[]>;
}

const Native = requireOptionalNativeModule<NativeKharchaEngine>('KharchaEngine');

export const KharchaEngine = {
  isNativeAvailable(): boolean {
    return Boolean(Native);
  },
  isNotificationListenerEnabled(): boolean {
    return Native ? Native.isNotificationListenerEnabled() : false;
  },
  openNotificationListenerSettings(): void {
    Native?.openNotificationListenerSettings();
  },
  async ingestText(body: string, sender: string, timestampMs = Date.now()): Promise<KharchaTransaction | null> {
    if (!Native) return null;
    return Native.ingestText(body, sender, timestampMs);
  },
  async drainSmsInbox(sinceMs: number): Promise<number> {
    if (!Native) return 0;
    return Native.drainSmsInbox(sinceMs);
  },
  async getTransactions(): Promise<KharchaTransaction[]> {
    if (!Native) return [];
    return Native.getTransactions();
  },
  async updateTransaction(id: number, merchant: string, category: string, note: string | null): Promise<void> {
    if (!Native) return;
    await Native.updateTransaction(id, merchant, category, note);
  },
  async softDeleteTransaction(id: number): Promise<void> {
    if (!Native) return;
    await Native.softDeleteTransaction(id);
  },
  async restoreTransaction(id: number): Promise<void> {
    if (!Native) return;
    await Native.restoreTransaction(id);
  },
  async replaceTransactions(txs: KharchaTransaction[]): Promise<void> {
    if (!Native) return;
    await Native.replaceTransactions(txs);
  },
  async addManualTransaction(amountPaise: number, merchant: string, category: string): Promise<KharchaTransaction | null> {
    if (!Native) return null;
    return Native.addManualTransaction(amountPaise, merchant, category);
  },
  splitBill(totalPaise: number, count: number): number[] {
    if (!Number.isInteger(totalPaise) || !Number.isInteger(count) || count <= 0 || count > 10000) return [];
    if (Native) return Native.splitBill(totalPaise, count);
    const base = Math.floor(totalPaise / count);
    const rem = totalPaise % count;
    return Array.from({ length: count }, (_, i) => base + (i < rem ? 1 : 0));
  },
  simplifyDebts(balances: Array<{ name: string; netBalancePaise: number }>): DebtSettlement[] {
    if (Native) return Native.simplifyDebts(balances);
    const sum = balances.reduce((s, b) => s + b.netBalancePaise, 0);
    if (sum !== 0 || balances.length === 0) return [];
    const debtors = balances.filter((b) => b.netBalancePaise < 0).map((b) => ({ name: b.name, amt: -b.netBalancePaise }));
    const creditors = balances.filter((b) => b.netBalancePaise > 0).map((b) => ({ name: b.name, amt: b.netBalancePaise }));
    const out: DebtSettlement[] = [];
    while (debtors.length && creditors.length) {
      debtors.sort((a, b) => b.amt - a.amt);
      creditors.sort((a, b) => b.amt - a.amt);
      const d = debtors.shift()!;
      const c = creditors.shift()!;
      const pay = Math.min(d.amt, c.amt);
      out.push({ debtor: d.name, creditor: c.name, amountPaise: pay });
      if (d.amt > pay) debtors.push({ name: d.name, amt: d.amt - pay });
      if (c.amt > pay) creditors.push({ name: c.name, amt: c.amt - pay });
    }
    return out;
  },
  async detectRecurring(): Promise<RecurringSubscription[]> {
    if (!Native) return [];
    return Native.detectRecurring();
  },
};
