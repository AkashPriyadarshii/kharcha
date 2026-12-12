import React, { useCallback, useMemo } from 'react';
import { Tabs } from 'expo-router';
import { FloatingTabBar } from '../../src/components/FloatingTabBar';
import { useKharchaStore } from '../../src/store/useKharchaStore';

export default function TabLayout() {
  const transactions = useKharchaStore((s) => s.transactions);
  // Reduce only when the transaction list actually changes; FloatingTabBar
  // receives the count as a prop so it never scans the ledger itself.
  const reviewCount = useMemo(
    () => transactions.reduce((n, t) => n + (t.needsReview && !t.isDeleted ? 1 : 0), 0),
    [transactions],
  );
  const renderTabBar = useCallback(
    (props: React.ComponentProps<typeof FloatingTabBar>) => (
      <FloatingTabBar {...props} reviewCount={reviewCount} />
    ),
    [reviewCount],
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
