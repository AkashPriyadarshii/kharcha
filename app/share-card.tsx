import React, { useMemo, useRef, useState } from 'react';
import { Platform, ScrollView, Share, StyleSheet, Text, View } from 'react-native';
import * as Sharing from 'expo-sharing';
import { router, useLocalSearchParams } from 'expo-router';
import { ArrowLeft } from 'phosphor-react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { captureRef, releaseCapture } from 'react-native-view-shot';
import { PressableScale } from '../src/components/PressableScale';
import { ShareCard } from '../src/components/ShareCard';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../src/theme/tokens';
import { shareCard, type ShareCardPeriod } from '../src/utils/shareCard';

const PERIODS: { key: ShareCardPeriod; label: string }[] = [
  { key: 'week', label: 'Week' },
  { key: 'month', label: 'Month' },
  { key: 'year', label: 'Year' },
];

const HIDDEN_AMOUNTS_COPY = 'Hidden amounts stay hidden in shared card.';

const REAL_AMOUNTS_FOOTNOTE =
  'Shares a PNG image when possible, otherwise shares a plain-text summary. Amounts are visible because stealth mode is off; enable stealth mode to hide shared amounts. No merchant, note, payment, or account details are included.';

const HIDDEN_AMOUNTS_FOOTNOTE =
  `${HIDDEN_AMOUNTS_COPY} Every money figure in the PNG and the plain-text summary is masked; only counts, category names, and percentages are shared. No merchant, note, payment, or account details are included.`;

const REAL_AMOUNTS_EMPTY_COPY =
  'Add a few real purchases in this period. Empty or thin periods stay hidden. Amounts will be visible because stealth mode is off; enable stealth mode to hide shared amounts. No personal transaction details are included.';

const HIDDEN_AMOUNTS_EMPTY_COPY =
  `Add a few real purchases in this period. Empty or thin periods stay hidden. ${HIDDEN_AMOUNTS_COPY} No personal transaction details are included.`;

function parsePeriod(value: string | string[] | undefined): ShareCardPeriod {
  const raw = Array.isArray(value) ? value[0] : value;
  return raw === 'week' || raw === 'year' ? raw : 'month';
}

function imageShareUri(uri: string): string {
  if (uri.startsWith('file://') || uri.startsWith('content://') || uri.startsWith('data:')) return uri;
  return `file://${uri}`;
}

async function shareSummaryText(message: string): Promise<void> {
  await Share.share(
    { title: 'Kharcha period summary', message },
    { dialogTitle: 'Share summary', subject: 'Kharcha period summary' },
  );
}

