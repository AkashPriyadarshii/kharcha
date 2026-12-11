import { Redirect, useLocalSearchParams } from 'expo-router';

/**
 * One-release shim: /settings used to be its own screen; the merged
 * Profile/Settings screen lives at /profile. Redirect replaces this
 * route in the stack (expo-router Redirect uses router.replace), so
 * Back from /profile returns to whatever opened /settings — no loop,
 * no trap. All params (sectionId today) pass through defensively.
 * Remove this file and its Stack.Screen registration next release.
 */
export default function SettingsScreen() {
  const params = useLocalSearchParams<Record<string, string | string[]>>();
  const forwarded: Record<string, string | string[]> = {};
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined) forwarded[key] = value;
  }
  return <Redirect href={{ pathname: '/profile', params: forwarded }} />;
}
