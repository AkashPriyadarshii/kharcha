export interface SettingsEntry {
  id: string;
  title: string;
  keywords: string[];
  section: string;
  /**
   * Browse-row anchor a search tap lands on (registered via the same
   * offset map as sections). Defaults to the entry id; consolidated
   * browse rows (data-export, data-restore, about) alias several
   * entries onto one physical row. Required on every
   * open-settings-section entry.
   */
  rowId?: string;
  action:
    | { type: 'route'; route: string }
    | { type: 'open-settings-section'; sectionId: string }
    | { type: 'none' };
}

const settingsSection = (sectionId: string): SettingsEntry['action'] => ({
  type: 'open-settings-section',
  sectionId,
});

/**
 * Searchable registry of every settings row and jump target.
 * Modal-derived titles are the exact user-visible labels from the
 * profile settings modal (groups: ON-DEVICE CAPTURE, PREFERENCES,
 * DATA, ABOUT, shown title-cased here) plus its About section.
 */
export const SETTINGS_REGISTRY: SettingsEntry[] = [
  // Identity (merged profile card)
  {
    id: 'edit-name',
    rowId: 'edit-name',
    title: 'Edit name',
    keywords: ['name', 'profile name', 'rename', 'display name'],
    section: 'Identity',
    action: settingsSection('identity'),
  },
  // Capture (modal group: ON-DEVICE CAPTURE)
  {
    id: 'notification-listener',
    rowId: 'notification-listener',
    title: 'Notification Listener',
    keywords: ['sms', 'capture', 'tracking', 'automatic', 'bank alerts', 'listener'],
    section: 'Capture',
    action: settingsSection('capture'),
  },
  {
    id: 'scan-30d-sms',
    rowId: 'scan-30d-sms',
    title: 'Scan SMS inbox',
    keywords: ['sms', 'scan', 'history', 'backfill', 'import sms'],
    section: 'Capture',
    action: settingsSection('capture'),
  },
  {
    id: 'sms-checkup',
    title: 'SMS check-up',
    keywords: ['sms', 'scan', 'checkup'],
    section: 'Capture',
    action: { type: 'route', route: '/settings-sms-checkup' },
  },
  {
    id: 'capture-status',
    title: 'Capture status',
    keywords: ['tracking', 'capture', 'listener'],
    section: 'Capture',
    action: { type: 'route', route: '/settings-tracking' },
  },
  {
    id: 'unrecognized-messages',
    title: 'Unrecognized messages',
    keywords: ['unrecognized', 'inbox', 'missed', 'sms', 'unparsed', 'unknown'],
    section: 'Capture',
    action: { type: 'route', route: '/unrecognized' },
  },
  {
    id: 'smart-rules',
    title: 'Smart rules',
    keywords: ['rules', 'automation'],
    section: 'Capture',
    action: { type: 'route', route: '/rules' },
  },
  // Preferences (modal group: PREFERENCES)
  {
    id: 'monthly-budget',
    rowId: 'monthly-budget',
    title: 'Monthly Budget',
    keywords: ['budget', 'limit', 'spending limit', 'monthly limit'],
    section: 'Preferences',
    action: settingsSection('preferences'),
  },
  {
    id: 'appearance',
    rowId: 'appearance',
    title: 'Appearance',
    keywords: ['theme', 'dark', 'light', 'mode'],
    section: 'Preferences',
    action: settingsSection('preferences'),
  },
  {
    id: 'stealth-mode',
    rowId: 'stealth-mode',
    title: 'Stealth Mode',
    keywords: ['hide', 'hidden', 'privacy', 'blur', 'amounts'],
    section: 'Preferences',
    action: settingsSection('preferences'),
  },
  {
    id: 'haptic-feedback',
    rowId: 'haptic-feedback',
    title: 'Haptic Feedback',
    keywords: ['vibration', 'haptics', 'buzz'],
    section: 'Preferences',
    action: settingsSection('preferences'),
  },
  {
    id: 'biometric-app-lock',
    rowId: 'biometric-app-lock',
    title: 'Biometric App Lock',
    keywords: ['fingerprint', 'lock', 'security', 'unlock', 'face'],
    section: 'Preferences',
    action: settingsSection('preferences'),
  },
  // Alerts (merged profile section)
  {
    id: 'burst-alerts',
    rowId: 'burst-alerts',
    title: 'Burst alerts',
    keywords: ['burst', 'purchase spree', 'spree', 'alerts', 'several purchases'],
    section: 'Alerts',
    action: settingsSection('alerts'),
  },
  {
    id: 'late-night-alerts',
    rowId: 'late-night-alerts',
    title: 'Late-night alerts',
    keywords: ['late night', 'night', 'alerts', '11pm', 'spending'],
    section: 'Alerts',
    action: settingsSection('alerts'),
  },
  {
    id: 'weekly-spike-alerts',
    rowId: 'weekly-spike-alerts',
    title: 'Weekly spike alerts',
    keywords: ['weekly', 'spike', 'alerts', 'unusual week'],
    section: 'Alerts',
    action: settingsSection('alerts'),
  },
  // Formats (merged profile section)
  {
    id: 'number-format',
    rowId: 'number-format',
    title: 'Number format',
    keywords: ['currency', 'rupee', 'number locale', 'numbering', 'indian', 'international', 'grouping'],
    section: 'Formats',
    action: settingsSection('formats'),
  },
  {
    id: 'date-format',
    rowId: 'date-format',
    title: 'Date format',
    keywords: ['dmy', 'mdy', 'date order', 'day month year', 'iso'],
    section: 'Formats',
    action: settingsSection('formats'),
  },
  {
    id: 'app-lock-timeout',
    rowId: 'app-lock-timeout',
    title: 'App lock timeout',
    keywords: ['lock timeout', 'auto lock', 'timeout', 'lock', 'security'],
    section: 'Preferences',
    action: settingsSection('preferences'),
  },
  // Data (modal group: DATA)
  {
    id: 'export-csv',
    rowId: 'data-export',
    title: 'Export transactions',
    keywords: ['Export CSV', 'csv', 'download', 'spreadsheet', 'export'],
    section: 'Data',
    action: settingsSection('data'),
  },
  {
    id: 'backup-json',
    rowId: 'data-export',
    title: 'Backup JSON',
    keywords: ['backup', 'export', 'json', 'download'],
    section: 'Data',
    action: settingsSection('data'),
  },
  {
    id: 'encrypted-backup',
    rowId: 'data-export',
    title: 'Export encrypted backup',
    keywords: ['encrypted backup', 'backup schedule', 'backup reminder', 'passphrase', 'schedule', 'remind'],
    section: 'Data',
    action: settingsSection('data'),
  },
  {
    id: 'restore-encrypted-backup',
    rowId: 'data-restore',
    title: 'Restore encrypted backup',
    keywords: ['encrypted backup', 'restore', 'passphrase', 'recover'],
    section: 'Data',
    action: settingsSection('data'),
  },
  {
    id: 'backup-reminder',
    rowId: 'data-export',
    title: 'Remind me to back up',
    keywords: ['backup schedule', 'backup reminder', 'encrypted backup', 'schedule', 'remind', 'due'],
    section: 'Data',
    action: settingsSection('data'),
  },
  {
    id: 'restore-json',
    rowId: 'data-restore',
    title: 'Restore JSON',
    keywords: ['restore', 'backup', 'json', 'import'],
    section: 'Data',
    action: settingsSection('data'),
  },
  {
    id: 'import-csv',
    rowId: 'data-restore',
    title: 'Import CSV',
    keywords: ['csv', 'upload', 'import', 'spreadsheet', 'ledger'],
    section: 'Data',
    action: settingsSection('data'),
  },
  {
    id: 'import-statement',
    title: 'Import statement',
    keywords: ['import', 'csv', 'statement'],
    section: 'Data',
    action: { type: 'route', route: '/import-statement' },
  },
  {
    id: 'privacy-data-policy',
    rowId: 'data-privacy',
    title: 'Privacy & Data Policy',
    keywords: ['privacy', 'policy', 'data', 'on-device', 'personal data'],
    section: 'Data',
    action: settingsSection('data'),
  },
  {
    id: 'wipe-local-data',
    rowId: 'wipe-local-data',
    title: 'Wipe Local Data',
    keywords: ['delete', 'erase', 'wipe', 'reset', 'danger'],
    section: 'Danger zone',
    action: settingsSection('danger-zone'),
  },
  // About (modal About section)
  {
    id: 'copy-diagnostics',
    rowId: 'about',
    title: 'Copy diagnostics',
    keywords: ['diagnostics', 'debug', 'version', 'device info'],
    section: 'About',
    action: settingsSection('about'),
  },
  {
    id: 'built-by',
    rowId: 'about',
    title: 'Built by',
    keywords: ['developer', 'author', 'about'],
    section: 'About',
    action: settingsSection('about'),
  },
  {
    id: 'report-an-issue',
    rowId: 'about',
    title: 'Report an issue',
    keywords: ['bug', 'issue', 'problem', 'support'],
    section: 'About',
    action: settingsSection('about'),
  },
  {
    id: 'email-the-developer',
    rowId: 'about',
    title: 'Email the developer',
    keywords: ['email', 'contact', 'developer', 'mail'],
    section: 'About',
    action: settingsSection('about'),
  },
  {
    id: 'support-this-project',
    rowId: 'about',
    title: 'Support this project',
    keywords: ['support', 'donate', 'help', 'contribute'],
    section: 'About',
    action: settingsSection('about'),
  },
  {
    id: 'website',
    rowId: 'about',
    title: 'Website',
    keywords: ['web', 'site', 'online'],
    section: 'About',
    action: settingsSection('about'),
  },
  {
    id: 'source-code',
    rowId: 'about',
    title: 'Source code',
    keywords: ['code', 'github', 'repository', 'open source'],
    section: 'About',
    action: settingsSection('about'),
  },
  {
    id: 'open-source-licenses',
    rowId: 'about',
    title: 'Open-source licenses',
    keywords: ['licenses', 'notices', 'credits', 'open source'],
    section: 'About',
    action: settingsSection('about'),
  },
  {
    id: 'last-backup',
    rowId: 'about',
    title: 'Last backup',
    keywords: ['backup', 'last', 'timestamp', 'export'],
    section: 'About',
    action: settingsSection('about'),
  },
  // Existing routes / tabs reachable from the app
  {
    id: 'accounts',
    title: 'Accounts',
    keywords: ['bank', 'accounts', 'balances', 'wallets'],
    section: 'Accounts & categories',
    action: { type: 'route', route: '/accounts' },
  },
  {
    id: 'net-worth',
    title: 'Net worth',
    keywords: ['net', 'worth', 'assets', 'liabilities'],
    section: 'Accounts & categories',
    action: { type: 'route', route: '/networth' },
  },
  {
    id: 'categories',
    title: 'Categories',
    keywords: ['categories', 'custom category', 'hide category', 'show category', 'add category'],
    section: 'Accounts & categories',
    action: { type: 'route', route: '/categories' },
  },
  {
    id: 'learned-categories',
    title: 'Learned categories',
    keywords: ['learned', 'merchant', 'forget merchant', 'remembered category', 'auto category'],
    section: 'Accounts & categories',
    action: { type: 'route', route: '/learned-categories' },
  },
  {
    id: 'review-inbox',
    title: 'Review inbox',
    keywords: ['review', 'inbox', 'queue', 'needs review', 'unsorted', 'unrecognized', 'low confidence'],
    section: 'Planning',
    action: { type: 'route', route: '/review-inbox' },
  },
  {
    id: 'period-reviews',
    title: 'Period reviews',
    keywords: ['review', 'month', 'week', 'year', 'compare', 'delta'],
    section: 'Planning',
    action: { type: 'route', route: '/reviews' },
  },
  {
    id: 'share-card',
    title: 'Share card',
    keywords: ['share', 'card', 'summary', 'image', 'period', 'png', 'export'],
    section: 'Planning',
    action: { type: 'route', route: '/share-card' },
  },
  {
    id: 'spending-calendar',
    title: 'Spending calendar',
    keywords: ['calendar', 'daily', 'spending', 'days'],
    section: 'Planning',
    action: { type: 'route', route: '/calendar' },
  },
  {
    id: 'plan',
    title: 'Plan',
    keywords: ['bills', 'budgets', 'goals'],
    section: 'Planning',
    action: { type: 'route', route: '/plan' },
  },
  {
    id: 'split',
    title: 'Split',
    keywords: ['split bill', 'share', 'friends', 'settle', 'group expense'],
    section: 'Planning',
    action: { type: 'route', route: '/(tabs)/split' },
  },
  {
    id: 'insights',
    title: 'Insights',
    keywords: ['insights', 'trends', 'forecast', 'analysis', 'charts'],
    section: 'Planning',
    action: { type: 'route', route: '/(tabs)/insights' },
  },
  {
    id: 'achievements',
    title: 'Achievements',
    keywords: ['achievements', 'badges', 'milestones'],
    section: 'Planning',
    action: { type: 'route', route: '/achievements' },
  },
];

function rankOf(entry: SettingsEntry, query: string): number {
  const title = entry.title.toLowerCase();
  if (title.startsWith(query)) return 0;
  if (title.includes(query)) return 1;
  if (entry.keywords.some((k) => k.toLowerCase().includes(query))) return 2;
  if (entry.section.toLowerCase().includes(query)) return 3;
  return 4;
}

export function searchSettings(entries: SettingsEntry[], query: string): SettingsEntry[] {
  const normalized = query.trim().toLowerCase().replace(/\s+/g, ' ');
  if (!normalized) return [...entries];
  const tokens = normalized.split(' ');
  const matched: { entry: SettingsEntry; rank: number; index: number }[] = [];
  entries.forEach((entry, index) => {
    const haystacks = [
      entry.title.toLowerCase(),
      entry.section.toLowerCase(),
      ...entry.keywords.map((k) => k.toLowerCase()),
    ];
    const allTokensMatch = tokens.every((token) => haystacks.some((h) => h.includes(token)));
    if (allTokensMatch) matched.push({ entry, rank: rankOf(entry, normalized), index });
  });
  matched.sort((a, b) => a.rank - b.rank || a.index - b.index);
  return matched.map((m) => m.entry);
}