export default function ShareCardScreen() {
  const params = useLocalSearchParams<{ period?: string | string[] }>();
  const transactions = useKharchaStore((s) => s.transactions);
  const themeMode = useKharchaStore((s) => s.themeMode);
  const stealth = useKharchaStore((s) => s.stealth);
  const theme = Palette[themeMode];

  const [period, setPeriod] = useState<ShareCardPeriod>(() => parsePeriod(params.period));
  const [anchorMs] = useState(() => Date.now());
  const [sharing, setSharing] = useState(false);
  const [ready, setReady] = useState(false);
  const [shareError, setShareError] = useState<string | null>(null);

  const cardRef = useRef<React.ComponentRef<typeof View>>(null);

  const model = useMemo(
    () => shareCard(transactions, period, anchorMs, stealth),
    [transactions, period, anchorMs, stealth],
  );

  const handleShare = async () => {
    if (!model || sharing) return;
    setSharing(true);
    setShareError(null);

    let capturedUri: string | null = null;
    let sharedImage = false;

    try {
      const view = cardRef.current;
      if (view && Platform.OS !== 'web') {
        try {
          capturedUri = await captureRef(view, {
            format: 'png',
            quality: 1,
            result: 'tmpfile',
            fileName: 'kharcha-share-card',
          });
          const sharingAvailable = await Sharing.isAvailableAsync().catch(() => false);
          if (sharingAvailable) {
            await Sharing.shareAsync(imageShareUri(capturedUri), {
              mimeType: 'image/png',
              dialogTitle: 'Share summary',
              UTI: 'public.png',
            });
            sharedImage = true;
          }
        } catch {
          sharedImage = false;
        }
      }

      if (!sharedImage) await shareSummaryText(model.shareText);
    } catch {
      setShareError("Couldn't open the share sheet.");
    } finally {
      if (capturedUri) {
        try {
          releaseCapture(capturedUri);
        } catch {
          // Temporary capture cleanup is best-effort; sharing already finished.
        }
      }
      setSharing(false);
    }
  };

  return (
    <SafeAreaView style={[styles.safe, { backgroundColor: theme.bg }]} edges={['top', 'bottom']}>
      <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={styles.container}>
        <View style={styles.headerRow}>
          <PressableScale
            hitSlop={8}
            onPress={() => router.back()}
            accessibilityRole="button"
            accessibilityLabel="Go back"
            style={[styles.iconBtn, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}
          >
            <ArrowLeft size={18} color={theme.ink} weight="regular" />
          </PressableScale>
          <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>
            Share card
          </Text>
        </View>

        <View accessibilityRole="tablist" style={[styles.segmented, { backgroundColor: theme.surface2, borderColor: theme.hairline }]}>
          {PERIODS.map((opt) => {
            const active = period === opt.key;
            return (
              <PressableScale
                key={opt.key}
                accessibilityRole="tab"
                accessibilityLabel={`${opt.label} share card`}
                accessibilityState={{ selected: active }}
                onPress={() => {
                  setPeriod(opt.key);
                  setShareError(null);
                }}
                hitSlop={0}
                containerStyle={styles.flex}
                style={[
                  styles.segmentBtn,
                  active && { backgroundColor: theme.surface1, borderColor: theme.hairline },
                ]}
              >
                <Text style={[styles.segmentText, { color: active ? theme.ink : theme.ink2 }]}>{opt.label}</Text>
              </PressableScale>
            );
          })}
        </View>

        {model ? (
          <>
            <View
              ref={cardRef}
              collapsable={false}
              onLayout={() => setReady(true)}
              style={styles.preview}
            >
              <ShareCard model={model} />
            </View>

            <PressableScale
              accessibilityRole="button"
              accessibilityLabel="Share period summary"
              accessibilityState={{ disabled: sharing || !ready }}
              disabled={sharing || !ready}
              onPress={() => {
                void handleShare();
              }}
              style={[
                styles.primaryBtn,
                { backgroundColor: theme.accent },
                (sharing || !ready) && styles.disabledBtn,
              ]}
            >
              <Text style={[styles.primaryBtnText, { color: theme.accentInk }]}>
                {sharing ? 'Preparing…' : 'Share'}
              </Text>
            </PressableScale>

            <Text style={[styles.footnote, { color: theme.ink3 }]}>
              {stealth ? HIDDEN_AMOUNTS_FOOTNOTE : REAL_AMOUNTS_FOOTNOTE}
            </Text>

            {shareError ? (
              <Text accessibilityLiveRegion="polite" style={[styles.error, { color: theme.spendOver }]}>
                {shareError}
              </Text>
            ) : null}
          </>
        ) : (
          <View style={[styles.empty, { backgroundColor: theme.surface1, borderColor: theme.hairline }]}>
            <Text style={[styles.emptyTitle, { color: theme.ink }]}>Not enough for a share card yet</Text>
            <Text style={[styles.emptySubtitle, { color: theme.ink2 }]}>
              {stealth ? HIDDEN_AMOUNTS_EMPTY_COPY : REAL_AMOUNTS_EMPTY_COPY}
            </Text>
          </View>
        )}
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1 },
  container: {
    paddingHorizontal: Space[4],
    paddingTop: Space[4],
    paddingBottom: Space[8],
    gap: Space[4],
    alignItems: 'stretch',
  },
  headerRow: { flexDirection: 'row', alignItems: 'center', gap: Space[3] },
  iconBtn: {
    width: 40,
    height: 40,
    borderRadius: Radius.md,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: { ...Type.heroPaise, fontFamily: AlloFont.bold, fontSize: 24 },
  segmented: {
    flexDirection: 'row',
    borderWidth: 1,
    borderRadius: Radius.md,
    padding: 3,
    gap: 3,
  },
  flex: { flex: 1 },
  segmentBtn: {
    flex: 1,
    borderRadius: Radius.sm,
    borderWidth: 1,
    borderColor: 'transparent',
    paddingVertical: Space[2],
    alignItems: 'center',
    justifyContent: 'center',
  },
  segmentText: { ...Type.meta, fontWeight: '600' },
  preview: { width: '100%', maxWidth: 420, alignSelf: 'center' },
  primaryBtn: {
    minHeight: 48,
    borderRadius: Radius.md,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: Space[4],
    paddingVertical: Space[3],
  },
  primaryBtnText: { ...Type.rowTitle, color: '#032217' },
  disabledBtn: { opacity: 0.55 },
  footnote: { ...Type.meta, lineHeight: 18 },
  error: { ...Type.meta, lineHeight: 18 },
  empty: {
    borderWidth: 1,
    borderRadius: Radius.xl,
    padding: Space[5],
    gap: Space[2],
  },
  emptyTitle: { ...Type.rowTitle, fontSize: 17 },
  emptySubtitle: { ...Type.body, lineHeight: 21 },
});
