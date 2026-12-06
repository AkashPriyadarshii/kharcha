# kharcha-rn — Architecture

```text
[UPI Notification / SMS]
   │
   ▼ (Runs in background even when JS is killed)
modules/kharcha-engine/android/
   ├── KharchaNotificationListenerService.kt
   ├── KharchaSmsReceiver.kt (OppoSpeechAssist dedup)
   ├── KharchaCapturePipeline.kt (Telephony.Sms.Inbox)
   ├── KharchaDb.kt (SQLite: amount_paise INTEGER, content_hash TEXT)
   └── KharchaEngineModule.kt (Expo Modules API) ──▶ libkharcha_core.so (UniFFI 0.33.0)
   │
   ▼ (Async Expo Module Bridge)
app/ (Expo Router)
   ├── (tabs)/index.tsx      (Pulse)
   ├── (tabs)/ledger.tsx     (Ledger + applyFilter)
   ├── (tabs)/insights.tsx   (Insights + detectRecurring + applySmartRules)
   └── (tabs)/split.tsx      (Split + splitBill + simplifyDebts)
```
