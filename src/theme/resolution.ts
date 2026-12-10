import { useColorScheme } from 'react-native';
import { resolveThemeMode, type ResolvedThemeMode, type ThemeMode } from './tokens';

/** Live-resolved theme: re-renders when the OS scheme changes. */
export function useResolvedThemeMode(mode: ThemeMode): ResolvedThemeMode {
  const scheme = useColorScheme();
  return resolveThemeMode(mode, scheme);
}
