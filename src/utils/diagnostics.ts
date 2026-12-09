/**
 * Support-grade diagnostics. The input type is whitelisted by construction:
 * it has no field that can carry amounts, merchants, UPI refs, SMS bodies,
 * notes, or balances, so financial data cannot leak into a report.
 */
export interface DiagnosticsInput {
  version: string;
  build: string;
  os: string;
  arch: string;
  deviceModel: string | null;
  listenerEnabled: boolean;
  listenerBound: boolean;
  smsAccess: boolean;
  /** Realtime RECEIVE_SMS grant, reported separately from inbox READ_SMS. */
  smsRealtimeAccess?: boolean;
  transactionCount: number;
  unrecognizedCount: number;
}

export function transactionCountBucket(count: number): string {
  if (!Number.isFinite(count) || count <= 0) return '0 transactions';
  if (count < 10) return `${count} transaction${count === 1 ? '' : 's'}`;
  if (count < 100) return '10–100 transactions';
  if (count < 500) return '100–500 transactions';
  return '500+ transactions';
}

function captureSummary(input: DiagnosticsInput): string {
  const listener = input.listenerEnabled
    ? input.listenerBound
      ? 'notification listener on'
      : 'notification listener reconnecting'
    : 'notification listener off';
  let sms: string;
  if (input.smsAccess && input.smsRealtimeAccess === false) {
    sms = 'SMS inbox on, realtime off';
  } else if (!input.smsAccess && input.smsRealtimeAccess) {
    sms = 'realtime SMS on, inbox off';
  } else {
    sms = input.smsAccess ? 'SMS access on' : 'SMS access off';
  }
  return `${listener}, ${sms}`;
}

export function formatDiagnostics(input: DiagnosticsInput): string {
  const lines = [
    `Kharcha ${input.version} (${input.build}) · ${input.os} · ${input.arch}`,
  ];
  if (input.deviceModel) {
    lines.push(`Device: ${input.deviceModel}`);
  }
  lines.push(`Capture: ${captureSummary(input)}`);
  lines.push(
    `Ledger: ${transactionCountBucket(input.transactionCount)} · ${input.unrecognizedCount} unrecognized SMS`
  );
  return lines.join('\n');
}
