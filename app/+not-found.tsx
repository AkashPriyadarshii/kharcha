import { Link, Stack } from 'expo-router';
import { StyleSheet, Text } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useKharchaStore } from '../src/store/useKharchaStore';
import { AlloFont, Palette } from '../src/theme/tokens';

export default function NotFoundScreen() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const theme = Palette[themeMode];

  return (
    <>
      <Stack.Screen options={{ title: 'Page not found' }} />
      <SafeAreaView style={[styles.container, { backgroundColor: theme.bg }]}>
        <Text accessibilityRole="header" style={[styles.title, { color: theme.ink }]}>This screen does not exist.</Text>
        <Link href="/" accessibilityRole="link" style={styles.link}>
          <Text style={[styles.linkText, { color: theme.accent }]}>Return to Pulse</Text>
        </Link>
      </SafeAreaView>
    </>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 20 },
  title: { fontSize: 18, fontFamily: AlloFont.bold },
  link: { marginTop: 15, paddingVertical: 15, paddingHorizontal: 16 },
  linkText: { fontSize: 14, fontFamily: AlloFont.semiBold },
});
