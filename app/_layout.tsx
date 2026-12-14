import { useFonts } from 'expo-font';
import { DarkTheme, DefaultTheme, router, Stack, ThemeProvider, usePathname } from 'expo-router';
import { ShareIntentProvider, useShareIntentContext } from 'expo-share-intent';
import { StatusBar } from 'expo-status-bar';
import * as SplashScreen from 'expo-splash-screen';
import { useEffect, useRef, useState } from 'react';
import { AccessibilityInfo, AppState } from 'react-native';
import { GestureHandlerRootView } from 'react-native-gesture-handler';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import 'react-native-reanimated';

import { KharchaEngine } from '../modules/kharcha-engine';

import { BiometricGate } from '../src/components/BiometricGate';
import { UndoToast } from '../src/components/UndoToast';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { intakeKey } from '../src/utils/shareIntake';

export {
  // Catch any errors thrown by the Layout component.
  ErrorBoundary,
} from 'expo-router';

export const unstable_settings = {
  // Ensure that reloading on `/modal` keeps a back button present.
  anchor: '(tabs)',
};

// Prevent the splash screen from auto-hiding before asset loading is complete.
SplashScreen.preventAutoHideAsync();

export default function RootLayout() {
  const [fontsLoaded, error] = useFonts({
    SpaceMono: require('../assets/fonts/SpaceMono-Regular.ttf'),
    'Allo-Regular': require('../assets/fonts/Allo-Regular.otf'),
    'Allo-Medium': require('../assets/fonts/Allo-Medium.otf'),
    'Allo-SemiBold': require('../assets/fonts/Allo-SemiBold.otf'),
    'Allo-Bold': require('../assets/fonts/Allo-Bold.otf'),
    'Allo-ExtraBold': require('../assets/fonts/Allo-ExtraBold.otf'),
  });
  const settingsHydrated = useKharchaStore((s) => s.settingsHydrated);
  const splashHiddenRef = useRef(false);
  // Failsafe: never strand the native splash if hydration or font
  // loading stalls (observed cold-relaunch hang). After 3s (startup
  // deadline budget) the gate opens with defaults; late hydration
  // still applies via the store.
  const [gateTimedOut, setGateTimedOut] = useState(false);

  useEffect(() => {
    const t = setTimeout(() => setGateTimedOut(true), 3000);
    return () => clearTimeout(t);
  }, []);

  // Expo Router uses Error Boundaries to catch errors in the navigation tree.
  useEffect(() => {
    if (error) {
      // Dismiss the native splash before the boundary replaces us, or
      // a font failure would strand the splash over the error UI.
      splashHiddenRef.current = true;
      SplashScreen.hideAsync().catch(() => {});
      throw error;
    }
  }, [error]);

  useEffect(() => {
    void useKharchaStore.getState().hydrateSettings();
    void useKharchaStore.getState().hydrate();
  }, []);

  // M1 frame-rate vote: after mount (activity exists) and idempotently on
  // every AppState 'active' (return from background may reset the vote).
  // Fire-and-forget: the vote must never gate startup or hydration.
  useEffect(() => {
    void KharchaEngine.setHighFrameRate('auto').catch(() => {});
    const sub = AppState.addEventListener('change', (next) => {
      if (next === 'active') {
        void KharchaEngine.setHighFrameRate('auto').catch(() => {});
      }
    });
    return () => sub.remove();
  }, []);

  useEffect(() => {
    if (splashHiddenRef.current) {
      return;
    }
    if (!(fontsLoaded || gateTimedOut) || !(settingsHydrated || gateTimedOut)) {
      return;
    }
    splashHiddenRef.current = true;
    // SDK 58 fade control is setOptions (hideAsync takes no options):
    // fade drives iOS, duration sets the Android exit fade. A short
    // crossfade is the reduced-motion-safe form, so 200ms both ways.
    try {
      SplashScreen.setOptions({ fade: true, duration: 200 });
    } catch {
      // Fade config failed; hideAsync below still dismisses the splash.
    }
    SplashScreen.hideAsync().catch(() => {});
  }, [fontsLoaded, settingsHydrated, gateTimedOut]);

  if (!settingsHydrated && !gateTimedOut) {
    return null;
  }

  return <RootLayoutNav />;
}

