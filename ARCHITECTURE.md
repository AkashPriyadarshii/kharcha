# kharcha-rn — Architecture

```text
[UPI Notification / SMS]
   │
   ▼ (Runs in background even when JS is killed)
modules/kharcha-engine/android/
   ├── KharchaNotificationListenerService.kt
   ├── KharchaSmsReceiver.kt (OppoSpeechAssist dedup)
   ├── KharchaCapturePipeline.kt (Telephony.Sms.Inbox + OTP filter)
   ├── KharchaDb.kt (SQLite: amount_paise INTEGER, content_hash TEXT)
   └── KharchaEngineModule.kt (Expo Modules API) ──▶ libkharcha_core.so (UniFFI 0.33.0)
   │
   ▼ (Async Expo Module Bridge + Zustand Store: src/store/useKharchaStore.ts)
app/ (Expo Router)
   ├── (tabs)/index.tsx      (Pulse + computePulseBudgetMetrics)
   ├── (tabs)/ledger.tsx     (Ledger + FlashList + filterTransactions)
   ├── (tabs)/insights.tsx   (Insights + computeCategoryBudgets + SpendingHeatmap)
   └── (tabs)/split.tsx      (Split + KharchaEngine.splitBill + simplifyDebts)
```
