import React, { useCallback } from 'react';
import { Tabs } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { FloatingTabBar } from '../../src/components/FloatingTabBar';
import { useKharchaStore } from '../../src/store/useKharchaStore';

export default function TabLayout() {
  const themeMode = useKharchaStore((s) => s.themeMode);
  const renderTabBar = useCallback(
    (props: React.ComponentProps<typeof FloatingTabBar>) => <FloatingTabBar {...props} />,
    [],
  );

  return (
    <>
      <StatusBar style={themeMode === 'dark' ? 'light' : 'dark'} />
      <Tabs
        tabBar={renderTabBar}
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
