import test from 'node:test';
import assert from 'node:assert/strict';
import { nextThemeMode } from './themeCycle.ts';

// tokens.ts pulls in typography.ts -> react-native (Platform) and an
// extensionless './typography' specifier, neither of which Node ESM can
// load; so the cycle lives in the pure, RN-free themeCycle.ts (type-only
// import of ThemeMode from tokens.ts is erased at runtime) and tokens.ts
// re-exports it. The home sun/moon button cycles this tri-state
// preference instead of toggling binary, so a System preference is
// never falsified.
test('nextThemeMode cycles light -> dark -> system -> light', () => {
  assert.equal(nextThemeMode('light'), 'dark');
  assert.equal(nextThemeMode('dark'), 'system');
  assert.equal(nextThemeMode('system'), 'light');
});
