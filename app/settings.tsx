import { useState } from 'react';
import { router } from 'expo-router';
import { SafeAreaView } from 'react-native-safe-area-context';
import { BudgetLimitModal } from '../src/components/BudgetLimitModal';
import { ProfileSettingsModal } from '../src/components/ProfileSettingsModal';

export default function SettingsScreen() {
  const [budgetVisible, setBudgetVisible] = useState(false);

  return (
    <SafeAreaView style={{ flex: 1 }} edges={['top', 'bottom']}>
      <ProfileSettingsModal
        visible
        asScreen
        onClose={() => router.back()}
        onOpenBudget={() => setBudgetVisible(true)}
      />
      <BudgetLimitModal visible={budgetVisible} onClose={() => setBudgetVisible(false)} />
    </SafeAreaView>
  );
}
