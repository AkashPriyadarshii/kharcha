import React, { useMemo, useState } from 'react';
import {
  KeyboardAvoidingView,
  Modal,
  Platform,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';
import { X } from 'phosphor-react-native';
import { useKharchaStore } from '../store/useKharchaStore';
import { AlloFont, Palette, Radius, Space, Type } from '../theme/tokens';
import { parseRulesImport } from '../utils/ruleApplyPast';
import { PressableScale } from './PressableScale';

interface Props {
  visible: boolean;
  onClose: () => void;
  onImported: (added: number, skipped: number) => void;
}

/** Friendly copy for the parser's machine-readable root errors. */
function friendlyError(error: string): string {
  if (error === 'not-json') return 'That does not look like valid JSON. Paste a rules export.';
  if (error === 'invalid-root') return 'Expected a rules export or a list of rules.';
  return error;
}

/**
 * Paste-to-import sheet (Batch 7, H4b): the pasted text is parsed live
 * with parseRulesImport on every change (the input is short-lived UI
 * state, so no debounce), showing exact valid/skipped counts plus the
 * first parser errors before anything is written. Confirm hands the
 * parsed rules to the store's importRules, which re-validates, strips
 * `system`, regenerates colliding ids and enforces the 100-row cap.
 */
export function RuleImportSheet({ visible, onClose, onImported }: Props) {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const hapticsEnabled = useKharchaStore((s) => s.hapticsEnabled);
  const importRules = useKharchaStore((s) => s.importRules);
  const theme = Palette[themeMode];
  const insets = useSafeAreaInsets();

  const [text, setText] = useState('');
  const [errorText, setErrorText] = useState<string | null>(null);

  // Reset the flow every time the sheet opens (MergeAccountsSheet pattern).
  const [prevVisible, setPrevVisible] = useState(visible);
  if (visible !== prevVisible) {
    setPrevVisible(visible);
    if (visible) {
      setText('');
      setErrorText(null);
    }
  }

  const parsed = useMemo(() => {
    if (text.trim() === '') return { rules: [], skipped: 0, errors: [] as string[] };
    return parseRulesImport(text);
  }, [text]);

  const validCount = parsed.rules.length;
  const canImport = validCount > 0;

  const fireHaptic = (kind: 'success' | 'error') => {
    if (!hapticsEnabled || Platform.OS === 'web') return;
    void Haptics.notificationAsync(
      kind === 'success'
        ? Haptics.NotificationFeedbackType.Success
        : Haptics.NotificationFeedbackType.Error,
    ).catch(() => {});
  };

  const handleClose = () => {
    onClose();
  };

  const handleImport = () => {
    if (!canImport) return;
    setErrorText(null);
    try {
      const result = importRules(parsed.rules);
      fireHaptic('success');
      onImported(result.added, result.skipped + parsed.skipped);
      onClose();
    } catch (err) {
      fireHaptic('error');
      setErrorText(
        err instanceof Error && err.message ? `Import failed: ${err.message}` : 'Import failed. Try again.',
      );
    }
  };

  return (
    <Modal
      visible={visible}
      transparent
      statusBarTranslucent={true}
      animationType="slide"
      onRequestClose={handleClose}
    >
      <KeyboardAvoidingView
        behavior={Platform.OS === 'ios' ? 'padding' : 'height'}
        style={styles.backdropWrap}
      >
        <Pressable
          style={[styles.backdrop, { backgroundColor: theme.backdrop }]}
          onPress={handleClose}
          accessibilityRole="button"
          accessibilityLabel="Dismiss"
        />
        <View
          accessibilityViewIsModal
          style={[
            styles.sheet,
            {
              backgroundColor: theme.surface2,
              borderColor: theme.hairlineStrong,
              borderTopColor: theme.specularTop,
              paddingBottom: Math.max(insets.bottom, 16) + Space[4],
            },
          ]}
        >
          <View style={[styles.grabber, { backgroundColor: theme.hairlineStrong }]} />
          <View style={styles.header}>
            <Text
              accessibilityRole="header"
              style={[Type.sectionTitle, { color: theme.ink, fontSize: 16, lineHeight: 22 }]}
            >
              Import rules
            </Text>
            <PressableScale
              onPress={handleClose}
              accessibilityRole="button"
              accessibilityLabel="Close import"
              style={[styles.closeBtn, { backgroundColor: theme.surface3 }]}
            >
              <X size={18} color={theme.ink2} />
            </PressableScale>
          </View>

          <ScrollView
            overScrollMode="never"
            keyboardShouldPersistTaps="handled"
            bounces={false}
            showsVerticalScrollIndicator={false}
          >
            <Text style={[styles.helperText, { color: theme.ink3 }]}>
              Paste a rules export below. Valid rules are added as your own rules; anything
              invalid is skipped.
            </Text>
            <TextInput
              value={text}
              onChangeText={(value) => {
                setText(value);
                setErrorText(null);
              }}
              placeholder="Paste rules JSON here"
              placeholderTextColor={theme.ink3}
              multiline
              autoCapitalize="none"
              autoCorrect={false}
              accessibilityLabel="Rules JSON"
              style={[
                styles.input,
                { backgroundColor: theme.surface1, borderColor: theme.hairlineStrong, color: theme.ink },
              ]}
            />

            {text.trim() !== '' ? (
              <Text accessibilityLiveRegion="polite" style={[styles.summaryText, { color: theme.ink }]}>
                {validCount} valid · {parsed.skipped} skipped
              </Text>
            ) : null}

            {parsed.errors.slice(0, 3).map((error) => (
              <Text
                key={error}
                accessibilityLiveRegion="polite"
                style={[styles.errorText, { color: theme.warn }]}
              >
                {friendlyError(error)}
              </Text>
            ))}

            {errorText ? (
              <Text accessibilityLiveRegion="polite" style={[styles.errorText, { color: theme.warn }]}>
                {errorText}
              </Text>
            ) : null}

            <PressableScale
              disabled={!canImport}
              onPress={handleImport}
              accessibilityRole="button"
              accessibilityLabel="Import rules"
              accessibilityHint={canImport ? undefined : 'Paste valid rules JSON to enable import'}
              accessibilityState={{ disabled: !canImport }}
              style={[styles.importBtn, { backgroundColor: canImport ? theme.accent : theme.surface3 }]}
            >
              <Text style={[styles.importText, { color: canImport ? theme.accentInk : theme.ink2 }]}>
                Import rules
              </Text>
            </PressableScale>
          </ScrollView>
        </View>
      </KeyboardAvoidingView>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdropWrap: { flex: 1, justifyContent: 'flex-end' },
  backdrop: { ...StyleSheet.absoluteFill },
  sheet: {
    maxHeight: '92%',
    borderTopLeftRadius: Radius.xl,
    borderTopRightRadius: Radius.xl,
    borderTopWidth: 1,
    borderLeftWidth: 1,
    borderRightWidth: 1,
    paddingHorizontal: Space[5],
    paddingTop: 10,
  },
  grabber: {
    alignSelf: 'center',
    width: 36,
    height: 4,
    borderRadius: 2,
    marginBottom: 14,
  },
  header: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginBottom: 16,
  },
  closeBtn: {
    width: 44,
    height: 44,
    borderRadius: 22,
    alignItems: 'center',
    justifyContent: 'center',
  },
  helperText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginBottom: 10,
    lineHeight: 17,
  },
  input: {
    minHeight: 160,
    borderRadius: Radius.sm,
    borderWidth: 1,
    paddingHorizontal: 14,
    paddingVertical: 12,
    // 16px minimum keeps iOS from zooming the sheet on focus.
    fontSize: 16,
    fontFamily: AlloFont.medium,
    textAlignVertical: 'top',
    marginBottom: Space[3],
  },
  summaryText: {
    fontSize: 14,
    fontFamily: AlloFont.medium,
    lineHeight: 20,
    marginTop: Space[2],
  },
  errorText: {
    fontSize: 12,
    fontFamily: AlloFont.medium,
    marginTop: Space[2],
  },
  importBtn: {
    width: '100%',
    height: 48,
    borderRadius: Radius.pill,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: Space[4],
  },
  importText: {
    fontSize: 14,
    fontFamily: AlloFont.bold,
    lineHeight: 18,
  },
});
