// Wave C C2 (memo10 P1-3): Calendar day detail links into Ledger filtered
// to that date. Static-scan limits: proves the navigation literals exist,
// not runtime navigation (device pass owns that).
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const R = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');
const calendar = R('../../app/calendar.tsx');
const ledger = R('../../app/(tabs)/ledger.tsx');

test('C2: calendar day rows and +N more navigate to Ledger with date param', () => {
  assert.match(
    calendar,
    /router\.push\(\{\s*pathname: '\/\(tabs\)\/ledger',\s*params: \{ date:/,
    'calendar has no Ledger date navigation',
  );
  // The old inert View row and inert "+N more" Text must be gone.
  assert.doesNotMatch(calendar, /<View\s+key=\{`tx-\$\{tx\.id\}/, 'calendar day rows are still inert Views');
  assert.match(
    calendar,
    /<Pressable[\s\S]{0,300}accessibilityLabel=\{`View \$\{selectedTransactions\.length - 8\} more in Ledger`\}/,
    'calendar +N more is not a Pressable Ledger link',
  );
});

test('C2: ledger consumes date param and passes it to filterTransactions', () => {
  assert.match(ledger, /useLocalSearchParams<\{[^}]*date\?: string/, 'ledger does not read the date param');
  assert.match(ledger, /filterTransactions\(transactions, deferredQuery, activeFilter, activeCategory, activeDate\)/, 'ledger does not pass activeDate to filterTransactions');
});
