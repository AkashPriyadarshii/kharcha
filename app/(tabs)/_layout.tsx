import React from 'react';
import { Tabs } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { FloatingTabBar } from '../../src/components/FloatingTabBar';
import { useKharchaStore } from '../../src/store/useKharchaStore';

export default function TabLayout() {
  const themeMode = useKharchaStore((s) => s.themeMode);

  return (
    <>
      <StatusBar style={themeMode === 'dark' ? 'light' : 'dark'} />
      <Tabs
        tabBar={(props) => <FloatingTabBar {...props} />}
        screenOptions={{
          headerShown: false,
          animation: 'none', // animate-expo: zero slide between peer tabs
        }}
      >
        <Tabs.Screen name="index" options={{ title: 'Pulse' }} />
        <Tabs.Screen name="ledger" options={{ title: 'Ledger' }} />
        <Tabs.Screen name="insights" options={{ title: 'Insights' }} />
        <Tabs.Screen name="split" options={{ title: 'Split' }} />
      </Tabs>
    </>
  );
}
