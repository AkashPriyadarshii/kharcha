import React, { useEffect, useRef, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { router } from 'expo-router';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useShareIntent } from 'expo-share-intent';
import { KharchaEngine, type ParseOutcomeLike } from '../modules/kharcha-engine';
import { AddExpenseModal } from '../src/components/AddExpenseModal';
import { PressableScale } from '../src/components/PressableScale';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import {
  contentHashText,
  createShareIntakeGuard,
  resolveShareIntake,
  SHARE_TEXT_CAP,
  type ShareIntakeResult,
} from '../src/utils/shareIntake';

// Session-lived exactly-once guard: re-delivery of the same share (cold
// start replay, hook re-emit) must not spawn a second draft.
const sessionGuard = createShareIntakeGuard();

type IntakeState =
  | { stage: 'loading' }
  | { stage: 'veto' }
  | { stage: 'reject'; reason: 'empty' | 'too_long' }
  | { stage: 'duplicate' }
  | { stage: 'ready'; result: Extract<ShareIntakeResult, { action: 'prefill' | 'manual' }>; text: string };

/**
 * Wave C C3 share-intent quick-add (Android ACTION_SEND text/plain via
 * expo-share-intent; iOS share extension disabled in app.json). Shared
 * text is parsed ONLY through the engine's parse-only outcome bridge —
 * never `ingestText`, which books. When no binary exposes that bridge
 * (current builds), intake degrades honestly to manual entry with an
 * empty form. Booking happens exclusively in AddExpenseModal's
 * confirm-save (confirm-tap only). Secret-context outcomes are vetoed:
 * refused with an honest message, never prefilled.
 */
export default function ShareIntakeScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];
  const { hasShareIntent, shareIntent, resetShareIntent } = useShareIntent();
  const [state, setState] = useState<IntakeState>({ stage: 'loading' });
  const [showModal, setShowModal] = useState(false);
  const processedHashRef = useRef<string | null>(null);

  const sharedText = (shareIntent.text ?? shareIntent.webUrl ?? '').trim();

  useEffect(() => {
    if (!hasShareIntent) return;
    const hash = contentHashText(sharedText);
    if (processedHashRef.current === hash) return;
    processedHashRef.current = hash;
    let cancelled = false;
    (async () => {
      let outcome: ParseOutcomeLike | null = null;
      try {
        outcome = await KharchaEngine.parseCaptureOutcome(sharedText.slice(0, SHARE_TEXT_CAP), 'SHARE');
      } catch {
        outcome = null;
      }
      if (cancelled) return;
      const result = resolveShareIntake({ text: sharedText, outcome });
      if (result.action === 'veto') {
        setState({ stage: 'veto' });
        return;
      }
      if (result.action === 'reject') {
        setState({ stage: 'reject', reason: result.reason });
        return;
      }
      if (!sessionGuard.claim(result.key)) {
        setState({ stage: 'duplicate' });
        return;
      }
      setState({ stage: 'ready', result, text: sharedText });
    })();
    return () => {
      cancelled = true;
    };
  }, [hasShareIntent, sharedText]);

  const closeAll = () => {
    setShowModal(false);
    resetShareIntent();
    if (router.canGoBack()) router.back();
    else router.replace('/(tabs)');
  };

  // No share delivered (direct navigation): derived reject, no effect state.
  const stage: IntakeState =
    !hasShareIntent && state.stage === 'loading' ? { stage: 'reject', reason: 'empty' } : state;
  const ready = stage.stage === 'ready' ? stage.result : null;
  const initial =
    ready?.action === 'prefill'
      ? {
          amountPaise: ready.prefill.amountPaise,
          merchant: ready.prefill.merchant,
          category: ready.prefill.category,
          isIncome: ready.prefill.isIncome,
        }
      : undefined;

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
      <ScrollView contentContainerStyle={styles.container}>
        <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
          Add from shared text
        </Text>
        {stage.stage === 'loading' ? (
          <Text style={[Type.body, { color: theme.ink2 }]}>Reading shared text…</Text>
        ) : stage.stage === 'veto' ? (
          <Text accessibilityLiveRegion="polite" style={[Type.body, { color: theme.ink2 }]}>
            This shared text looks like a code or secret, so Kharcha won’t prefill it into an expense. Nothing was added.
          </Text>
        ) : stage.stage === 'reject' ? (
          <Text accessibilityLiveRegion="polite" style={[Type.body, { color: theme.ink2 }]}>
            {stage.reason === 'too_long'
              ? 'This shared text is too long to add as an expense. Nothing was added.'
              : 'No shared text was received. Share text to Kharcha from another app and it will appear here.'}
          </Text>
        ) : stage.stage === 'duplicate' ? (
          <Text accessibilityLiveRegion="polite" style={[Type.body, { color: theme.ink2 }]}>
            You’ve already opened this shared text. Nothing was added twice.
          </Text>
        ) : (
          <>
            <Text style={[Type.body, { color: theme.ink2 }]}>
              {ready?.action === 'prefill'
                ? 'We read an amount and merchant from the shared text. Review the prefilled expense — nothing is booked until you save it.'
                : 'We couldn’t read an amount from this text automatically, so add it manually. Nothing is booked until you save.'}
            </Text>
            <View style={[styles.preview, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
              <Text style={[Type.body, { color: theme.ink }]}>{stage.text.slice(0, SHARE_TEXT_CAP)}</Text>
            </View>
            <PressableScale
              onPress={() => setShowModal(true)}
              accessibilityRole="button"
              accessibilityLabel="Review and add expense"
              style={[styles.primaryBtn, { backgroundColor: theme.accent }]}
            >
              <Text style={[Type.buttonLabel, { color: theme.accentInk }]}>Review and add</Text>
            </PressableScale>
          </>
        )}
        <PressableScale
          onPress={closeAll}
          accessibilityRole="button"
          accessibilityLabel="Done"
          style={[styles.doneBtn, { borderColor: theme.hairline }]}
        >
          <Text style={[Type.buttonLabel, { color: theme.ink }]}>Done</Text>
        </PressableScale>
      </ScrollView>
      <AddExpenseModal visible={showModal} onClose={closeAll} initial={initial} />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  container: { paddingHorizontal: Space[5], paddingTop: Space[4], gap: Space[4] },
  title: { fontSize: 24, fontFamily: AlloFont.bold, letterSpacing: -0.4 },
  preview: { borderWidth: 1, borderRadius: Radius.md, padding: Space[4] },
  primaryBtn: { minHeight: 48, borderRadius: Radius.md, alignItems: 'center', justifyContent: 'center', paddingHorizontal: Space[4] },
  doneBtn: { minHeight: 48, borderRadius: Radius.md, borderWidth: 1, alignItems: 'center', justifyContent: 'center', paddingHorizontal: Space[4] },
});
