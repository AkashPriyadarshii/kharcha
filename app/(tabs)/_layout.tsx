import React, { useCallback } from 'react';
import { Tabs } from 'expo-router';
import { FloatingTabBar } from '../../src/components/FloatingTabBar';

export default function TabLayout() {
  const renderTabBar = useCallback(
    (props: React.ComponentProps<typeof FloatingTabBar>) => <FloatingTabBar {...props} />,
    [],
  );

  return (
    <>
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