/**
 * Root share-intent receiver (expo-share-intent v9). The provider in
 * RootLayoutNav holds the single hook instance: the native module's
 * getShareIntent consumes its singleton intent on first read, so a
 * second hook instance inside the intake screen would never see a
 * cold or warm share. Each new intent pushes /share-intake exactly
 * once (push, so the screen's Done/back returns to the prior screen);
 * the screen consumes via the same context and resets on Done, which
 * clears hasShareIntent here too. The handled-key ref is set before
 * pushing and cleared only when the intent resets, and the pathname
 * guard covers a distinct share arriving while intake is already
 * open — together they stop repeat pushes on re-render, focus, or
 * backing out. Mounted inside RootLayoutNav, so it cannot navigate
 * before the splash/hydration gate opens; a cold-start intent waits
 * in the native singleton until then. The receiver never resets:
 * resetting here would clear the shared state before the screen
 * reads it.
 */
function ShareIntentReceiver() {
  const { hasShareIntent, shareIntent } = useShareIntentContext();
  const pathname = usePathname();
  const handledKeyRef = useRef<string | null>(null);

  useEffect(() => {
    if (!hasShareIntent) {
      handledKeyRef.current = null;
      return;
    }
    const key = intakeKey({ text: (shareIntent.text ?? shareIntent.webUrl ?? '').trim() });
    if (handledKeyRef.current === key) return;
    handledKeyRef.current = key;
    if (pathname !== '/share-intake') {
      router.push('/share-intake');
    }
  }, [hasShareIntent, shareIntent, pathname]);

  return null;
}

function RootLayoutNav() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  // Reduced motion (v1.0.7 M4): route pushes crossfade instead of sliding
  // while the OS setting is on. Tabs keep animation:'none' in their own
  // layout (peer switches never slide either way).
  const [reducedMotion, setReducedMotion] = useState(false);
  useEffect(() => {
    let mounted = true;
    AccessibilityInfo.isReduceMotionEnabled()
      .then((enabled) => {
        if (mounted) setReducedMotion(enabled);
      })
      .catch(() => {});
    const sub = AccessibilityInfo.addEventListener('reduceMotionChanged', setReducedMotion);
    return () => {
      mounted = false;
      sub.remove();
    };
  }, []);

  return (
    <ShareIntentProvider>
      <SafeAreaProvider>
        <GestureHandlerRootView style={{ flex: 1 }}>
          <ThemeProvider value={themeMode === 'dark' ? DarkTheme : DefaultTheme}>
            {/* Single themed status bar at the root so screens outside (tabs)
                (plan, settings, import, …) don't fall back to `auto`. */}
            <StatusBar style={themeMode === 'dark' ? 'light' : 'dark'} />
            <Stack screenOptions={{ animation: reducedMotion ? 'fade' : 'default' }}>
              <Stack.Screen name="(tabs)" options={{ headerShown: false }} />
              <Stack.Screen name="accounts" options={{ headerShown: false }} />
              <Stack.Screen name="networth" options={{ headerShown: false }} />
              <Stack.Screen name="account-add" options={{ headerShown: false }} />
              <Stack.Screen name="account/[key]" options={{ headerShown: false }} />
              <Stack.Screen name="calendar" options={{ headerShown: false }} />
              <Stack.Screen name="reviews" options={{ headerShown: false }} />
              <Stack.Screen name="share-card" options={{ headerShown: false }} />
              <Stack.Screen name="categories" options={{ headerShown: false }} />
              <Stack.Screen name="learned-categories" options={{ headerShown: false }} />
              <Stack.Screen name="profile" options={{ headerShown: false }} />
              <Stack.Screen name="plan" options={{ headerShown: false }} />
              <Stack.Screen name="settings-sms-checkup" options={{ headerShown: false }} />
              <Stack.Screen name="settings" options={{ headerShown: false }} />
              <Stack.Screen name="settings-tracking" options={{ headerShown: false }} />
              <Stack.Screen name="achievements" options={{ headerShown: false }} />
              <Stack.Screen name="unrecognized" options={{ headerShown: false }} />
              <Stack.Screen name="review-inbox" options={{ headerShown: false }} />
              <Stack.Screen name="rules" options={{ headerShown: false }} />
              <Stack.Screen name="rule-edit" options={{ headerShown: false }} />
              <Stack.Screen name="import-statement" options={{ headerShown: false }} />
              <Stack.Screen name="share-intake" options={{ headerShown: false }} />
            </Stack>
            <ShareIntentReceiver />
            <UndoToast />
            <BiometricGate />
          </ThemeProvider>
        </GestureHandlerRootView>
      </SafeAreaProvider>
    </ShareIntentProvider>
  );
}
